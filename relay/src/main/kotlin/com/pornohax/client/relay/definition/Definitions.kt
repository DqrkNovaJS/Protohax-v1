package com.pornohax.client.relay.definition

import com.google.gson.JsonParser
import org.cloudburstmc.nbt.NbtMap
import org.cloudburstmc.nbt.NbtType
import org.cloudburstmc.nbt.NbtUtils
import org.cloudburstmc.protocol.bedrock.data.definitions.BlockDefinition
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition
import org.cloudburstmc.protocol.common.DefinitionRegistry
import org.cloudburstmc.protocol.common.NamedDefinition
import org.cloudburstmc.protocol.common.SimpleDefinitionRegistry
import java.io.InputStream


@Suppress("MemberVisibilityCanBePrivate")
object Definitions {

    /**
     * Item registry: vanilla baseline loaded from the embedded palette
     * (PMMP BedrockData â€” modern StartGamePackets no longer carry the full
     * vanilla palette), plus server additions (custom items) captured from
     * StartGamePacket/ItemComponentPacket. Unknown runtime ids fall back to a
     * synthesized "unknown:<id>" definition so inventory items ALWAYS
     * deserialize readably.
     */
    var itemDefinitions: DefinitionRegistry<ItemDefinition> =
        MappedItemDefinitionRegistry.withVanillaPalette()

    var blockDefinitions: DefinitionRegistry<BlockDefinition> =
        SimpleDefinitionRegistry.builder<BlockDefinition>()
            .build()

    var cameraPresetDefinitions: DefinitionRegistry<NamedDefinition> =
        SimpleDefinitionRegistry.builder<NamedDefinition>()
            .build()

    var blockDefinitionsHashed: DefinitionRegistry<BlockDefinition> =
        SimpleDefinitionRegistry.builder<BlockDefinition>()
            .build()

    /** Paleta general (la de relay/resources): sirve de respaldo, NO sirve para ids secuenciales. */
    private var legacySequential: NbtBlockDefinitionRegistry? = null
    private var legacyHashed: NbtBlockDefinitionRegistry? = null

    /** Paletas por version de protocolo (block_palette_v<protocolo>.nbt) en orden y ids secuenciales. */
    private val versionedBlocks = java.util.TreeMap<Int, List<NbtMap>>()
    private val versionedSequential = java.util.TreeMap<Int, NbtBlockDefinitionRegistry>()

    /** Protocolo de la paleta elegida (0 = la general), para mostrarlo en BlockID. */
    @Volatile
    var selectedPaletteVersion = 0
        private set

    @Synchronized
    fun loadBlockPalette() {
        Definitions::class.java.classLoader.getResourceAsStream("nbt/block_palette.nbt")?.let {
            val tag = loadGzipNBT(it)
            if (tag is NbtMap) {
                val blocks = tag.getList("blocks", NbtType.COMPOUND)
                legacySequential = NbtBlockDefinitionRegistry(blocks, false)
                legacyHashed = NbtBlockDefinitionRegistry(blocks, true)
                blockDefinitions = legacySequential!!
                blockDefinitionsHashed = legacyHashed!!
                hashedBuiltFor = -1
            }
        }
    }

    /**
     * Registra una paleta de bloques de UNA version concreta del juego. Con ids de bloque
     * secuenciales el id del servidor es la POSICION en la paleta de su version: usar la paleta de
     * otra version desplaza todos los ids (un tronco salia como "mangrove_hanging_sign", etc.).
     */
    @Synchronized
    fun registerVersionedPalette(protocol: Int, stream: InputStream) {
        val tag = loadGzipNBT(stream)
        if (tag !is NbtMap) return
        val blocks = tag.getList("blocks", NbtType.COMPOUND)
        if (blocks.isEmpty()) return
        versionedBlocks[protocol] = blocks
        versionedSequential[protocol] = NbtBlockDefinitionRegistry(blocks, false)
        println("[Definitions] palette v$protocol registered: ${blocks.size} blocks")
    }

    /**
     * Reconocimiento de bloques de WClient: paletas `runtime_blocks_states_<protocolo>.nbt`, que son
     * una secuencia de compuestos NBT de red (uno por estado) cuyo runtime id es su POSICION.
     * No pisa una paleta de PornoHax ya registrada para esa version.
     */
    @Synchronized
    fun registerNetworkPalette(protocol: Int, stream: InputStream) {
        if (versionedSequential.containsKey(protocol)) return
        val blocks = ArrayList<NbtMap>()
        NbtUtils.createNetworkReader(stream).use { reader ->
            while (true) {
                val tag = try {
                    reader.readTag()
                } catch (_: java.io.EOFException) {
                    break
                }
                if (tag is NbtMap) blocks.add(tag) else break
            }
        }
        if (blocks.isEmpty()) return
        versionedBlocks[protocol] = blocks
        versionedSequential[protocol] = NbtBlockDefinitionRegistry(blocks, false)
        println("[Definitions] WClient palette v$protocol registered: ${blocks.size} blocks")
    }

    /**
     * Paletas que se leen SOLO cuando se necesitan. Antes se procesaban todas (~40 MB de NBT) en
     * cada arranque, y eso hacia que Capture/Proxy tardaran muchisimo en abrir el juego.
     * [pornohax] = paleta de PornoHax (tiene prioridad), [network] = paleta de WClient (respaldo).
     */
    private class LazyPalette(val pornohax: (() -> InputStream)?, val network: (() -> InputStream)?)

    private val lazyPalettes = java.util.TreeMap<Int, LazyPalette>()

    @Synchronized
    fun registerLazyPalette(protocol: Int, pornohax: (() -> InputStream)?, network: (() -> InputStream)?) {
        val old = lazyPalettes[protocol]
        lazyPalettes[protocol] = LazyPalette(pornohax ?: old?.pornohax, network ?: old?.network)
    }

    /** Lee la paleta de [protocol] si estaba registrada como perezosa y aun no se cargo. */
    @Synchronized
    private fun ensureLoaded(protocol: Int) {
        if (versionedSequential.containsKey(protocol)) return
        val source = lazyPalettes[protocol] ?: return
        source.pornohax?.let { open ->
            runCatching { open().use { registerVersionedPalette(protocol, it) } }
                .onFailure { println("[Definitions] palette v$protocol (pornohax) failed: ${it.message}") }
        }
        if (!versionedSequential.containsKey(protocol)) {
            source.network?.let { open ->
                runCatching { open().use { registerNetworkPalette(protocol, it) } }
                    .onFailure { println("[Definitions] palette v$protocol (network) failed: ${it.message}") }
            }
        }
    }

    /** Todas las versiones con paleta (cargadas o por cargar), ordenadas. */
    private fun allPaletteKeys(): java.util.TreeSet<Int> =
        java.util.TreeSet<Int>().apply {
            addAll(versionedSequential.keys)
            addAll(lazyPalettes.keys)
        }

    /** Carga por adelantado la paleta que usara [protocol] (llamar desde un hilo de fondo). */
    fun preload(protocol: Int) {
        synchronized(this) {
            val version = bestPaletteVersionFor(protocol) ?: return
            ensureLoaded(version)
            // Deja tambien listo el hash de ~16k estados: antes se calculaba recien al entrar al
            // servidor (selectForProtocol), en el hilo de red, y tardaba segundos en conectar.
            val blocks = versionedBlocks[version] ?: return
            if (hashedBuiltFor != version) {
                blockDefinitionsHashed = NbtBlockDefinitionRegistry(blocks, true, legacyHashed)
                hashedBuiltFor = version
            }
        }
    }

    /** Versiones de protocolo con paleta propia, de menor a mayor. */
    @Synchronized
    fun paletteVersions(): List<Int> = allPaletteKeys().toList()

    /** Paleta secuencial de una version concreta (o null). */
    @Synchronized
    fun sequentialPalette(protocol: Int): NbtBlockDefinitionRegistry? {
        ensureLoaded(protocol)
        return versionedSequential[protocol]
    }

    /** Version de paleta que mejor encaja con un protocolo: la mayor que no lo supere (o la menor si no hay). */
    @Synchronized
    fun bestPaletteVersionFor(protocol: Int): Int? {
        val keys = allPaletteKeys()
        return keys.floor(protocol) ?: keys.firstOrNull()
    }

    /**
     * Elige las paletas de bloques segun el protocolo del cliente. Se llama al empezar la conexion
     * (RequestNetworkSettings). Los ids hasheados usan la paleta de esa version + la general de
     * respaldo; los secuenciales usan solo la de esa version.
     */
    @Synchronized
    fun selectForProtocol(protocol: Int) {
        val version = bestPaletteVersionFor(protocol)
        if (version == null) {
            selectedPaletteVersion = 0
            return
        }
        ensureLoaded(version)
        val blocks = versionedBlocks[version] ?: return
        blockDefinitions = versionedSequential[version]!!
        // Calcular el hash de ~16k estados (serializar NBT de cada uno) tardaba segundos en el hilo
        // de red y se repetia en CADA conexion/transfer aunque la version fuera la misma.
        if (hashedBuiltFor != version) {
            blockDefinitionsHashed = NbtBlockDefinitionRegistry(blocks, true, legacyHashed)
            hashedBuiltFor = version
        }
        selectedPaletteVersion = version
        println("[Definitions] block palette for protocol $protocol -> v$version (${blocks.size} blocks)")
    }

    /** Version cuya paleta hasheada esta ya construida en [blockDefinitionsHashed] (-1 = ninguna). */
    private var hashedBuiltFor = -1

    /**
     * Libera de memoria una paleta cargada de forma perezosa (se vuelve a leer si hace falta).
     * No toca la paleta elegida ni las que se registraron sin origen perezoso.
     */
    @Synchronized
    fun releasePalette(protocol: Int) {
        if (protocol == selectedPaletteVersion || !lazyPalettes.containsKey(protocol)) return
        versionedSequential.remove(protocol)
        versionedBlocks.remove(protocol)
    }

    /** Fija una paleta por version (la usa el autodetector al comprobar el contenido creativo). */
    @Synchronized
    fun forcePaletteVersion(version: Int) {
        ensureLoaded(version)
        val blocks = versionedBlocks[version] ?: return
        blockDefinitions = versionedSequential[version]!!
        blockDefinitionsHashed = NbtBlockDefinitionRegistry(blocks, true, legacyHashed)
        hashedBuiltFor = version
        selectedPaletteVersion = version
    }

    fun registerItemDefinitions(defs: List<ItemDefinition>) {
        (itemDefinitions as? MappedItemDefinitionRegistry)?.registerAll(defs)
        println("[Definitions] server item definitions registered: ${defs.size} entries")
    }

    fun lookupItemRuntimeId(identifier: String): Int? =
        (itemDefinitions as? MappedItemDefinitionRegistry)?.lookupRuntimeId(identifier)

    private fun loadGzipNBT(stream: InputStream): Any {
        NbtUtils.createGZIPReader(stream).use { nbtInputStream ->
            return nbtInputStream.readTag()
        }
    }

}

/**
 * Mutable item registry: the codec helpers hold this instance, so in-place
 * updates (server item components, vanilla palette) propagate to both relay
 * sessions without touching the codec helpers again.
 */
class MappedItemDefinitionRegistry private constructor(
    private val defs: HashMap<Int, ItemDefinition>
) : DefinitionRegistry<ItemDefinition> {

    @Synchronized
    fun registerAll(items: Collection<ItemDefinition>) {
        // guard: never overwrite a good palette entry with a null/blank
        // identifier entry (server-sent definitions can deserialize weirdly)
        items.forEach {
            if (it.identifier != null && it.identifier.isNotBlank()) {
                defs[it.runtimeId] = it
            }
        }
    }

    @Synchronized
    fun lookupRuntimeId(identifier: String): Int? =
        defs.values.firstOrNull { it.identifier == identifier }?.runtimeId

    private val loggedUnknown = HashSet<Int>()

    @Synchronized
    override fun getDefinition(runtimeId: Int): ItemDefinition {
        val known = defs[runtimeId]
        if (known != null) return known
        // log each unknown wire runtime id once â€” reveals the server's real item ids
        if (loggedUnknown.add(runtimeId)) {
            println("[Definitions] unknown wire runtime id: $runtimeId")
        }
        return SimpleItemDefinition("unknown:$runtimeId", runtimeId, false)
    }

    @Synchronized
    override fun isRegistered(definition: ItemDefinition): Boolean =
        defs[definition.runtimeId] === definition

    companion object {
        /** Vanilla baseline from the embedded palette, empty if it fails to parse. */
        fun withVanillaPalette(): MappedItemDefinitionRegistry {
            val registry = MappedItemDefinitionRegistry(HashMap())
            runCatching {
                val json = JsonParser.parseString(ItemPaletteData.decompressed()).asJsonObject
                var loaded = 0
                for ((name, node) in json.entrySet()) {
                    val obj = node.asJsonObject
                    registry.registerAll(
                        listOf(SimpleItemDefinition(name, obj.get("runtime_id").asInt, obj.get("component_based").asBoolean))
                    )
                    loaded++
                }
                println("[Definitions] vanilla item palette loaded: $loaded items")
            }.onFailure {
                println("[Definitions] failed to load item palette: ${it.stackTraceToString()}")
            }
            return registry
        }
    }
}

