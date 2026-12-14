package com.pornohax.client.relay.listener

import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket

interface PornoHaxRelayPacketListener {

    fun beforeClientBound(packet: BedrockPacket): Boolean {
        return false
    }

    fun beforeServerBound(packet: BedrockPacket): Boolean {
        return false
    }

    fun afterClientBound(packet: BedrockPacket) {}

    fun afterServerBound(packet: BedrockPacket) {}

    /**
     * true si el listener cambio el contenido de [packet] (rotacion, movimiento, modo de
     * autoridad...). El relay normalmente reenvia los bytes originales sin tocar; si algun
     * listener dice que lo modifico, el paquete se vuelve a codificar para que el cambio llegue.
     * [fromClient] = true si lo mando el juego (hacia el servidor), false si viene del servidor.
     */
    fun isModified(packet: BedrockPacket, fromClient: Boolean): Boolean = false

    fun onDisconnect(reason: String) {}

}
