package com.pornohax.client.relay.listener

import com.pornohax.client.relay.PornoHaxRelay
import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.definition.Definitions
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec
import org.cloudburstmc.protocol.bedrock.codec.v729.serializer.InventoryContentSerializer_v729
import org.cloudburstmc.protocol.bedrock.codec.v729.serializer.InventorySlotSerializer_v729
import org.cloudburstmc.protocol.bedrock.data.EncodingSettings
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm
import org.cloudburstmc.protocol.bedrock.packet.*

@Suppress("MemberVisibilityCanBePrivate")
class AutoCodecPacketListener(
    val pornohaxRelaySession: PornoHaxRelaySession,
    val patchCodec: Boolean = true
) : PornoHaxRelayPacketListener {

    companion object {

        private val protocols = AutoCodecPacketListener::class.java
            .getResourceAsStream("/protocol_mapping.txt")
            ?.bufferedReader()
            ?.use {
                it.readLines()
                    .map { version -> version.toInt() }
            } ?: emptyList()

        private fun fetchCodecIfClosest(
            protocolVersion: Int
        ): BedrockCodec {
            val closestProtocolVersion = protocols.findLast { currentProtocolVersion ->
                protocolVersion >= currentProtocolVersion
            } ?: PornoHaxRelay.DefaultCodec.protocolVersion

            val bedrockCodecClass = Class.forName("org.cloudburstmc.protocol.bedrock.codec.v$closestProtocolVersion.Bedrock_v$closestProtocolVersion")
            val bedrockCodecField = bedrockCodecClass.getDeclaredField("CODEC")
            bedrockCodecField.isAccessible = true

            return bedrockCodecField.get(null) as BedrockCodec
        }

    }

    private fun patchCodecIfNeeded(codec: BedrockCodec): BedrockCodec {
        return if (patchCodec && codec.protocolVersion > 729) {
            codec.toBuilder()
                .updateSerializer(InventoryContentPacket::class.java, InventoryContentSerializer_v729.INSTANCE)
                .updateSerializer(InventorySlotPacket::class.java, InventorySlotSerializer_v729.INSTANCE)
                .build()
        } else {
            codec
        }
    }

    override fun beforeServerBound(packet: BedrockPacket): Boolean {
        // capture the item registry the real server announces (custom items â€”
        // the vanilla baseline comes from the embedded palette). Without this,
        // inventory items deserialize without identifiers and item-based
        // modules (Offhand/AutoTool/FastUse) cannot see anything.
        when (packet) {
            is StartGamePacket ->
                Definitions.registerItemDefinitions(packet.itemDefinitions)
            is ItemComponentPacket ->
                Definitions.registerItemDefinitions(packet.items)
            else -> {}
        }
        return false
    }

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is RequestNetworkSettingsPacket) {
            val protocolVersion = packet.protocolVersion
            // Paleta de bloques de la version del cliente (los ids secuenciales dependen de ella).
            // Si algo falla aqui NO se puede abortar: el juego esperaria los NetworkSettings para siempre
            // y mostraria "Error de conexion multijugador".
            runCatching { Definitions.selectForProtocol(protocolVersion) }
                .onFailure { println("Block palette selection failed for $protocolVersion: ${it.stackTraceToString()}") }

            val bedrockCodec = runCatching { patchCodecIfNeeded(fetchCodecIfClosest(protocolVersion)) }
                .getOrElse {
                    println("Codec lookup failed for $protocolVersion, using default: ${it.stackTraceToString()}")
                    patchCodecIfNeeded(PornoHaxRelay.DefaultCodec)
                }
            println("Client protocol $protocolVersion -> bedrock codec: ${bedrockCodec.protocolVersion} (${bedrockCodec.minecraftVersion})")

            pornohaxRelaySession.server.codec = bedrockCodec
            pornohaxRelaySession.server.peer.codecHelper.apply {
                itemDefinitions = Definitions.itemDefinitions
                blockDefinitions = Definitions.blockDefinitions
                cameraPresetDefinitions = Definitions.cameraPresetDefinitions
                encodingSettings = EncodingSettings.builder()
                    .maxListSize(Int.MAX_VALUE)
                    .maxByteArraySize(Int.MAX_VALUE)
                    .maxNetworkNBTSize(Int.MAX_VALUE)
                    .maxItemNBTSize(Int.MAX_VALUE)
                    .maxStringLength(Int.MAX_VALUE)
                    .build()
            }

            val networkSettingsPacket = NetworkSettingsPacket()
            networkSettingsPacket.compressionThreshold = 0
            networkSettingsPacket.compressionAlgorithm = PacketCompressionAlgorithm.ZLIB

            pornohaxRelaySession.clientBoundImmediately(networkSettingsPacket)
            pornohaxRelaySession.server.setCompression(PacketCompressionAlgorithm.ZLIB)
            println("Client enabled compression: ZLIB")
            return true
        }
        return false
    }

}
