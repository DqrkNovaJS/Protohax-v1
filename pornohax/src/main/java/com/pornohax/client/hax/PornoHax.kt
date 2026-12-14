package com.pornohax.client.hax

import java.io.File

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.hax.cheat.command.CommandManager
import com.pornohax.client.hax.cheat.config.ConfigManagerFileSystem
import com.pornohax.client.hax.cheat.config.section.ConfigSectionModule
import com.pornohax.client.hax.cheat.module.CheatModule
import com.pornohax.client.hax.cheat.module.ModuleManager
import com.pornohax.client.hax.game.GameSession
import com.pornohax.client.hax.session.MinecraftRelaySession
import com.pornohax.client.hax.session.PornoHaxAdapter

object PornoHax {
    private val core by lazy {
        val g = GameSession()
        val m = ModuleManager(g).apply { init() }
        CommandManager(g).init(m)
        g to m
    }
    private val game get() = core.first

    /** Módulos registrados, para el overlay. */
    val modules: List<CheatModule> get() = core.second.modules

    fun configManager(dir: File) = ConfigManagerFileSystem(dir, ".json").apply {
        addSection(ConfigSectionModule(core.second))
    }

    fun attach(session: PornoHaxRelaySession) {
        game.netSession = MinecraftRelaySession(session)
        session.listeners.add(PornoHaxAdapter(game))
    }
}
