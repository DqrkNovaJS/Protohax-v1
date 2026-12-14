package com.pornohax.client.service

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Conexión ÚNICA de PornoHax: VPN local (sin servidor remoto) para "entrar directo".
 *
 * Solo el tráfico de Minecraft entra al túnel. Entra:
 *  - el DNS (10.8.0.1): lo contesta [VpnDns]. A los nombres de servidores les da una IP falsa
 *    (198.18.0.0/16) y así PornoHax SABE a qué servidor te unes sin que lo elijas en la app;
 *  - el rango de IPs falsas: su UDP (RakNet) va al relay local y el relay se conecta al servidor real;
 *  - las IPs reales de los servidores conocidos (pestaña Servidores + el configurado): así también
 *    se detecta la entrada por IP y puerto, y el destino es SIEMPRE la IP a la que se une el juego.
 *
 * Las respuestas del relay se devuelven al juego con la IP/puerto del servidor como origen, así que
 * el juego cree que habla directo con el servidor. Los "pings" de la lista de servidores NO pasan
 * por el relay: se reenvían al servidor real para que sigas viendo su MOTD y jugadores.
 *
 * La app (y por tanto el relay) queda fuera del túnel gracias a addAllowedApplication,
 * por eso la conexión relay -> servidor real sale por la red normal sin bucles.
 */
class PornoHaxVpnService : VpnService() {

    companion object {
        private const val TAG = "PornoHaxVpn"

        const val EXTRA_HOSTS = "hosts"
        const val EXTRA_RELAY_PORT = "relay_port"
        const val EXTRA_GAME_PACKAGE = "game_package"

        private const val TUN_ADDRESS_V4 = "10.8.0.2"
        private const val TUN_ADDRESS_V6 = "fd00:8::2"
        private const val MTU = 1500
        private const val IPV4_HEADER = 20
        private const val IPV6_HEADER = 40
        private const val UDP_HEADER = 8
        private const val SOCKET_BUFFER_BYTES = 1 shl 20
        private const val SESSION_IDLE_TIMEOUT_MS = 120_000
        private const val PING_IDLE_TIMEOUT_MS = 8_000
        private const val MAX_ROUTED_ADDRESSES = 96
        private const val RESOLVE_BUDGET_MS = 4_000L

        /**
         * Prioridad de los hilos que mueven paquetes (igual que los hilos de red del relay). Con la
         * prioridad por defecto, cuando el juego satura la CPU el reenvio del tunel esperaba turno y
         * el ping subia a saltos.
         */
        private const val NET_THREAD_PRIORITY = 8

        /** true cuando el túnel está establecido y enrutando. */
        @Volatile
        var isRunning = false
            private set

        /** Último motivo de fallo (null si no hubo). Lo lee [Services] para avisar al usuario. */
        @Volatile
        var lastError: String? = null
            private set

        /** Token del túnel vigente: un hilo viejo que termina tarde no debe pisar el estado del nuevo. */
        @Volatile
        private var activeTunnel: Any? = null

        /** IPs del servidor que están enrutadas al túnel (para diagnóstico). */
        @Volatile
        var routedAddresses: List<String> = emptyList()
            private set

        /**
         * Se llama cuando el juego empieza a conectarse a un servidor (nombre o IP, puerto).
         * [Services] lo usa para apuntar el relay a ese servidor.
         */
        @Volatile
        var serverDetected: ((host: String, port: Int) -> Unit)? = null

        /**
         * Version/protocolo que se anuncia al juego en los pongs de la lista de servidores.
         * El pong REAL trae la version mas nueva del servidor y el juego (p. ej. 1.21.111) lo marca
         * como "cliente desactualizado" y no deja unirse; por eso se reescribe con la version detectada del juego instalado.
         */
        @Volatile
        private var advertisedVersion: String? = null

        @Volatile
        private var advertisedProtocol: Int = 0

        fun setAdvertisedVersion(version: String?, protocol: Int?) {
            advertisedVersion = version
            advertisedProtocol = protocol ?: 0
        }

        /** Primer paquete de RakNet de una conexión: 0x05 + "magic" de 16 bytes. */
        private val RAKNET_MAGIC = byteArrayOf(
            0x00, 0xFF.toByte(), 0xFF.toByte(), 0x00, 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(), 0xFE.toByte(),
            0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0xFD.toByte(), 0x12, 0x34, 0x56, 0x78
        )

        /**
         * [hosts]: servidores cuyas IPs reales se enrutan al túnel (puede ir vacío: solo detección
         * por nombre). El primero es el servidor configurado y se resuelve con más insistencia.
         */
        fun start(context: Context, hosts: List<String>, relayPort: Int, gamePackage: String?) {
            lastError = null
            isRunning = false
            context.startService(
                Intent(context, PornoHaxVpnService::class.java)
                    .putExtra(EXTRA_HOSTS, hosts.toTypedArray())
                    .putExtra(EXTRA_RELAY_PORT, relayPort)
                    .putExtra(EXTRA_GAME_PACKAGE, gamePackage)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, PornoHaxVpnService::class.java))
        }
    }

    private class Session(
        val socket: DatagramSocket,
        val clientIp: ByteArray,
        val clientPort: Int,
        val serverIp: ByteArray,
        val serverPort: Int,
        /** Si no es null el tráfico va a este servidor real (pings) en vez de al relay. */
        val remote: InetSocketAddress? = null
    )

    private val sessions = ConcurrentHashMap<String, Session>()
    private val writeLock = Any()

    /** Ultima sesion hacia el relay usada: evita buscar en el mapa (y crear un String) por paquete. */
    @Volatile
    private var lastSession: Session? = null

    // Parámetros del túnel actual (los lee el hilo del túnel y los hilos de trabajo).
    @Volatile private var cfgRelayPort = 19132
    @Volatile private var cfgServerIps: List<ByteArray> = emptyList()
    private val loopback: InetAddress = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    /** DNS y pings se resuelven aquí: el bucle del túnel nunca debe bloquearse. */
    private var workers: ExecutorService? = null

    @Volatile
    private var running = false
    private var tun: ParcelFileDescriptor? = null
    private var worker: Thread? = null
    private var ipId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        // El servidor es opcional: sin él, la VPN detecta sola a qué servidor te unes.
        val hosts = intent.getStringArrayExtra(EXTRA_HOSTS)
            ?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        val relayPort = intent.getIntExtra(EXTRA_RELAY_PORT, 19132)
        val gamePackage = intent.getStringExtra(EXTRA_GAME_PACKAGE) ?: "com.mojang.minecraftpe"

        stopTunnel()
        lastError = null
        running = true
        VpnDns.reset()
        // Siempre deteccion automatica por nombre. El servidor guardado (si hay) solo anade rutas por
        // IP; antes limitaba la deteccion a ese unico nombre y cualquier otro servidor se saltaba PornoHax.
        VpnDns.hijackOnly = null
        workers = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "PornoHaxVpn-work").apply { isDaemon = true }
        }
        worker = thread(name = "PornoHaxVpn", isDaemon = true, priority = NET_THREAD_PRIORITY) {
            runTunnel(hosts, relayPort, gamePackage)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopTunnel()
        super.onDestroy()
    }

    override fun onRevoke() {
        // El usuario (o el sistema) quitó la VPN.
        stopTunnel()
        stopSelf()
        super.onRevoke()
    }

    private fun fail(message: String, error: Throwable? = null) {
        if (error != null) Log.e(TAG, message, error) else Log.e(TAG, message)
        lastError = message
    }

    private fun stopTunnel() {
        running = false
        isRunning = false
        routedAddresses = emptyList()
        runCatching { tun?.close() }
        tun = null
        lastSession = null
        sessions.values.forEach { runCatching { it.socket.close() } }
        sessions.clear()
        runCatching { workers?.shutdownNow() }
        workers = null
        worker?.interrupt()
        worker = null
    }

    private fun usable(address: InetAddress): Boolean =
        (address is Inet4Address || address is Inet6Address) &&
            !address.isLoopbackAddress &&
            !address.isAnyLocalAddress &&
            !address.isLinkLocalAddress

    /** Resuelve el host a TODAS las IPs (v4 y v6). Varias pasadas: el DNS rotativo cambia de IP. */
    private fun resolveServerAddresses(host: String, passes: Int): List<InetAddress> {
        val found = LinkedHashMap<String, InetAddress>()
        repeat(passes) { attempt ->
            runCatching {
                InetAddress.getAllByName(host).forEach { address ->
                    if (usable(address)) address.hostAddress?.let { found.putIfAbsent(it, address) }
                }
            }
            if (attempt < passes - 1) runCatching { Thread.sleep(150) }
        }
        return found.values.toList()
    }

    /**
     * Todas las IPs reales que entran al túnel. Las IP literales no necesitan DNS; los nombres se
     * resuelven en paralelo con un tope de tiempo para no retrasar el arranque.
     */
    private fun resolveRoutes(hosts: List<String>): List<InetAddress> {
        val result = LinkedHashMap<String, InetAddress>()
        val names = ArrayList<Pair<Int, String>>()
        hosts.forEachIndexed { index, host ->
            if ((host.contains(':') || host.all { it.isDigit() || it == '.' })) {
                runCatching { InetAddress.getByName(host) }.getOrNull()
                    ?.takeIf { usable(it) }
                    ?.let { address -> address.hostAddress?.let { result.putIfAbsent(it, address) } }
            } else {
                names += index to host
            }
        }
        if (names.isNotEmpty()) {
            val pool = Executors.newFixedThreadPool(minOf(names.size, 6)) { r ->
                Thread(r, "PornoHaxVpn-resolve").apply { isDaemon = true }
            }
            val futures = names.map { (index, host) ->
                // El servidor configurado (index 0) se resuelve varias veces; los demás una sola.
                pool.submit<List<InetAddress>> { resolveServerAddresses(host, if (index == 0) 4 else 1) }
            }
            val deadline = System.currentTimeMillis() + RESOLVE_BUDGET_MS
            futures.forEach { future ->
                val left = (deadline - System.currentTimeMillis()).coerceAtLeast(50L)
                runCatching { future.get(left, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrNull()?.forEach { a ->
                    a.hostAddress?.let { result.putIfAbsent(it, a) }
                }
            }
            pool.shutdownNow()
        }
        return result.values.take(MAX_ROUTED_ADDRESSES)
    }

    private fun runTunnel(hosts: List<String>, relayPort: Int, gamePackage: String) {
        // Servidores conocidos: sus IPs reales también entran al túnel para poder unirse por IP directa.
        // Si alguno no se puede resolver NO es un error: queda la detección automática por nombre.
        val addresses = resolveRoutes(hosts)
        val addressTexts = addresses.mapNotNull { it.hostAddress }
        Log.i(TAG, "Auto-detect ON; fixed routes=${addressTexts.size} -> relay 127.0.0.1:$relayPort for $gamePackage")

        if (!running) {
            Log.i(TAG, "Start cancelled before the tunnel was established")
            return
        }

        cfgRelayPort = relayPort
        cfgServerIps = addresses.map { it.address }

        val pfd = try {
            val builder = Builder()
                .setSession("PornoHax")
                .addAddress(TUN_ADDRESS_V4, 32)
                .setMtu(MTU)
                .setBlocking(true)
                // DNS propio: así vemos a qué servidor se une el jugador.
                .addDnsServer(VpnDns.DNS_ADDRESS)
                .addRoute(VpnDns.DNS_ADDRESS, 32)
                .addRoute(VpnDns.FAKE_POOL_BASE, VpnDns.FAKE_POOL_PREFIX)
            if (addresses.any { it is Inet6Address }) {
                builder.addAddress(TUN_ADDRESS_V6, 128)
            }
            addresses.forEach { address ->
                builder.addRoute(address, if (address is Inet4Address) 32 else 128)
            }
            builder.addAllowedApplication(gamePackage)
            builder.establish()
        } catch (e: PackageManager.NameNotFoundException) {
            fail("El juego seleccionado no está instalado: $gamePackage", e)
            null
        } catch (e: Exception) {
            fail("No se pudo crear la VPN: ${e.message}", e)
            null
        }

        if (pfd == null) {
            if (lastError == null) fail("La VPN no se pudo establecer (¿falta el permiso de VPN?)")
            stopSelf()
            return
        }

        val token = Any()
        activeTunnel = token
        tun = pfd
        routedAddresses = addressTexts
        isRunning = true
        Log.i(TAG, "VPN established")

        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buffer = ByteArray(MTU + 64)

        try {
            while (running) {
                val length = input.read(buffer)
                if (length < 0) break
                if (length == 0) continue
                runCatching {
                    handlePacket(buffer, length, output)
                }.onFailure { Log.w(TAG, "packet error: ${it.message}") }
            }
        } catch (e: IOException) {
            if (running) Log.w(TAG, "tun read ended: ${e.message}")
        } finally {
            Log.i(TAG, "VPN loop finished")
            // Solo el hilo vigente toca el estado compartido: un hilo viejo que termina tarde
            // no debe marcar como caida una VPN nueva ya levantada.
            if (activeTunnel === token) {
                activeTunnel = null
                isRunning = false
                routedAddresses = emptyList()
            }
            running = false
            sessions.values.forEach { runCatching { it.socket.close() } }
            sessions.clear()
            runCatching { pfd.close() }
        }
    }

    private fun handlePacket(buf: ByteArray, length: Int, output: FileOutputStream) {
        if (length < 1) return
        when ((buf[0].toInt() shr 4) and 0xF) {
            4 -> handleIpv4(buf, length, output)
            6 -> handleIpv6(buf, length, output)
        }
    }

    private fun handleIpv4(buf: ByteArray, length: Int, output: FileOutputStream) {
        if (length < IPV4_HEADER + 8) return
        val ihl = (buf[0].toInt() and 0xF) * 4
        if (ihl < IPV4_HEADER || length < ihl + 8) return

        val protocol = buf[9].toInt() and 0xFF
        // TCP no se soporta dentro del túnel: se rechaza al instante (RST) para que quien lo intente
        // (p. ej. DNS privado por TCP/TLS) falle rápido y use el camino normal, sin esperar timeouts.
        if (protocol == 6) {
            // TCP hacia una IP falsa = no era un servidor de juego (HTTPS, CDN...): se aprende para que
            // el proximo DNS de ese nombre devuelva su IP real y no vuelva a desviarse.
            val dst = u32(buf, 16)
            if (VpnDns.isFakeIp(dst)) VpnDns.nameForFakeIp(dst)?.let { VpnDns.markNotGameServer(it) }
            sendTcpReset(buf, length, ihl, output)
            return
        }
        if (protocol != 17) return // solo UDP

        // Fragmentos: no soportados (el MTU del túnel evita fragmentar).
        val fragField = u16(buf, 6)
        if ((fragField and 0x3FFF) != 0) return

        val totalLength = u16(buf, 2).coerceAtMost(length)
        val clientIp = buf.copyOfRange(12, 16)
        val serverIp = buf.copyOfRange(16, 20)
        val serverIpInt = u32(buf, 16)

        when {
            // DNS propio
            serverIp.contentEquals(VpnDns.DNS_ADDRESS_BYTES) -> handleDns(buf, ihl, totalLength, clientIp, output)

            // IP falsa entregada por nuestro DNS: es un servidor detectado automáticamente
            VpnDns.isFakeIp(serverIpInt) -> {
                val name = VpnDns.nameForFakeIp(serverIpInt) ?: return
                forwardUdp(buf, ihl, totalLength, clientIp, serverIp, name, output)
            }

            // IP real de un servidor conocido: cualquier puerto (un mismo host puede alojar varios
            // servidores, p. ej. 10001..10005). Así también se detecta la entrada por IP y puerto.
            cfgServerIps.any { it.contentEquals(serverIp) } ->
                forwardUdp(buf, ihl, totalLength, clientIp, serverIp, null, output)
        }
    }

    private fun handleIpv6(buf: ByteArray, length: Int, output: FileOutputStream) {
        if (length < IPV6_HEADER + UDP_HEADER) return
        var next = buf[6].toInt() and 0xFF
        var offset = IPV6_HEADER
        // Salta cabeceras de extensión simples (hop-by-hop, routing, destination options).
        while (next == 0 || next == 43 || next == 60) {
            if (offset + 8 > length) return
            val extLength = ((buf[offset + 1].toInt() and 0xFF) + 1) * 8
            next = buf[offset].toInt() and 0xFF
            offset += extLength
        }
        if (next != 17) return // solo UDP (fragmentos IPv6 no soportados)
        if (offset + UDP_HEADER > length) return

        val clientIp = buf.copyOfRange(8, 24)
        val serverIp = buf.copyOfRange(24, 40)
        if (cfgServerIps.none { it.contentEquals(serverIp) }) return

        val totalLength = (IPV6_HEADER + u16(buf, 4)).coerceAtMost(length)
        forwardUdp(buf, offset, totalLength, clientIp, serverIp, null, output)
    }

    /** Consulta DNS del juego: se contesta en un hilo de trabajo (resolver puede tardar). */
    private fun handleDns(buf: ByteArray, udpOffset: Int, totalLength: Int, clientIp: ByteArray, output: FileOutputStream) {
        val dstPort = u16(buf, udpOffset + 2)
        if (dstPort != 53) return
        val clientPort = u16(buf, udpOffset)
        val udpLength = u16(buf, udpOffset + 4)
        val payloadOffset = udpOffset + UDP_HEADER
        val payloadLength = minOf(udpLength - UDP_HEADER, totalLength - payloadOffset)
        if (payloadLength < 12) return
        val query = buf.copyOfRange(payloadOffset, payloadOffset + payloadLength)

        workers?.execute {
            val response = runCatching { VpnDns.answer(query, query.size) }.getOrNull() ?: return@execute
            runCatching {
                writeUdpToTun(output, VpnDns.DNS_ADDRESS_BYTES, 53, clientIp, clientPort, response, response.size)
            }.onFailure { Log.w(TAG, "dns reply failed: ${it.message}") }
        }
    }

    /**
     * UDP del juego hacia un servidor. [udpOffset] es donde empieza la cabecera UDP dentro de [buf].
     * [serverName] es el nombre detectado por DNS (null si es una IP real conocida).
     */
    private fun forwardUdp(
        buf: ByteArray,
        udpOffset: Int,
        totalLength: Int,
        clientIp: ByteArray,
        serverIp: ByteArray,
        serverName: String?,
        output: FileOutputStream
    ) {
        val clientPort = u16(buf, udpOffset)
        val dstPort = u16(buf, udpOffset + 2)

        val udpLength = u16(buf, udpOffset + 4)
        val payloadOffset = udpOffset + UDP_HEADER
        val payloadLength = minOf(udpLength - UDP_HEADER, totalLength - payloadOffset)
        if (payloadLength <= 0) return

        val first = buf[payloadOffset].toInt() and 0xFF

        // Destino real: el nombre detectado por DNS o, si entró por IP, la IP a la que se une el juego.
        // (Antes, con un servidor guardado se usaba SIEMPRE ese host aunque el juego entrara a otro.)
        val target: String? = serverName ?: InetAddress.getByAddress(serverIp).hostAddress

        // Ping de la lista de servidores (RakNet 0x01 / 0x02): al servidor REAL, no al relay.
        // Ahora también para servidores añadidos por IP, así ves su MOTD y jugadores.
        if (target != null && (first == 0x01 || first == 0x02)) {
            val ping = buf.copyOfRange(payloadOffset, payloadOffset + payloadLength)
            forwardPing(target, dstPort, clientIp, clientPort, serverIp, ping, output)
            return
        }

        // Primer paquete de una conexión real: aquí sabemos a qué servidor se une el jugador.
        if (isOpenConnectionRequest(buf, payloadOffset, payloadLength)) {
            if (!target.isNullOrBlank()) {
                runCatching { serverDetected?.invoke(target, dstPort) }
                    .onFailure { Log.w(TAG, "serverDetected failed: ${it.message}") }
            }
        }

        val relayPort = cfgRelayPort

        // Camino rapido: casi todos los paquetes son de la misma sesion, y comparar campos no crea
        // basura. Antes se armaba un String (joinToString) por CADA paquete del juego, cientos por
        // segundo, y el GC pausaba el unico hilo que lee el tunel (lag).
        val last = lastSession
        if (last != null && last.remote == null && last.clientPort == clientPort &&
            last.serverPort == dstPort && !last.socket.isClosed && last.serverIp.contentEquals(serverIp)
        ) {
            last.socket.send(DatagramPacket(buf, payloadOffset, payloadLength, loopback, relayPort))
            return
        }

        val key = "$clientPort-${serverIp.joinToString(",")}-$dstPort"
        var session = sessions[key]
        if (session == null || session.socket.isClosed) {
            // Socket en loopback: el relay solo escucha ahí y contesta a este puerto.
            val socket = DatagramSocket(InetSocketAddress(loopback, 0))
            // Buffer grande: al entrar a un servidor llegan cientos de KB de chunks de golpe y con
            // el buffer por defecto el kernel descartaba datagramas (RakNet retransmite = lag).
            runCatching {
                socket.receiveBufferSize = SOCKET_BUFFER_BYTES
                socket.sendBufferSize = SOCKET_BUFFER_BYTES
            }
            session = Session(socket, clientIp, clientPort, serverIp, dstPort)
            sessions[key] = session
            // Sesion nueva hacia un servidor (por nombre o por IP): apunta el relay aunque el primer
            // paquete no haya sido el 0x05 (reconexion, paquete perdido...).
            if (!target.isNullOrBlank()) {
                runCatching { serverDetected?.invoke(target, dstPort) }
                    .onFailure { Log.w(TAG, "serverDetected failed: ${it.message}") }
            }
            Log.i(TAG, "Game udp/$clientPort -> relay 127.0.0.1:$relayPort (new session, server=$target:$dstPort)")
            startReceiver(key, session, output, SESSION_IDLE_TIMEOUT_MS)
        }

        lastSession = session
        session.socket.send(DatagramPacket(buf, payloadOffset, payloadLength, loopback, relayPort))
    }

    private fun isOpenConnectionRequest(buf: ByteArray, offset: Int, length: Int): Boolean {
        if (length < 17 || (buf[offset].toInt() and 0xFF) != 0x05) return false
        for (i in RAKNET_MAGIC.indices) {
            if (buf[offset + 1 + i] != RAKNET_MAGIC[i]) return false
        }
        return true
    }

    /** Destino real de un ping: el mundo detectado si es la direccion reservada, o el servidor por nombre/IP. */
    private fun resolvePingRemote(name: String, port: Int): InetSocketAddress? {
        return InetSocketAddress(InetAddress.getByName(name), port)
    }

    /** Reenvía un ping al servidor real (fuera del túnel) y devuelve el pong al juego. */
    private fun forwardPing(
        serverName: String,
        serverPort: Int,
        clientIp: ByteArray,
        clientPort: Int,
        serverIp: ByteArray,
        payload: ByteArray,
        output: FileOutputStream
    ) {
        val key = "ping-$clientPort-${serverIp.joinToString(",")}-$serverPort"
        workers?.execute {
            try {
                val existing = sessions[key]
                val session = if (existing != null && !existing.socket.isClosed) {
                    existing
                } else {
                    val remote = resolvePingRemote(serverName, serverPort) ?: return@execute
                    val socket = DatagramSocket()
                    // Un mundo de este mismo telefono (loopback) no sale por ninguna red: no se protege.
                    if (!remote.address.isLoopbackAddress && !protect(socket)) {
                        socket.close()
                        return@execute
                    }
                    Session(socket, clientIp, clientPort, serverIp, serverPort, remote).also {
                        sessions[key] = it
                        startReceiver(key, it, output, PING_IDLE_TIMEOUT_MS)
                    }
                }
                val remote = session.remote ?: return@execute
                session.socket.send(DatagramPacket(payload, payload.size, remote))
            } catch (e: Exception) {
                Log.w(TAG, "ping to $serverName:$serverPort failed: ${e.message}")
            }
        }
    }

    /**
     * RakNet Unconnected Pong (0x1C): id(1) + hora(8) + guid(8) + magic(16) + largo(2) + texto.
     * Texto: "MCPE;motd;protocolo;version;jugadores;max;guid;submotd;modo;1;puerto4;puerto6".
     * Devuelve el pong con protocolo/version cambiados, o null si no hay que tocarlo.
     */
    private fun rewritePong(rx: ByteArray, length: Int): ByteArray? {
        val version = advertisedVersion ?: return null
        val protocol = advertisedProtocol
        if (protocol <= 0 || length < 35 || (rx[0].toInt() and 0xFF) != 0x1C) return null
        val textLen = ((rx[33].toInt() and 0xFF) shl 8) or (rx[34].toInt() and 0xFF)
        if (35 + textLen > length) return null
        val fields = String(rx, 35, textLen, Charsets.UTF_8).split(';').toMutableList()
        if (fields.size < 4) return null
        fields[2] = protocol.toString()
        fields[3] = version
        val newText = fields.joinToString(";").toByteArray(Charsets.UTF_8)
        val out = ByteArray(35 + newText.size)
        System.arraycopy(rx, 0, out, 0, 33)
        out[33] = (newText.size shr 8).toByte()
        out[34] = newText.size.toByte()
        System.arraycopy(newText, 0, out, 35, newText.size)
        return out
    }

    /** Lee lo que responde el relay (o el servidor en los pings) y lo devuelve al juego. */
    private fun startReceiver(key: String, session: Session, output: FileOutputStream, idleTimeoutMs: Int) {
        thread(name = "PornoHaxVpn-rx-${session.clientPort}", isDaemon = true, priority = NET_THREAD_PRIORITY) {
            val rx = ByteArray(4096)
            val packet = DatagramPacket(rx, rx.size)
            try {
                session.socket.soTimeout = idleTimeoutMs
                while (running && !session.socket.isClosed) {
                    packet.setLength(rx.size)
                    session.socket.receive(packet)
                    runCatching {
                        var data = rx
                        var len = packet.length
                        // Los pings van al servidor real: su pong se reescribe con la version elegida.
                        if (session.remote != null) {
                            rewritePong(rx, len)?.let { data = it; len = it.size }
                        }
                        writeUdpToTun(
                            output, session.serverIp, session.serverPort,
                            session.clientIp, session.clientPort, data, len
                        )
                    }.onFailure { Log.w(TAG, "write to tun failed: ${it.message}") }
                }
            } catch (_: SocketTimeoutException) {
                // sesión inactiva
            } catch (_: IOException) {
                // socket cerrado
            } finally {
                runCatching { session.socket.close() }
                sessions.remove(key, session)
            }
        }
    }

    /** Responde a un SYN de TCP con RST+ACK (IPv4). El resto de paquetes TCP se ignoran. */
    private fun sendTcpReset(buf: ByteArray, length: Int, ihl: Int, output: FileOutputStream) {
        if (length < ihl + 20) return
        val flags = buf[ihl + 13].toInt() and 0xFF
        val isSyn = (flags and 0x02) != 0 && (flags and 0x10) == 0
        if (!isSyn) return

        val clientIp = buf.copyOfRange(12, 16)
        val serverIp = buf.copyOfRange(16, 20)
        val clientPort = u16(buf, ihl)
        val serverPort = u16(buf, ihl + 2)
        val ack = (u32(buf, ihl + 4).toLong() and 0xFFFFFFFFL) + 1L

        val pkt = ByteArray(IPV4_HEADER + 20)
        pkt[0] = 0x45.toByte()
        putU16(pkt, 2, pkt.size)
        putU16(pkt, 4, nextIpId())
        pkt[6] = 0x40 // DF
        pkt[8] = 64 // TTL
        pkt[9] = 6 // TCP
        System.arraycopy(serverIp, 0, pkt, 12, 4)
        System.arraycopy(clientIp, 0, pkt, 16, 4)
        putU16(pkt, 10, checksum(pkt, 0, IPV4_HEADER, null))

        putU16(pkt, 20, serverPort)
        putU16(pkt, 22, clientPort)
        // seq = 0 (ya está a cero)
        pkt[28] = (ack ushr 24).toByte()
        pkt[29] = (ack ushr 16).toByte()
        pkt[30] = (ack ushr 8).toByte()
        pkt[31] = ack.toByte()
        pkt[32] = 0x50 // cabecera de 5 palabras
        pkt[33] = 0x14 // RST + ACK

        val pseudo = ByteArray(12)
        System.arraycopy(serverIp, 0, pseudo, 0, 4)
        System.arraycopy(clientIp, 0, pseudo, 4, 4)
        pseudo[9] = 6
        putU16(pseudo, 10, 20)
        putU16(pkt, 36, checksum(pkt, 20, 20, pseudo))

        synchronized(writeLock) { output.write(pkt) }
    }

    /** Escribe un datagrama UDP en el túnel con [serverIp]:[serverPort] como origen. */
    private fun writeUdpToTun(
        output: FileOutputStream,
        serverIp: ByteArray,
        serverPort: Int,
        clientIp: ByteArray,
        clientPort: Int,
        payload: ByteArray,
        payloadLength: Int
    ) {
        val isV6 = serverIp.size == 16
        val ipHeader = if (isV6) IPV6_HEADER else IPV4_HEADER
        val udpLength = UDP_HEADER + payloadLength
        val total = ipHeader + udpLength
        if (total > MTU) {
            Log.w(TAG, "Dropping oversized reply ($total > $MTU)")
            return
        }

        val pkt = ByteArray(total)
        val pseudo: ByteArray
        if (!isV6) {
            // --- IPv4 ---
            pkt[0] = 0x45.toByte()
            putU16(pkt, 2, total)
            putU16(pkt, 4, nextIpId())
            pkt[6] = 0x40 // DF
            pkt[8] = 64 // TTL
            pkt[9] = 17 // UDP
            System.arraycopy(serverIp, 0, pkt, 12, 4) // origen = servidor real
            System.arraycopy(clientIp, 0, pkt, 16, 4) // destino = juego
            putU16(pkt, 10, checksum(pkt, 0, IPV4_HEADER, null))

            pseudo = ByteArray(12)
            System.arraycopy(serverIp, 0, pseudo, 0, 4)
            System.arraycopy(clientIp, 0, pseudo, 4, 4)
            pseudo[9] = 17
            putU16(pseudo, 10, udpLength)
        } else {
            // --- IPv6 ---
            pkt[0] = 0x60.toByte()
            putU16(pkt, 4, udpLength) // payload length
            pkt[6] = 17 // next header = UDP
            pkt[7] = 64 // hop limit
            System.arraycopy(serverIp, 0, pkt, 8, 16) // origen = servidor real
            System.arraycopy(clientIp, 0, pkt, 24, 16) // destino = juego

            pseudo = ByteArray(40)
            System.arraycopy(serverIp, 0, pseudo, 0, 16)
            System.arraycopy(clientIp, 0, pseudo, 16, 16)
            putU16(pseudo, 34, udpLength) // upper-layer length (32 bits)
            pseudo[39] = 17
        }

        // --- UDP ---
        putU16(pkt, ipHeader, serverPort)
        putU16(pkt, ipHeader + 2, clientPort)
        putU16(pkt, ipHeader + 4, udpLength)
        System.arraycopy(payload, 0, pkt, ipHeader + UDP_HEADER, payloadLength)

        var udpSum = checksum(pkt, ipHeader, udpLength, pseudo)
        if (udpSum == 0) udpSum = 0xFFFF
        putU16(pkt, ipHeader + 6, udpSum)

        synchronized(writeLock) {
            output.write(pkt)
        }
    }

    private fun nextIpId(): Int = synchronized(writeLock) { ipId = (ipId + 1) and 0xFFFF; ipId }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun u32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 24) or ((b[off + 1].toInt() and 0xFF) shl 16) or
            ((b[off + 2].toInt() and 0xFF) shl 8) or (b[off + 3].toInt() and 0xFF)

    private fun putU16(b: ByteArray, off: Int, value: Int) {
        b[off] = (value shr 8).toByte()
        b[off + 1] = value.toByte()
    }

    /** Checksum de Internet (RFC 1071). `prefix` es la pseudo-cabecera opcional. */
    private fun checksum(data: ByteArray, off: Int, len: Int, prefix: ByteArray?): Int {
        var sum = 0L
        fun add(arr: ByteArray, start: Int, count: Int) {
            var i = start
            val end = start + count
            while (i + 1 < end) {
                sum += ((arr[i].toInt() and 0xFF) shl 8) or (arr[i + 1].toInt() and 0xFF)
                i += 2
            }
            if (i < end) sum += (arr[i].toInt() and 0xFF) shl 8
        }
        if (prefix != null) add(prefix, 0, prefix.size)
        add(data, off, len)
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }
}
