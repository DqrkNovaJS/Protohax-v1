package com.pornohax.client.hax.session

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.listener.PornoHaxRelayPacketListener
import org.cloudburstmc.protocol.bedrock.packet.*

interface MinecraftRelayPacketListener {
    /** Paquete que llega del SERVIDOR hacia el juego. true = dejarlo pasar, false = cancelarlo. */
    fun onPacketInbound(packet: BedrockPacket): Boolean = true
    /** Paquete que manda el JUEGO hacia el servidor. true = dejarlo pasar, false = cancelarlo. */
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

/**
 * Conecta el relay con los módulos.
 *
 * OJO con los nombres del relay: `beforeClientBound` se llama con lo que manda el JUEGO (hacia el
 * servidor) y `beforeServerBound` con lo que manda el SERVIDOR (hacia el juego). Los módulos usan
 * los nombres de punto de vista del jugador: outbound = juego -> servidor, inbound = servidor -> juego.
 * Antes estaban cruzados y ningún módulo recibía los paquetes correctos (por eso la ClickGui
 * encendía los módulos pero no pasaba nada en el servidor).
 *
 * [isActive] dice si un módulo está encendido por nombre; sirve para no volver a codificar paquetes
 * de bajo uso (skins, efectos...) cuando ningún módulo los toca.
 */
class PornoHaxAdapter(
    private val target: MinecraftRelayPacketListener,
    private val isActive: (String) -> Boolean = { false },
) : PornoHaxRelayPacketListener {

    /** Juego -> servidor. */
    override fun beforeClientBound(packet: BedrockPacket) = !target.onPacketOutbound(packet)

    /** Servidor -> juego. */
    override fun beforeServerBound(packet: BedrockPacket) = !target.onPacketInbound(packet)

    /** Se llama justo después de reenviar al servidor lo que mandó el juego: marca el "tick" de los módulos. */
    override fun afterClientBound(packet: BedrockPacket) = target.onPacketPostOutbound(packet)

    override fun onDisconnect(reason: String) = target.onDisconnect(false, reason)

    /**
     * El relay reenvía los bytes originales de cada paquete. Los módulos cambian paquetes ya
     * decodificados (rotación silenciosa, Fly, NoFall, Velocity...), así que los que se tocan
     * tienen que volver a codificarse o el cambio se perdería.
     */
    override fun isModified(packet: BedrockPacket, fromClient: Boolean): Boolean = if (fromClient) {
        // Juego -> servidor
        when (packet) {
            // Los toca el propio cliente de PornoHax (rotación, inventario, input de bloques) y módulos como Fly/NoFall.
            is PlayerAuthInputPacket,
            is MovePlayerPacket,
            is InventoryTransactionPacket,
            is ItemStackRequestPacket,
            is ClientCacheBlobStatusPacket -> true
            is ResourcePackClientResponsePacket -> isActive("ResourcePackSpoof")
            else -> false
        }
    } else {
        // Servidor -> juego
        when (packet) {
            // StartGame se fuerza a movimiento autoritativo por el servidor.
            is StartGamePacket,
            is ItemStackResponsePacket,
            is ClientCacheMissResponsePacket -> true
            is ResourcePacksInfoPacket,
            is ResourcePackStackPacket -> isActive("ResourcePackSpoof")
            is SetEntityMotionPacket -> isActive("Velocity")
            is SetEntityDataPacket,
            is AddEntityPacket -> isActive("AntiBlind")
            is AddPlayerPacket -> isActive("AntiBlind") || isActive("NoSkin")
            is PlayerListPacket,
            is PlayerSkinPacket -> isActive("NoSkin")
            else -> false
        }
    }
}
