package com.pornohax.client.hax.cheat.command

import com.pornohax.client.hax.cheat.command.impl.CommandModule
import com.pornohax.client.hax.cheat.command.impl.CommandToggle
import com.pornohax.client.hax.cheat.module.ModuleManager
import com.pornohax.client.hax.game.GameSession
import com.pornohax.client.hax.game.event.EventManager
import com.pornohax.client.hax.game.event.EventPacketOutbound
import com.pornohax.client.hax.game.event.Listenable
import com.pornohax.client.hax.game.event.handle
import com.pornohax.client.hax.utils.logError
import org.cloudburstmc.protocol.bedrock.packet.TextPacket

class CommandManager(private val session: GameSession) : Listenable {

    val commandMap = mutableMapOf<String, Command>()

    fun registerCommand(command: Command) {
        command.alias.forEach {
            commandMap[it] = command
        }
    }

    fun init(moduleManager: ModuleManager) {
        registerCommand(CommandToggle(moduleManager))
        moduleManager.modules.forEach {
            if (it.values.isEmpty()) return@forEach
            registerCommand(CommandModule(it))
        }
    }

    fun exec(msg: String) {
        val args = msg.split(" ").toTypedArray()
        val command = commandMap[args[0].lowercase()]
        if (command == null) {
            session.chat("Command not found")
            return
        }

        try {
            command.exec(args.copyOfRange(1, args.size), session)
        } catch (e: Exception) {
            logError("execute command", e)
            session.chat("An error occurred while executing the command($e)")
        }
    }

	private val handlePacketOutbound = handle<EventPacketOutbound> {
		if (packet is TextPacket && packet.message.startsWith(PREFIX)) {
			exec(packet.message.substring(PREFIX.length))
			cancel()
		}
	}

	override val eventManager: EventManager
		get() = session.eventManager

    companion object {
        const val PREFIX = "-"
    }
}
