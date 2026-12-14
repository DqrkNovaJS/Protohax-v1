package com.pornohax.client.hax.cheat.module

import com.pornohax.client.hax.cheat.value.NamedChoice

enum class CheatCategory(override val choiceName: String) : NamedChoice {
	COMBAT("Combat"),
	MOVEMENT("Movement"),
	VISUAL("Visual"),
	MISC("Misc")
}
