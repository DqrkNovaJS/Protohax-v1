package com.pornohax.client.hax.cheat.module

import com.pornohax.client.hax.game.GameSession
import com.pornohax.client.hax.game.event.GameEventCancellable

class EventModuleToggle(session: GameSession, val module: CheatModule, val targetState: Boolean) : GameEventCancellable(session, "module_toggle")
