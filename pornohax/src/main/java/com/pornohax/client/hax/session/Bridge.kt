package com.pornohax.client.hax.session

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.listener.PornoHaxRelayPacketListener
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket

interface MinecraftRelayPacketListener {
    fun onPacketInbound(packet: BedrockPacket): Boolean = true
    fun onPacketOutbound(packet: BedrockPacket): Boolean = true
    fun onPacketPostOutbound(packet: BedrockPacket) {}
    fun onDisconnect(client: Boolean, reason: String) {}
}

/** Expone la sesión de PornoHax con la forma que esperan los módulos de PornoHax. */
class MinecraftRelaySession(private val pornohax: PornoHaxRelaySession) {
    var multithreadingSupported = false
    val peer get() = pornohax.server.peer
    val client get() = pornohax.client
    val codec get() = pornohax.server.codec
    fun inboundPacket(packet: BedrockPacket) = pornohax.clientBound(packet)
    fun outboundPacket(packet: BedrockPacket) = pornohax.serverBound(packet)
}

class PornoHaxAdapter(private val target: MinecraftRelayPacketListener) : PornoHaxRelayPacketListener {
    override fun beforeClientBound(packet: BedrockPacket) = !target.onPacketInbound(packet)
    override fun beforeServerBound(packet: BedrockPacket) = !target.onPacketOutbound(packet)
    override fun afterServerBound(packet: BedrockPacket) = target.onPacketPostOutbound(packet)
    override fun onDisconnect(reason: String) = target.onDisconnect(false, reason)
}
