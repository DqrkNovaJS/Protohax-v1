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
        // Va PRIMERO en la lista: el listener de login se queda con el LoginPacket y, si los módulos
        // fueran detrás, nunca lo verían (no sabrían el nombre, ni la versión, ni cargarían bloques).
        session.listeners.add(0, PornoHaxAdapter(game) { name -> modules.any { it.name == name && it.state } })
    }

    /** Enciende o apaga un módulo desde la ClickGui y lo avisa en el chat del juego. */
    fun toggle(module: CheatModule) {
        module.toggle()
        chat("${module.name} ${if (module.state) "§aON" else "§cOFF"}")
    }

    /** Mensaje en el chat del juego (si todavía no hay partida conectada no hace nada). */
    fun chat(message: String) {
        runCatching { game.chat(message) }
    }
}
