package com.pornohax.client.hax.cheat.module.impl.movement

import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.game.event.EventPacketOutbound
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket

class ModuleBlink : CheatModule("Blink", CheatCategory.MOVEMENT) {

    private val packetList = mutableListOf<BedrockPacket>()

	private val handlePacketOutbound = handle<EventPacketOutbound> {
		packetList.add(packet)
		cancel()
	}

    override fun onDisable() {
        for (packet in packetList) {
            session.netSession.outboundPacket(packet)
        }
        packetList.clear()
    }
}
