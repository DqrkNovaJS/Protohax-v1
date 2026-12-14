package com.pornohax.client.hax.game

import com.pornohax.client.hax.game.entity.EntityLocalPlayer
import com.pornohax.client.hax.game.event.*
import com.pornohax.client.hax.game.management.BlobCacheManager
import com.pornohax.client.hax.game.registry.BlockMapping
import com.pornohax.client.hax.game.registry.ItemMapping
import com.pornohax.client.hax.game.world.Level
import com.pornohax.client.hax.session.MinecraftRelayPacketListener
import com.pornohax.client.hax.session.MinecraftRelaySession
import com.pornohax.client.hax.utils.logInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import org.cloudburstmc.math.vector.Vector3f
import org.cloudburstmc.math.vector.Vector3i
import org.cloudburstmc.protocol.bedrock.data.PlayerActionType
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType
import org.cloudburstmc.protocol.bedrock.packet.*
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class GameSession : MinecraftRelayPacketListener {

	val eventManager = EventManager()

    val player = EntityLocalPlayer(this, eventManager)
    val level = Level(this, eventManager)

    val cacheManager = BlobCacheManager(eventManager)

    lateinit var netSession: MinecraftRelaySession

	var itemMapping = ItemMapping.Provider.emptyMapping()
		private set
    var blockMapping = BlockMapping.Provider.emptyMapping()

	/** (ids secuenciales, ids hasheados) armados con la paleta del relay cuando faltan los assets de mcpedata. */
	@Volatile
	private var relayBlockMappings: Pair<BlockMapping, BlockMapping>? = null

    val netSessionInitialized: Boolean
        get() = this::netSession.isInitialized

	private var lastStopBreak = false
	private var backgroundTask: Thread? = null

	val scope = CoroutineScope(Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors()).asCoroutineDispatcher() + SupervisorJob())

    override fun onPacketInbound(packet: BedrockPacket): Boolean {
        val event = EventPacketInbound(this, packet)
        eventManager.emit(event)
        if (event.isCanceled()) {
            return false
        }

		if (packet is StartGamePacket) {
			backgroundTask?.let {
				if (it.isAlive) {
					logInfo("awaiting mappings to load")
					it.join()
					logInfo("mappings loaded")
				}
				backgroundTask = null
			}
			if (packet.itemDefinitions.isNotEmpty()) {
				itemMapping.registerCustomItems(packet.itemDefinitions)
			}
			// Sin assets/mcpedata el mapa de bloques sale vacío: se usa la paleta preparada al hacer login.
			if (!BlockMapping.Provider.hasData) {
				relayBlockMappings?.let { blockMapping = if (packet.isBlockNetworkIdsHashed) it.second else it.first }
			}
			if (packet.blockProperties.isNotEmpty()) {
				blockMapping.registerCustomBlocks(packet.blockProperties, packet.isBlockNetworkIdsHashed)
			} else if (BlockMapping.Provider.hasData) {
				blockMapping.setRuntimeIdHashed(packet.isBlockNetworkIdsHashed)
			}

			netSession.multithreadingSupported = true
		}

        return true
    }

    override fun onPacketOutbound(packet: BedrockPacket): Boolean {
        val event = EventPacketOutbound(this, packet)
        eventManager.emit(event)
        if (event.isCanceled()) {
            return false
        }

        if (packet is LoginPacket) {
			val protocolVersion = packet.protocolVersion

			val blockTask = thread {
				val blockDefinitions = BlockMapping.Provider.craftMapping(protocolVersion)
				// Sin datos no se pisan las definiciones que ya puso el relay.
				if (BlockMapping.Provider.hasData) {
					netSession.peer.codecHelper.blockDefinitions = blockDefinitions
					netSession.client?.peer?.codecHelper?.blockDefinitions = blockDefinitions
				}

				if (!BlockMapping.Provider.hasData) {
					relayBlockMappings = runCatching { BlockMapping.Provider.fromPalette() }
						.onFailure { logInfo("block palette fallback failed: $it") }
						.getOrNull()
				}

				blockMapping = blockDefinitions
			}

			backgroundTask = thread {
				val itemDefinitions = ItemMapping.Provider.craftMapping(protocolVersion)
				if (ItemMapping.Provider.hasData) {
					netSession.peer.codecHelper.itemDefinitions = itemDefinitions
					netSession.client?.peer?.codecHelper?.itemDefinitions = itemDefinitions
				}

				itemMapping = itemDefinitions

				if (blockTask.isAlive) {
					blockTask.join()
				}
			}

        } else if (!player.movementServerAuthoritative && packet is PlayerAuthInputPacket) {
			convertAuthInput(packet)?.also { netSession.outboundPacket(it) }
			return false
		}

        return true
    }

	override fun onPacketPostOutbound(packet: BedrockPacket) {
		eventManager.emit(EventPacketPostOutbound(this, packet))
	}

    override fun onDisconnect(client: Boolean, reason: String) {
        eventManager.emit(EventDisconnect(this, client, reason))
    }

    fun onTick(post: Boolean) {
		if (!post) {
			eventManager.emit(EventTick(this))
		} else {
			eventManager.emit(EventPostTick(this))
		}
    }

    fun sendPacket(packet: BedrockPacket) {
        val event = EventPacketOutbound(this, packet)
        eventManager.emit(event)
        if (event.isCanceled()) {
            return
        }

        netSession.outboundPacket(packet)
    }

    fun sendPacketToClient(packet: BedrockPacket) {
        val event = EventPacketInbound(this, packet)
        eventManager.emit(event)
        if (event.isCanceled()) {
            return
        }
        netSession.inboundPacket(packet)
    }

	fun chat(msg: String) {
		logInfo("chat >> $msg")
		if (!netSessionInitialized) return
		sendPacketToClient(TextPacket().apply {
			type = TextPacket.Type.RAW
			isNeedsTranslation = false
			setMessage("[$COLORED_NAME] $msg")
			xuid = ""
			sourceName = ""
		})
	}

	private val inputDataConversionMap by lazy { mapOf(
		PlayerAuthInputData.START_SPRINTING to PlayerActionType.START_SPRINT, PlayerAuthInputData.STOP_SPRINTING to PlayerActionType.STOP_SPRINT,
		PlayerAuthInputData.START_SNEAKING to PlayerActionType.START_SNEAK, PlayerAuthInputData.STOP_SNEAKING to PlayerActionType.STOP_SNEAK,
		PlayerAuthInputData.START_SWIMMING to PlayerActionType.START_SWIMMING, PlayerAuthInputData.STOP_SWIMMING to PlayerActionType.STOP_SWIMMING,
		PlayerAuthInputData.START_GLIDING to PlayerActionType.START_GLIDE, PlayerAuthInputData.STOP_GLIDING to PlayerActionType.STOP_GLIDE,
		PlayerAuthInputData.START_JUMPING to PlayerActionType.JUMP) }

	private fun convertAuthInput(packet: PlayerAuthInputPacket): MovePlayerPacket? {
		packet.playerActions.forEach { action ->
			netSession.outboundPacket(PlayerActionPacket().apply {
				runtimeEntityId = player.runtimeEntityId
				this.action = action.action
				blockPosition = action.blockPosition ?: Vector3i.ZERO
				resultPosition = Vector3i.ZERO
				face = action.face
			})
			if (action.action == PlayerActionType.STOP_BREAK) {
				lastStopBreak = true
			} else if (lastStopBreak && action.action == PlayerActionType.CONTINUE_BREAK) {
				netSession.outboundPacket(InventoryTransactionPacket().apply {
					transactionType = InventoryTransactionType.ITEM_USE
					actionType = 2
					blockPosition = action.blockPosition
					blockFace = action.face
					itemInHand = ItemData.AIR
					playerPosition = player.vec3Position
					clickPosition = Vector3f.ZERO
					blockDefinition = blockMapping.getDefinition(0)
				})
				lastStopBreak = false
			}
		}

		inputDataConversionMap.forEach { (k, v) ->
			if (packet.inputData.contains(k)) {
				netSession.outboundPacket(PlayerActionPacket().apply {
					runtimeEntityId = player.runtimeEntityId
					action = v
					blockPosition = Vector3i.ZERO
					resultPosition = Vector3i.ZERO
				})
			}
		}

		var mode = MovePlayerPacket.Mode.NORMAL
		if (packet.position.x == player.prevPosX && packet.position.y == player.prevPosY && packet.position.z == player.prevPosZ) {
			if (packet.rotation.x == player.prevRotationPitch && packet.rotation.y == player.prevRotationYaw) {
				return null
			} else {
				mode = MovePlayerPacket.Mode.HEAD_ROTATION
			}
		}

		return MovePlayerPacket().apply {
			runtimeEntityId = player.runtimeEntityId
			player.rideEntity?.also { ride -> ridingRuntimeEntityId = ride; println(ride) }
			this.mode = mode
			isOnGround = player.onGround
			tick = packet.tick
			rotation = packet.rotation
			position = packet.position
		}
	}

    companion object {
        const val RECOMMENDED_VERSION = "1.20.0"
		const val COLORED_NAME = "§9§lPornoHax§r"
    }
}
