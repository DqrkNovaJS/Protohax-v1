package com.pornohax.client.relay

import com.pornohax.client.relay.listener.PornoHaxRelayPacketListener
import io.netty.util.internal.PlatformDependent
import org.cloudburstmc.protocol.bedrock.BedrockClientSession
import org.cloudburstmc.protocol.bedrock.BedrockPeer
import org.cloudburstmc.protocol.bedrock.BedrockServerSession
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacketHandler
import org.cloudburstmc.protocol.bedrock.packet.UnknownPacket
import com.pornohax.client.relay.address.PornoHaxAddress
import java.util.*


class PornoHaxRelaySession internal constructor(
    peer: BedrockPeer,
    subClientId: Int,
    val pornohaxRelay: PornoHaxRelay
) {

    val server = ServerSession(peer, subClientId)

    @Volatile
    var remoteAddress: PornoHaxAddress? = pornohaxRelay.remoteAddress

    @Volatile
    var hasPendingTransfer = false
        private set

    @Volatile
    var client: ClientSession? = null
        internal set(value) {
            value?.let {
                it.codec = server.codec
                it.peer.codecHelper.blockDefinitions = server.peer.codecHelper.blockDefinitions
                it.peer.codecHelper.itemDefinitions = server.peer.codecHelper.itemDefinitions
                it.peer.codecHelper.cameraPresetDefinitions = server.peer.codecHelper.cameraPresetDefinitions
                it.peer.codecHelper.encodingSettings = server.peer.codecHelper.encodingSettings
            }
            field = value
            // La conexion al servidor ahora se hace en otro hilo: se publica el cliente primero y
            // despues se vacia la cola, asi ningun paquete se queda atascado esperando.
            flushQueue()
        }

    val listeners: MutableList<PornoHaxRelayPacketListener> = ArrayList()

    private val packetQueue: Queue<Pair<BedrockPacket, Boolean>> = PlatformDependent.newMpscQueue()

    /** Envia al servidor lo que se acumulo antes de que existiera el cliente (un solo consumidor a la vez). */
    @Synchronized
    private fun flushQueue() {
        val target = client ?: return
        while (true) {
            val pair = packetQueue.poll() ?: break
            if (pair.second) {
                target.sendPacketImmediately(pair.first)
            } else {
                target.sendPacket(pair.first)
            }
        }
    }

    /** true si algun listener (los modulos) cambio el contenido del paquete ya decodificado. */
    private fun anyModified(packet: BedrockPacket, fromClient: Boolean): Boolean =
        listeners.any {
            try {
                it.isModified(packet, fromClient)
            } catch (e: Throwable) {
                false
            }
        }

    fun clientBound(packet: BedrockPacket) {
        server.sendPacket(packet)
    }

    fun clientBoundImmediately(packet: BedrockPacket) {
        server.sendPacketImmediately(packet)
    }

    fun serverBound(packet: BedrockPacket) {
        val target = client
        if (target != null) {
            target.sendPacket(packet)
        } else {
            packetQueue.add(packet to false)
            flushQueue() // por si el cliente aparecio justo ahora
        }
    }

    fun serverBoundImmediately(packet: BedrockPacket) {
        val target = client
        if (target != null) {
            target.sendPacketImmediately(packet)
        } else {
            packetQueue.add(packet to true)
            flushQueue()
        }
    }

    inner class ServerSession(peer: BedrockPeer, subClientId: Int) :
        BedrockServerSession(peer, subClientId) {

        init {
            packetHandler = object : BedrockPacketHandler {
                override fun onDisconnect(reason: CharSequence) {
                    println("Client disconnect: $reason")
                    runCatching {
                        client?.disconnect()
                    }
                    listeners.forEach {
                        runCatching {
                            it.onDisconnect(reason.toString())
                        }
                    }
                    pornohaxRelay.removeSession(this@PornoHaxRelaySession)
                }
            }
        }

        override fun onPacket(wrapper: BedrockPacketWrapper) {
            listeners.forEach { listener ->
                try {
                    if (listener.beforeClientBound(wrapper.packet)) {
                        return
                    }
                } catch (e: Throwable) {
                    println("Before client bound error: ${e.stackTraceToString()}")
                }
            }

            if (anyModified(wrapper.packet, true)) {
                // Un modulo cambio el paquete: se vuelve a codificar (los bytes originales ya no sirven).
                serverBound(wrapper.packet)
            } else {
                val buffer = wrapper.packetBuffer
                    .retainedSlice()
                    .skipBytes(wrapper.headerLength)

                val unknownPacket = UnknownPacket()
                unknownPacket.payload = buffer
                unknownPacket.packetId = wrapper.packetId
                serverBound(unknownPacket)
            }

            listeners.forEach { listener ->
                try {
                    listener.afterClientBound(wrapper.packet)
                } catch (e: Throwable) {
                    println("After client bound error: ${e.stackTraceToString()}")
                }
            }
        }

    }

    inner class ClientSession(peer: BedrockPeer, subClientId: Int) :
        BedrockClientSession(peer, subClientId) {

        init {
            packetHandler = object : BedrockPacketHandler {

                override fun onDisconnect(reason: CharSequence) {
                    println("Server disconnect: $reason")
                    runCatching {
                        server.disconnect()
                    }
                    listeners.forEach {
                        runCatching {
                            it.onDisconnect(reason.toString())
                        }
                    }
                    pornohaxRelay.removeSession(this@PornoHaxRelaySession)
                }
            }
        }

        override fun onPacket(wrapper: BedrockPacketWrapper) {
            listeners.forEach { listener ->
                try {
                    if (listener.beforeServerBound(wrapper.packet)) {
                        return
                    }
                } catch (e: Throwable) {
                    println("Before server bound error: ${e.stackTraceToString()}")
                }
            }

            if (anyModified(wrapper.packet, false)) {
                // Un modulo cambio el paquete: se vuelve a codificar (los bytes originales ya no sirven).
                clientBound(wrapper.packet)
            } else {
                val buffer = wrapper.packetBuffer
                    .retainedSlice()
                    .skipBytes(wrapper.headerLength)

                val unknownPacket = UnknownPacket()
                unknownPacket.payload = buffer
                unknownPacket.packetId = wrapper.packetId
                clientBound(unknownPacket)
            }

            listeners.forEach { listener ->
                try {
                    listener.afterServerBound(wrapper.packet)
                } catch (e: Throwable) {
                    println("After server bound error: ${e.stackTraceToString()}")
                }
            }
        }

    }

    internal fun markTransferPending(address: PornoHaxAddress) {
        remoteAddress = address
        hasPendingTransfer = true
        pornohaxRelay.markTransferPending(address)
    }

}
