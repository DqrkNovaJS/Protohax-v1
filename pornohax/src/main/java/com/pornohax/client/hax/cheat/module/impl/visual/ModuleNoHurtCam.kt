package com.pornohax.client.hax.cheat.module.impl.visual

import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.game.event.EventPacketInbound
import org.cloudburstmc.protocol.bedrock.data.entity.EntityEventType
import org.cloudburstmc.protocol.bedrock.packet.EntityEventPacket

class ModuleNoHurtCam : CheatModule("NoHurtCam", CheatCategory.VISUAL) {

	private val handlePacketInbound = handle<EventPacketInbound> {
		if (packet is EntityEventPacket && packet.runtimeEntityId == session.player.runtimeEntityId
			&& packet.type == EntityEventType.HURT) {

			cancel()
		}
	}
}
