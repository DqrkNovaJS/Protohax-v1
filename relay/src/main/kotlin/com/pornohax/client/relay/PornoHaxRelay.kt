package com.pornohax.client.relay

import com.pornohax.client.relay.PornoHaxRelaySession.ClientSession
import com.pornohax.client.relay.address.PornoHaxAddress
import com.pornohax.client.relay.address.inetSocketAddress
import io.netty.bootstrap.Bootstrap
import io.netty.bootstrap.ServerBootstrap
import io.netty.channel.Channel
import io.netty.channel.ChannelFuture
import io.netty.channel.nio.NioEventLoopGroup
import io.netty.util.concurrent.DefaultThreadFactory
import io.netty.channel.socket.nio.NioDatagramChannel
import org.cloudburstmc.netty.channel.raknet.RakChannelFactory
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption
import org.cloudburstmc.netty.handler.codec.raknet.server.RakServerRateLimiter
import org.cloudburstmc.protocol.bedrock.BedrockPeer
import org.cloudburstmc.protocol.bedrock.BedrockPong
import org.cloudburstmc.protocol.bedrock.PacketDirection
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec
import org.cloudburstmc.protocol.bedrock.codec.v2192.Bedrock_v2192
import org.cloudburstmc.protocol.bedrock.netty.initializer.BedrockChannelInitializer
import io.netty.channel.ConnectTimeoutException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.UnresolvedAddressException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.random.Random

/** Fallo al conectar el relay con el servidor real; el mensaje se muestra tal cual al jugador. */
class PornoHaxConnectException(message: String, cause: Throwable? = null) : IOException(message, cause)

class PornoHaxRelay(
    val localAddress: PornoHaxAddress = PornoHaxAddress("0.0.0.0", 19132),
    val advertisement: BedrockPong = DefaultAdvertisement
) {

    @Suppress("MemberVisibilityCanBePrivate")
    companion object {

        private const val IO_THREAD_PRIORITY = Thread.MAX_PRIORITY
        private const val FIRST_CONNECT_TIMEOUT_MS = 10_000L
        private const val NEXT_CONNECT_TIMEOUT_MS = 6_000L
        private val RAK_PROTOCOL_VERSIONS = intArrayOf(11, 10, 9)

        val DefaultCodec: BedrockCodec = Bedrock_v2192.CODEC

        val DefaultAdvertisement: BedrockPong = BedrockPong()
            .edition("MCPE")
            .gameType("Survival")
            .version(DefaultCodec.minecraftVersion)
            .protocolVersion(DefaultCodec.protocolVersion)
            .motd("PornoHaxRelay")
            .playerCount(0)
            .maximumPlayerCount(20)
            .subMotd("PornoHax")
            .nintendoLimited(false)

    }

    @Suppress("MemberVisibilityCanBePrivate")
    val isRunning: Boolean
        get() = channelFuture != null

    private var channelFuture: ChannelFuture? = null

    private val sessions = ConcurrentHashMap.newKeySet<PornoHaxRelaySession>()
    private val pendingTransferTargets = ConcurrentLinkedQueue<Pair<PornoHaxAddress, Long>>()

    @Volatile
    private var serverEventLoopGroup: NioEventLoopGroup? = null

    private val clientEventLoopGroup by lazy { NioEventLoopGroup(0, ioThreadFactory("PornoHaxRelay-client")) }

    /** Hilos de red con prioridad alta: compiten con el juego por CPU y su retraso se nota como lag. */
    private fun ioThreadFactory(name: String) = DefaultThreadFactory(name, true, IO_THREAD_PRIORITY)

    @Volatile
    var remoteAddress: PornoHaxAddress? = null
        internal set

    /** Destino configurado al arrancar; se restaura en cada conexion nueva que NO venga de un Transfer. */
    @Volatile
    private var configuredRemoteAddress: PornoHaxAddress? = null

    @Volatile
    private var transferDeadlineMs = 0L

    /**
     * Cambia el servidor al que se conectara el relay en la PROXIMA conexion del juego.
     * Lo usa la VPN cuando detecta a que servidor se esta uniendo el jugador (asi no hace falta
     * elegirlo antes en la app). Se ignora mientras hay un Transfer pendiente: ese ya trae su destino.
     */
    fun retarget(address: PornoHaxAddress) {
        if (System.currentTimeMillis() <= transferDeadlineMs) return
        configuredRemoteAddress = address
        remoteAddress = address
        sessions.forEach { session ->
            if (!session.hasPendingTransfer) session.remoteAddress = address
        }
    }

    internal fun addSession(session: PornoHaxRelaySession) {
        val now = System.currentTimeMillis()
        var target = configuredRemoteAddress ?: remoteAddress
        while (true) {
            val pending = pendingTransferTargets.peek() ?: break
            if (pending.second < now) {
                pendingTransferTargets.poll()
                continue
            }
            if (pendingTransferTargets.poll() == pending) {
                target = pending.first
                transferDeadlineMs = 0L
                break
            }
        }
        if (target != null) session.remoteAddress = target
        sessions.add(session)
    }

    internal fun removeSession(session: PornoHaxRelaySession) {
        sessions.remove(session)
    }

    internal fun markTransferPending(address: PornoHaxAddress) {
        val deadline = System.currentTimeMillis() + 20_000L
        transferDeadlineMs = deadline
        remoteAddress = address
        pendingTransferTargets.add(address to deadline)
    }

    fun capture(
        remoteAddress: PornoHaxAddress = PornoHaxAddress("geo.hivebedrock.network", 19132),
        onSessionCreated: PornoHaxRelaySession.() -> Unit
    ): PornoHaxRelay {
        if (isRunning) {
            return this
        }

        this.remoteAddress = remoteAddress
        this.configuredRemoteAddress = remoteAddress

        // El anuncio salia con serverId = 0 y sin nombre de mundo: Minecraft puede descartar esas
        // entradas de la lista LAN. Se anuncia con un id propio distinto de 0 (el mismo GUID del relay).
        val serverGuid = (Random.nextLong() ushr 1) or 1L
        advertisement
            .serverId(serverGuid)
            .ipv4Port(localAddress.port)
            .ipv6Port(localAddress.port)

        val serverGroup = NioEventLoopGroup(0, ioThreadFactory("PornoHaxRelay-server"))
        serverEventLoopGroup = serverGroup
        ServerBootstrap()
            .group(serverGroup)
            .channelFactory(RakChannelFactory.server(NioDatagramChannel::class.java))
            .option(RakChannelOption.RAK_ADVERTISEMENT, advertisement.toByteBuf())
            .option(RakChannelOption.RAK_GUID, serverGuid)
            .childHandler(object : BedrockChannelInitializer<PornoHaxRelaySession.ServerSession>() {

                override fun createSession0(peer: BedrockPeer, subClientId: Int): PornoHaxRelaySession.ServerSession {
                    // Conexion nueva: si viene de un Transfer se queda con el destino nuevo;
                    // si no, vuelve al servidor configurado (por ejemplo al reentrar tras un Transfer).
                    return PornoHaxRelaySession(peer, subClientId, this@PornoHaxRelay)
                        .also {
                            addSession(it)
                            it.onSessionCreated()
                        }
                        .server
                }

                override fun initSession(session: PornoHaxRelaySession.ServerSession) {}

                override fun preInitChannel(channel: Channel) {
                    channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.CLIENT_BOUND)
                    super.preInitChannel(channel)
                }

            })
            .localAddress(localAddress.inetSocketAddress)
            .bind()
            .awaitUninterruptibly()
            .also {
                if (!it.isSuccess) {
                    // Antes el fallo del bind (p. ej. puerto 19132 ocupado por un mundo LAN de este
                    // mismo telefono) pasaba en silencio y el relay quedaba "encendido" sin escuchar.
                    runCatching { it.channel().eventLoop().parent().shutdownGracefully() }
                    throw (it.cause() ?: IllegalStateException("No se pudo abrir el puerto ${localAddress.port}"))
                }
                it.channel().pipeline().remove(RakServerRateLimiter.NAME)
                channelFuture = it
            }

        startAdvertisementMirror()
        return this
    }

    /** true si el destino es este mismo relay (127.0.0.1:<puerto local>): conectaria consigo mismo. */
    fun targetsItself(address: PornoHaxAddress? = remoteAddress): Boolean {
        val a = address ?: return false
        val host = a.hostName
        val local = host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "0.0.0.0"
        return local && a.port == localAddress.port
    }

    private var advertisementThread: Thread? = null

    /**
     * Mundos LAN / lista de amigos: el juego muestra lo que anuncia el relay. En vez de un
     * "PornoHaxRelay" fijo, se copia cada pocos segundos el nombre, jugadores y modo del servidor o
     * mundo LAN real (la version/protocolo se dejan los elegidos en PornoHax para poder entrar).
     */
    private fun startAdvertisementMirror() {
        if (advertisementThread?.isAlive == true) return
        advertisementThread = thread(name = "PornoHaxAdvertisement", isDaemon = true) {
            while (isRunning) {
                runCatching { refreshAdvertisement() }
                try {
                    Thread.sleep(4_000L)
                } catch (_: InterruptedException) {
                    return@thread
                }
            }
        }
    }

    private fun refreshAdvertisement() {
        val target = remoteAddress ?: return
        if (targetsItself(target)) return
        val fields = pingRemote(target)?.split(';') ?: return
        if (fields.size < 6) return

        advertisement
            .motd(fields[1].ifBlank { "PornoHaxRelay" })
            .playerCount(fields[4].toIntOrNull() ?: 0)
            .maximumPlayerCount(fields[5].toIntOrNull() ?: 20)
            .subMotd(fields.getOrElse(7) { "" }.ifBlank { "PornoHax" })
            .gameType(fields.getOrElse(8) { "Survival" })

        channelFuture?.channel()?.config()
            ?.setOption(RakChannelOption.RAK_ADVERTISEMENT, advertisement.toByteBuf())
    }

    /** RakNet Unconnected Ping (0x01) -> texto del Unconnected Pong (0x1C), o null si no responde. */
    private fun pingRemote(address: PornoHaxAddress): String? {
        val magic = byteArrayOf(
            0x00, 0xFF.toByte(), 0xFF.toByte(), 0x00, 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(),
            0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0x12, 0x34, 0x56, 0x78
        )
        val ping = ByteArray(33)
        ping[0] = 0x01
        System.arraycopy(magic, 0, ping, 9, 16)

        DatagramSocket().use { socket ->
            socket.soTimeout = 1_500
            socket.send(DatagramPacket(ping, ping.size, InetSocketAddress(address.hostName, address.port)))
            val rx = ByteArray(2048)
            val packet = DatagramPacket(rx, rx.size)
            socket.receive(packet)
            if (packet.length < 35 || (rx[0].toInt() and 0xFF) != 0x1C) return null
            val len = ((rx[33].toInt() and 0xFF) shl 8) or (rx[34].toInt() and 0xFF)
            if (35 + len > packet.length) return null
            return String(rx, 35, len, Charsets.UTF_8)
        }
    }

    /**
     * Conecta el relay con el servidor real en un hilo aparte.
     *
     * Se llama desde el hilo de red del relay (al recibir el LoginPacket del juego). Antes la
     * conexion (DNS + handshake RakNet, hasta 15 s) se hacia ahi mismo y bloqueaba TODO el relay:
     * el juego dejaba de recibir ACKs y terminaba en "Error de conexion multijugador". Ahora el
     * hilo de red queda libre, y si algo falla el juego recibe el motivo real en la pantalla de
     * desconexion en vez de un mensaje generico.
     */
    internal fun connectToServerAsync(
        relaySession: PornoHaxRelaySession,
        onSessionCreated: ClientSession.() -> Unit
    ) {
        thread(name = "PornoHaxDial", isDaemon = true) {
            try {
                connectToServer(relaySession, onSessionCreated)
            } catch (e: Throwable) {
                val message = (e as? PornoHaxConnectException)?.message
                    ?: "PornoHax: no se pudo conectar al servidor (${e.message ?: e.javaClass.simpleName})"
                println("Server connect failed: $message\n${e.stackTraceToString()}")
                runCatching { relaySession.server.disconnect(message) }
                runCatching { relaySession.client?.disconnect() }
                removeSession(relaySession)
            }
        }
    }

    /**
     * Resuelve todas las direcciones del servidor. Algunos dominios Bedrock usan DNS rotativo o
     * publican varios nodos; elegir solo el primer A record provoca fallos intermitentes cuando ese
     * nodo esta fuera de servicio. Se prioriza IPv4, pero se conserva IPv6 como alternativa.
     */
    private fun resolveRemoteCandidates(address: PornoHaxAddress): List<InetSocketAddress> {
        val host = address.hostName.trim().trimEnd('.')
        if (host.isEmpty()) {
            throw PornoHaxConnectException("PornoHax: el servidor no tiene IP ni dominio configurado")
        }
        if (address.port !in 1..65535) {
            throw PornoHaxConnectException("PornoHax: el puerto ${address.port} no es valido (debe estar entre 1 y 65535)")
        }
        val resolved = try {
            InetAddress.getAllByName(host)
                .distinctBy { it.hostAddress }
                .sortedBy { if (it is Inet4Address) 0 else 1 }
                .take(4)
        } catch (e: UnknownHostException) {
            throw PornoHaxConnectException(
                "PornoHax: no se pudo resolver \"$host\". Revisa que este bien escrito y que tengas internet" +
                    ". ¿Falta la extension del dominio (.net, .com, .org...)? Ejemplo: play.ejemplo.net",
                e
            )
        }
        if (resolved.isEmpty()) {
            throw PornoHaxConnectException("PornoHax: el dominio \"$host\" no devolvio direcciones validas")
        }
        return resolved.map { InetSocketAddress(it, address.port) }
    }

    private fun describeConnectFailure(target: PornoHaxAddress, cause: Throwable?): String {
        val label = "${target.hostName}:${target.port}"
        val detail = cause?.message
        val reason = when {
            cause is ConnectTimeoutException || cause is SocketTimeoutException ->
                "el servidor no respondio a tiempo. Revisa que la IP y el puerto sean correctos y que sea un servidor Bedrock en linea"
            cause is UnresolvedAddressException || cause is UnknownHostException ->
                "no se pudo resolver el nombre del servidor"
            cause is SecurityException ->
                "el servidor exige una seguridad RakNet que PornoHax no soporta"
            detail != null && detail.contains("Incompatible raknet", ignoreCase = true) ->
                "version de RakNet incompatible (¿seguro que es un servidor Bedrock?)"
            detail != null && detail.contains("No free incoming", ignoreCase = true) ->
                "el servidor esta lleno o no acepta mas conexiones"
            detail != null && detail.contains("recently connected", ignoreCase = true) ->
                "el servidor rechazo la conexion por reconectar muy rapido; espera unos segundos"
            detail != null -> detail
            cause != null -> cause.javaClass.simpleName
            else -> "error desconocido"
        }
        val loopbackHint = if (isLoopbackHost(target.hostName)) {
            ". Si usas el modo VPN, entra desde Minecraft por el nombre del servidor o guarda el servidor en la pestaña Servidores"
        } else {
            ""
        }
        val hostLower = target.hostName.lowercase()
        val aternosHint = if (hostLower.contains("aternos")) {
            ". Aternos: el servidor debe estar iniciado en su web y usa un puerto distinto de 19132; " +
                "ponlo como nombre.aternos.me:PUERTO"
        } else {
            ""
        }
        return "PornoHax: no se pudo conectar a $label — $reason$loopbackHint$aternosHint"
    }

    private fun isLoopbackHost(host: String): Boolean =
        host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) || host == "0.0.0.0"

    private fun dialRemote(
        relaySession: PornoHaxRelaySession,
        onSessionCreated: ClientSession.() -> Unit,
        remote: InetSocketAddress,
        rakVersion: Int,
        timeoutMs: Long
    ): io.netty.channel.ChannelFuture {
        val clientGUID = Random.nextLong()
        return Bootstrap()
            .group(clientEventLoopGroup)
            .channelFactory(RakChannelFactory.client(NioDatagramChannel::class.java))
            .option(RakChannelOption.RAK_PROTOCOL_VERSION, rakVersion)
            .option(RakChannelOption.RAK_GUID, clientGUID)
            .option(RakChannelOption.RAK_REMOTE_GUID, clientGUID)
            .option(RakChannelOption.RAK_CONNECT_TIMEOUT, timeoutMs)
            .handler(object : BedrockChannelInitializer<ClientSession>() {

                override fun createSession0(peer: BedrockPeer, subClientId: Int): ClientSession {
                    return relaySession.ClientSession(peer, subClientId)
                }

                override fun initSession(clientSession: ClientSession) {
                    relaySession.client = clientSession
                    onSessionCreated(clientSession)
                }

                override fun preInitChannel(channel: Channel) {
                    channel.attr(PacketDirection.ATTRIBUTE).set(PacketDirection.SERVER_BOUND)
                    super.preInitChannel(channel)
                }

            })
            .remoteAddress(remote)
            .connect()
            .awaitUninterruptibly()
    }

    internal fun connectToServer(
        relaySession: PornoHaxRelaySession,
        onSessionCreated: ClientSession.() -> Unit
    ) {
        val target = relaySession.remoteAddress ?: remoteAddress
            ?: throw PornoHaxConnectException("PornoHax: no hay ningun servidor configurado para esta conexion")

        if (targetsItself(target)) {
            throw PornoHaxConnectException(
                "PornoHax: el servidor destino (${target.hostName}:${target.port}) es este mismo telefono. " +
                    "Elige un servidor en la pestaña Servidores"
            )
        }

        val dialStart = System.currentTimeMillis()
        val candidates = resolveRemoteCandidates(target)
        println("[NETWORK] ${target.hostName}:${target.port} resolved to ${candidates.joinToString { it.address.hostAddress }}")
        var lastFailure: Throwable? = null

        // No todos los nodos publicados por DNS estan siempre disponibles. Intenta hasta cuatro
        // direcciones (IPv4 primero) con timeout individual corto para evitar quedarse bloqueado.
        for ((index, remote) in candidates.withIndex()) {
            // El primer nodo tiene mas margen (servidores detras de proxy o que tardan en despertar,
            // como Aternos); los siguientes, menos, para no quedarse esperando mucho en total.
            val timeoutMs = if (index == 0) FIRST_CONNECT_TIMEOUT_MS else NEXT_CONNECT_TIMEOUT_MS
            var attemptFailure: Throwable? = null

            // Servidores viejos (PocketMine/Nukkit antiguos) usan una version de RakNet menor.
            // Solo se prueba la siguiente si el servidor dice que la version es incompatible.
            for (rakVersion in RAK_PROTOCOL_VERSIONS) {
                val attemptStart = System.currentTimeMillis()
                val connectFuture = try {
                    dialRemote(relaySession, onSessionCreated, remote, rakVersion, timeoutMs)
                } catch (e: Throwable) {
                    attemptFailure = e
                    println("[NETWORK] attempt ${index + 1}/${candidates.size} to ${remote.address.hostAddress} failed: ${e.message}")
                    break
                }

                println("[TIMING] RakNet v$rakVersion attempt ${index + 1}/${candidates.size} (${remote.address.hostAddress}, success=${connectFuture.isSuccess}): ${System.currentTimeMillis() - attemptStart} ms")
                if (connectFuture.isSuccess) {
                    println("[TIMING] server connected after ${System.currentTimeMillis() - dialStart} ms")
                    return
                }

                attemptFailure = connectFuture.cause()
                runCatching { connectFuture.channel().close() }
                println("[NETWORK] attempt ${index + 1}/${candidates.size} to ${remote.address.hostAddress} failed: ${attemptFailure?.message}")
                val incompatible = attemptFailure?.message?.contains("Incompatible raknet", ignoreCase = true) == true
                if (!incompatible) break
            }
            lastFailure = attemptFailure
        }

        throw PornoHaxConnectException(describeConnectFailure(target, lastFailure), lastFailure)

    }

    fun disconnect(reason: String? = null) {
        if (!isRunning) {
            return
        }

        sessions.toList().forEach { session ->
            runCatching {
                if (reason == null) session.server.disconnect() else session.server.disconnect(reason)
            }
            runCatching { session.client?.disconnect() }
        }
        sessions.clear()
        channelFuture?.channel()?.also {
            it.close().awaitUninterruptibly()
            it.parent().close().awaitUninterruptibly()
        }
        channelFuture = null
        serverEventLoopGroup?.shutdownGracefully()
        serverEventLoopGroup = null
        if (clientEventLoopGroup.isShutdown.not()) {
            clientEventLoopGroup.shutdownGracefully()
        }
    }

}

fun main() {
    val relay = PornoHaxRelay()
    relay.capture {
        listeners.add(com.pornohax.client.relay.listener.AutoCodecPacketListener(this))
    }
    println("PornoHaxRelay listening on ${relay.localAddress} (protocol ${PornoHaxRelay.DefaultCodec.protocolVersion})")
    Thread.currentThread().join()
}
