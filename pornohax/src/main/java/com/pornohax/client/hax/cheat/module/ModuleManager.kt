package com.pornohax.client.hax.cheat.module

import com.pornohax.client.hax.cheat.module.impl.combat.*
import com.pornohax.client.hax.cheat.module.impl.misc.*
import com.pornohax.client.hax.cheat.module.impl.movement.*
import com.pornohax.client.hax.cheat.module.impl.visual.ModuleAntiBlind
import com.pornohax.client.hax.cheat.module.impl.visual.ModuleHitEffect
import com.pornohax.client.hax.cheat.module.impl.visual.ModuleNoHurtCam
import com.pornohax.client.hax.game.GameSession

class ModuleManager(private val session: GameSession) {

    val modules = mutableListOf<CheatModule>()

    fun registerModule(module: CheatModule) {
		module.session = session
		module.moduleManager = this
        modules.add(module)
        module.register(session.eventManager)
    }

    fun init() {
        registerModule(ModuleFly())
        registerModule(ModuleVelocity())
        registerModule(ModuleKillAura())
        registerModule(ModuleSpammer())
        registerModule(ModuleBGM())
        registerModule(ModuleDisabler())
        registerModule(ModuleOpFightBot())
        registerModule(ModuleNoSkin())
        registerModule(ModuleDeviceSpoof())
        registerModule(ModuleResourcePackSpoof())
        registerModule(ModuleTargets())
        registerModule(ModuleNoFall())
        registerModule(ModuleAntiBlind())
        registerModule(ModuleFastBreak())
        registerModule(ModuleBlink())
        registerModule(ModuleBlockFly())
        registerModule(ModuleInventoryHelper())
		registerModule(ModuleAirJump())
		registerModule(ModuleClip())
		registerModule(ModuleNoHurtCam())
		registerModule(ModuleSurround())
		registerModule(ModuleCrystalAura())
		registerModule(ModuleHitEffect())
		registerModule(ModuleMiner())
		registerModule(ModuleSpeed())
    }

	inline fun <reified T : CheatModule> getModule(t: Class<T>): T {
		return modules.filterIsInstance<T>().first()
	}
}
