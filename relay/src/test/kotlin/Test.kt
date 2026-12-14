import com.pornohax.client.relay.address.PornoHaxAddress
import com.pornohax.client.relay.definition.Definitions
import com.pornohax.client.relay.listener.AutoCodecPacketListener
import com.pornohax.client.relay.listener.GamingPacketHandler
import com.pornohax.client.relay.listener.TransferPacketListener
import com.pornohax.client.relay.listener.OnlineLoginPacketListener
import com.pornohax.client.relay.util.authorize
import com.pornohax.client.relay.util.captureGamePacket
import com.pornohax.client.relay.util.refresh
import net.raphimc.minecraftauth.MinecraftAuth

fun main() {
    val localAddress = PornoHaxAddress("0.0.0.0", 19132)
    val remoteAddress = PornoHaxAddress("ntest.easecation.net", 19132)

    Definitions.loadBlockPalette()

    var fullBedrockSession = authorize()
    if (fullBedrockSession.isExpired) {
        fullBedrockSession = fullBedrockSession.refresh()
    }

    captureGamePacket(
        localAddress = localAddress,
        remoteAddress = remoteAddress
    ) {
        listeners.add(AutoCodecPacketListener(this))
        listeners.add(OnlineLoginPacketListener(this, fullBedrockSession))
        listeners.add(GamingPacketHandler(this))
        listeners.add(TransferPacketListener(this))
        listeners.add(MessagePacketListener(this))
    }
    println("Relay started at ${localAddress.hostName}:${localAddress.port}")
}
