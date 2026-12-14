package com.pornohax.client.hax.game.registry

import com.google.gson.JsonParser

abstract class MappingProvider<T> {

    protected abstract val resourcePath: String

    // Si el proyecto no trae assets/mcpedata, la lista queda vacía en vez de cerrar la app.
    protected open val availableVersions: Array<Short> by lazy {
        MappingProvider::class.java.getResourceAsStream("$resourcePath/index.json")
            ?.reader(Charsets.UTF_8)
            ?.use { reader ->
                JsonParser.parseReader(reader).asJsonArray.map { it.asShort }.sorted().toTypedArray()
            }
            ?: emptyArray()
    }

    val hasData: Boolean
        get() = availableVersions.isNotEmpty()

    open fun craftMapping(protocolVersion: Int): T {
        return availableVersions.filter { it <= protocolVersion }.maxOrNull()?.let { readMapping(it) } ?: emptyMapping()
    }

    abstract fun readMapping(version: Short): T

	abstract fun emptyMapping(): T
}
