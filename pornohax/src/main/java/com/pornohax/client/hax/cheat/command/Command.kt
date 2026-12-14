package com.pornohax.client.hax.cheat.command

import com.pornohax.client.hax.game.GameSession

abstract class Command(vararg alias: String) {

    val alias: Array<String>

    init {
        if (alias.isEmpty()) {
            throw IllegalArgumentException("there must be an name for a command")
        }
        this.alias = alias.map { it }.toTypedArray()
    }

    abstract fun exec(args: Array<String>, session: GameSession)
}
