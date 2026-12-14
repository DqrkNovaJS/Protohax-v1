package com.pornohax.client.hax.cheat.module.impl.combat

import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.cheat.value.Choice
import com.pornohax.client.hax.game.event.EventPacketInbound
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket

class ModuleVelocity : CheatModule("Velocity", CheatCategory.COMBAT) {

    private var modeValue by choiceValue("Mode", arrayOf(Vanilla, Simple), Vanilla)

	private object Vanilla : Choice("Vanilla") {

		private val handlePacketInbound = handle<EventPacketInbound> {
			if (packet is SetEntityMotionPacket) {
				cancel()
			}
		}
	}

	private object Simple : Choice("Simple") {

		private var horizontalValue by floatValue("Horizontal", 0f, 0f..1f)
		private var verticalValue by floatValue("Vertical", 0f, 0f..1f)

		private val handlePacketInbound = handle<EventPacketInbound> {
			if (packet is SetEntityMotionPacket) {
				packet.motion = packet.motion.mul(horizontalValue, verticalValue, horizontalValue)
			}
		}
	}
}
