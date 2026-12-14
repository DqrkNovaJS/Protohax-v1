import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.listener.PornoHaxRelayPacketListener
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import org.cloudburstmc.protocol.bedrock.packet.TextPacket

@Suppress("MemberVisibilityCanBePrivate")
class MessagePacketListener(
    val pornohaxRelaySession: PornoHaxRelaySession
) : PornoHaxRelayPacketListener {

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is PlayerAuthInputPacket && packet.tick % 10 == 0L) {
            pornohaxRelaySession.clientBound(TextPacket().apply {
                type = TextPacket.Type.TIP
                isNeedsTranslation = false
                sourceName = ""
                message = "[PornoHaxRelay] v1.0"
                xuid = ""
                filteredMessage = ""
            })
        }
        return false
    }

}
