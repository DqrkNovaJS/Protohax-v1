package com.pornohax.client.hax.cheat.module

import com.pornohax.client.hax.cheat.value.Choice
import com.pornohax.client.hax.cheat.value.ChoiceValue
import com.pornohax.client.hax.cheat.value.Configurable
import com.pornohax.client.hax.cheat.value.Value
import com.pornohax.client.hax.game.GameSession
import com.pornohax.client.hax.game.event.EventHook
import com.pornohax.client.hax.game.event.EventManager
import com.pornohax.client.hax.game.event.GameEvent
import com.pornohax.client.hax.game.event.Handler

abstract class CheatModule(val name: String, val category: CheatCategory,
                           val defaultOn: Boolean = false, val canToggle: Boolean = true) : Configurable {

    var state = defaultOn
        set(state) {
            if (field == state) return

			if (this::session.isInitialized) {
				val event = EventModuleToggle(session, this, state)
				session.eventManager.emit(event)
				if (event.isCanceled()) {
					return
				}
			}

            if (!canToggle) {
                onEnable()
                return
            }
            field = state

            if (state) {
                onEnable()
				this.values.forEach {
					if (it is ChoiceValue) it.active()
				}
            } else {
                onDisable()
				this.values.forEach {
					if (it is ChoiceValue) it.inactive()
				}
            }
        }

	protected val handlers = mutableListOf<EventHook<in GameEvent>>()
	lateinit var session: GameSession
	lateinit var moduleManager: ModuleManager

    open fun onEnable() {}

    open fun onDisable() {}

    open fun toggle() {
        this.state = !this.state
    }

	@Suppress("unchecked_cast")
	protected inline fun <reified T : GameEvent> handle(noinline handler: Handler<T>) {
		handlers.add(EventHook(T::class.java, handler) { this.state } as EventHook<in GameEvent>)
	}

	@Suppress("unchecked_cast")
	protected inline fun <reified T : GameEvent> handle(crossinline condition: () -> Boolean, noinline handler: Handler<T>) {
		handlers.add(EventHook(T::class.java, handler) { this.state && condition() } as EventHook<in GameEvent>)
	}

	@Suppress("unchecked_cast")
	protected inline fun <reified T : GameEvent> handleEvent(crossinline condition: (T) -> Boolean, noinline handler: Handler<T>) {
		handlers.add(EventHook(T::class.java, handler) { this.state && condition(it) } as EventHook<in GameEvent>)
	}

	@Suppress("unchecked_cast")
	protected inline fun <reified T : GameEvent> handleOneTime(crossinline condition: (T) -> Boolean, noinline handler: Handler<T>) {
		var trigger = false
		handlers.add(EventHook(T::class.java, handler) {
			val satisfied = condition(it)
			if (this.state) {
				if (satisfied && !trigger) {
					trigger = true
					true
				} else {
					if (!satisfied) {
						trigger = false
					}
					false
				}
			} else {
				trigger = false
				false
			}  } as EventHook<in GameEvent>)
	}

	fun register(eventManager: EventManager) {
		handlers.forEach(eventManager::register)
	}

	override val values = mutableListOf<Value<*>>()

	val visibleValues: List<Value<*>>
		get() = values.filter { it.visible }

	fun choiceValue(name: String, values: Array<Choice>, defaultValue: Choice): ChoiceValue {
		val value = ChoiceValue(name, values, defaultValue)
		this.values.add(value)
		values.forEach {
			handlers.addAll(it.getHandlers(this))
			this.values.addAll(it.values)
		}

		return value
	}

	fun choiceValue(name: String, values: Array<Choice>, defaultValue: String)
		= choiceValue(name, values, values.find { it.choiceName == defaultValue }
				?: error("no such choice \"$defaultValue\" found in value \"$name\""))
}
