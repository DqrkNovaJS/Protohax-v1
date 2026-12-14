package com.pornohax.client.hax.cheat.module.impl.misc

import com.pornohax.client.hax.cheat.module.CheatCategory
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.cheat.module.impl.combat.ModuleTargets
import com.pornohax.client.hax.cheat.value.Choice
import com.pornohax.client.hax.game.entity.EntityPlayer
import com.pornohax.client.hax.game.event.EventTick
import com.pornohax.client.hax.utils.getRandomString
import com.pornohax.client.hax.utils.timing.MillisecondTimer
import org.cloudburstmc.protocol.bedrock.packet.TextPacket
import kotlin.random.Random

class ModuleSpammer : CheatModule("Spammer", CheatCategory.MISC) {

	private var modeValue by choiceValue("Mode", arrayOf(Spam(), KillSay()), "Spam")
    private var messageValue by stringValue("Message", "[!] I'm using PornoHax t<dot>me/protohax")
	private var randomSuffix by boolValue("RandomSuffix", true)

	private fun sendMessage(placeholders: Map<String, String>) {
		session.sendPacket(TextPacket().apply {
			type = TextPacket.Type.CHAT
			xuid = session.player.xuid
			sourceName = session.player.username
			platformChatId = ""
			setMessage(messageValue.let { if (randomSuffix) "$it >${getRandomString(10 + Random.nextInt(5))}<" else it }.let {
				var result = it
				placeholders.forEach { (k, v) -> result = result.replace(k, v) }
				result
			})
		})
	}

	private inner class Spam : Choice("Spam") {

		private var delayValue by intValue("Delay", 5000, 500..10000)

		private val spamTimer = MillisecondTimer()

		private val handleTick = handle<EventTick> {
			if (spamTimer.hasTimePassed(delayValue)) {
				sendMessage(emptyMap())
				spamTimer.reset()
			}
		}
	}

	private inner class KillSay : Choice("KillSay") {

		private val handleTargetKilled = handle<ModuleTargets.EventTargetKilled> {
			if (target is EntityPlayer) {
				sendMessage(mapOf("\$name" to target.username))
			}
		}
	}
}
