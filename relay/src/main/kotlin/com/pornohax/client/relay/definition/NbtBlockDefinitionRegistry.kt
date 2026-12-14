package com.pornohax.client.relay.definition

import com.pornohax.client.relay.util.BlockPaletteUtils
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap
import org.cloudburstmc.nbt.NbtMap
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition
import org.cloudburstmc.protocol.common.DefinitionRegistry


class NbtBlockDefinitionRegistry(
    definitions: List<NbtMap>,
    hashed: Boolean,
    /** Registro de respaldo (p. ej. la paleta general) para ids/hashes que esta paleta no conoce. */
    private val fallback: NbtBlockDefinitionRegistry? = null
) : DefinitionRegistry<BlockDefinition> {

    /** Cantidad de entradas de la paleta (diagnostico). */
    val size: Int
        get() = definitions.size

    private val definitions = Int2ObjectOpenHashMap<NbtBlockDefinition>()

    /** Nombre ("minecraft:air") -> primer runtime id con ese nombre. */
    private val idsByName = HashMap<String, Int>()

    /** Cuantas entradas (estados) tiene cada nombre; solo los de 1 sola entrada sirven como ancla exacta. */
    private val countsByName = HashMap<String, Int>()

    init {
        var counter = 0
        for (definition in definitions) {
            val runtimeId = if (hashed) BlockPaletteUtils.createHash(definition) else counter++
            this.definitions.put(runtimeId, NbtBlockDefinition(runtimeId, definition))
            val name = definition.getString("name", "")
            if (name.isNotEmpty()) {
                idsByName.putIfAbsent(name, runtimeId)
                countsByName.merge(name, 1) { a, b -> a + b }
            }
        }
    }

    /** Runtime id del bloque por nombre (acepta con o sin "minecraft:"), o null si no existe. */
    fun runtimeIdOf(name: String): Int? =
        idsByName[if (name.contains(':')) name else "minecraft:$name"]

    /** Runtime id del bloque solo si su nombre aparece una unica vez en la paleta (bloque sin estados). */
    fun uniqueRuntimeIdOf(name: String): Int? {
        val full = if (name.contains(':')) name else "minecraft:$name"
        return if (countsByName[full] == 1) idsByName[full] else null
    }

    /** Nombre ("minecraft:stone") del bloque con ese runtime id, o null si la paleta no lo conoce. */
    fun nameOf(runtimeId: Int): String? {
        val known = definitions.get(runtimeId)?.tag?.getString("name", "")
        if (!known.isNullOrEmpty()) return known
        return fallback?.nameOf(runtimeId)
    }

    /**
     * Nunca devuelve null: un id que la paleta no conoce (version distinta, bloque custom del
     * servidor...) se devuelve como definicion vacia. Antes devolvia null y el paquete entero
     * (UpdateBlock, contenido creativo, chunks) fallaba o perdia el bloque al reenviarlo.
     */
    override fun getDefinition(runtimeId: Int): BlockDefinition {
        definitions.get(runtimeId)?.let { return it }
        fallback?.definitions?.get(runtimeId)?.let { return it }
        return NbtBlockDefinition(runtimeId, NbtMap.EMPTY)
    }

    /** Definicion solo si la paleta la conoce de verdad (sin sintetizar), para comprobaciones. */
    fun knownDefinition(runtimeId: Int): BlockDefinition? =
        definitions.get(runtimeId) ?: fallback?.knownDefinition(runtimeId)

    override fun isRegistered(definition: BlockDefinition?): Boolean = definition != null

    @JvmRecord
    data class NbtBlockDefinition(val runtimeId: Int, val tag: NbtMap) : BlockDefinition {
        override fun getRuntimeId(): Int {
            return runtimeId
        }
    }

}
