package com.pornohax.client.relay.listener

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.address.PornoHaxAddress
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket
import org.cloudburstmc.protocol.bedrock.packet.TransferPacket
import java.net.InetSocketAddress
import java.net.NetworkInterface

/**
 * Cuando el servidor manda un Transfer, en vez de dejar que el juego se conecte directo al
 * nuevo servidor (y se salte el relay), le decimos que vuelva a conectarse al relay y
 * recordamos el nuevo destino.
 *
 * [clientAddress] es la direccion a la que el JUEGO debe reconectarse (por ejemplo
 * 127.0.0.1:puerto). Si es null se usa la direccion de escucha del relay.
 * [remoteClientAddress] es la direccion (IP LAN de este telefono + puerto) para dispositivos que NO
 * son este telefono (PC, otro movil): 127.0.0.1 no les sirve porque seria su propio equipo.
 */
@Suppress("MemberVisibilityCanBePrivate")
class TransferPacketListener(
    val pornohaxRelaySession: PornoHaxRelaySession,
    val clientAddress: PornoHaxAddress? = null,
    val remoteClientAddress: PornoHaxAddress? = null
) : PornoHaxRelayPacketListener {

    override fun beforeServerBound(packet: BedrockPacket): Boolean {
        if (packet is TransferPacket) {
            val relay = pornohaxRelaySession.pornohaxRelay
            val remoteAddress = PornoHaxAddress(packet.address, packet.port)
            val target = (if (isRemoteClient()) remoteClientAddress else null) ?: clientAddress ?: relay.localAddress.let {
                // 0.0.0.0 no es una direccion a la que el juego pueda conectarse.
                if (it.hostName == "0.0.0.0") PornoHaxAddress("127.0.0.1", it.port) else it
            }
            pornohaxRelaySession.markTransferPending(remoteAddress)
            pornohaxRelaySession.clientBoundImmediately(TransferPacket().apply {
                address = target.hostName
                port = target.port
            })

            return true
        }
        return false
    }

    /** true si el juego que se conecto al relay corre en OTRO dispositivo (no en este telefono). */
    private fun isRemoteClient(): Boolean {
        val address = (pornohaxRelaySession.server.peer.socketAddress as? InetSocketAddress)?.address ?: return false
        if (address.isLoopbackAddress || address.isAnyLocalAddress) return false
        return runCatching { NetworkInterface.getByInetAddress(address) == null }.getOrDefault(true)
    }

}
