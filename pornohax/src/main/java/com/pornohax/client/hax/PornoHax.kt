package com.pornohax.client.hax

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.hax.cheat.command.CommandManager
import com.pornohax.client.hax.cheat.module.ModuleManager
import com.pornohax.client.hax.game.GameSession
import com.pornohax.client.hax.session.MinecraftRelaySession
import com.pornohax.client.hax.session.PornoHaxAdapter

object PornoHax {
    private val game by lazy {
        GameSession().also { g ->
            val modules = ModuleManager(g).apply { init() }
            CommandManager(g).init(modules)
        }
    }

    fun attach(session: PornoHaxRelaySession) {
        game.netSession = MinecraftRelaySession(session)
        session.listeners.add(PornoHaxAdapter(game))
    }
}
