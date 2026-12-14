package com.pornohax.client.hax.cheat.module.impl.misc

import com.pornohax.client.hax.cheat.config.AbstractConfigManager
import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.game.event.EventPacketOutbound
import com.pornohax.client.hax.game.utils.constants.DeviceOS
import com.pornohax.client.hax.utils.jwtPayload
import com.pornohax.client.hax.utils.toHexString
import org.cloudburstmc.protocol.bedrock.data.InputMode
import org.cloudburstmc.protocol.bedrock.packet.LoginPacket
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket
import java.util.*
import kotlin.random.Random

class ModuleDeviceSpoof : CheatModule("DeviceSpoof", CheatCategory.MISC) {

    private var deviceIdValue by boolValue("DeviceId", true)
    private var platformValue by boolValue("Platform", true)

	private val handlePacketOutbound = handle<EventPacketOutbound> {
		if (packet is LoginPacket) {
			val body = jwtPayload(packet.clientJwt) ?: return@handle
			if (deviceIdValue) {
				body.addProperty("ClientRandomId", Random.nextLong())
				body.addProperty("DeviceId", Random.nextBytes(ByteArray(16)).toHexString())
			}
			if (platformValue) {
				body.addProperty("DeviceModel","Nintendo Switch")
				body.addProperty("DeviceOS", DeviceOS.NINTENDO)
				body.addProperty("CurrentInputMode", 2) // Touch
			}

			packet.clientJwt = "." + Base64.getEncoder().withoutPadding().encodeToString(AbstractConfigManager.DEFAULT_GSON.toJson(body).toByteArray(Charsets.UTF_8)) + "."
		} else if (platformValue && packet is PlayerAuthInputPacket) {
			packet.inputMode = InputMode.TOUCH
		}
	}
}
