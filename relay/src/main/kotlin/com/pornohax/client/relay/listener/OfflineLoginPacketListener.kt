package com.pornohax.client.relay.listener

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.util.AuthUtils
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm
import org.cloudburstmc.protocol.bedrock.data.auth.AuthType
import org.cloudburstmc.protocol.bedrock.data.auth.CertificateChainPayload
import org.cloudburstmc.protocol.bedrock.data.auth.TokenPayload
import org.cloudburstmc.protocol.bedrock.packet.*
import org.cloudburstmc.protocol.bedrock.util.EncryptionUtils
import org.cloudburstmc.protocol.bedrock.util.JsonUtils
import org.jose4j.json.JsonUtil
import org.jose4j.json.internal.json_simple.JSONObject
import org.jose4j.jws.JsonWebSignature
import java.security.KeyPair


@Suppress("MemberVisibilityCanBePrivate")
class OfflineLoginPacketListener(
    val pornohaxRelaySession: PornoHaxRelaySession,
    val keyPair: KeyPair = DefaultKeyPair
) : PornoHaxRelayPacketListener {

    companion object {

        val DefaultKeyPair: KeyPair = EncryptionUtils.createKeyPair()

    }

    private var chain: List<String>? = null

    private var extraData: JSONObject? = null

    private var skinData: JSONObject? = null

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is LoginPacket) {
            try {
                handleClientLogin(packet)
            } catch (e: Throwable) {
                // Antes la excepcion se perdia y el juego se quedaba esperando hasta mostrar
                // "Error de conexion multijugador". Ahora se le cierra con el motivo real.
                println("Offline login failed: ${e.stackTraceToString()}")
                runCatching {
                    pornohaxRelaySession.server.disconnect("PornoHax: no se pudo leer el login del juego (${e.message})")
                }
            }
            return true
        }
        return false
    }

    private fun handleClientLogin(packet: LoginPacket) {
        val jws = JsonWebSignature()
        jws.compactSerialization = packet.clientJwt
        val skin = JSONObject(JsonUtil.parseJson(jws.unverifiedPayload))
        skinData = skin

        when (val authPayload = packet.authPayload) {
            // Versiones con cadena de certificados (login clasico).
            is CertificateChainPayload -> {
                chain = authPayload.chain
                extraData = runCatching {
                    JSONObject(
                        JsonUtils.childAsType(
                            EncryptionUtils.validateChain(authPayload.chain).rawIdentityClaims(),
                            "extraData",
                            Map::class.java
                        )
                    )
                }.getOrElse {
                    println("Chain validation failed (${it.message}), building identity from skin data")
                    buildExtraData(skin, null)
                }
            }

            // Versiones nuevas (1.21.100+): el juego manda un token y NO una cadena.
            // Sin cuenta Xbox seleccionada se genera una identidad propia a partir del token / skin.
            is TokenPayload -> {
                chain = emptyList()
                val claims = runCatching {
                    val tokenJws = JsonWebSignature()
                    tokenJws.compactSerialization = authPayload.token
                    JSONObject(JsonUtil.parseJson(tokenJws.unverifiedPayload))
                }.getOrNull()
                extraData = buildExtraData(skin, claims)
            }

            else -> throw IllegalStateException("Unsupported auth payload: ${authPayload?.javaClass?.name}")
        }

        println("Handle offline login data")
        println("[AUTH-DIAG] login path: OFFLINE (no account selected) payload=${packet.authPayload?.javaClass?.simpleName}")

        connectServer()
    }

    /** Identidad (extraData) para el login offline cuando el juego no entrega una cadena de certificados. */
    private fun buildExtraData(skin: JSONObject, claims: JSONObject?): JSONObject {
        fun str(o: JSONObject?, vararg keys: String): String? {
            if (o == null) return null
            for (k in keys) {
                val v = o[k]
                if (v is String && v.isNotBlank()) return v
            }
            return null
        }

        val name = str(claims, "xname", "displayName", "name")
            ?: str(skin, "ThirdPartyName")
            ?: "Player"
        val xuid = str(claims, "xid", "XUID") ?: ""
        val identity = str(claims, "mid", "identity")
            ?: java.util.UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray()).toString()

        return JSONObject().apply {
            put("displayName", name)
            put("identity", identity)
            put("XUID", xuid)
            put("titleId", "896928775")
        }
    }

    override fun beforeServerBound(packet: BedrockPacket): Boolean {
        if (packet is NetworkSettingsPacket) {
            val threshold = packet.compressionThreshold
            if (threshold > 0) {
                pornohaxRelaySession.client!!.setCompression(packet.compressionAlgorithm)
                println("Compression threshold set to $threshold")
            } else {
                pornohaxRelaySession.client!!.setCompression(PacketCompressionAlgorithm.NONE)
                println("Compression threshold set to 0")
            }

            try {
                val chain = AuthUtils.fetchOfflineChain(keyPair, extraData!!, chain!!)
                val skinData = AuthUtils.fetchOfflineSkinData(keyPair, skinData!!)

                println("[AUTH-DIAG] sending offline chain size=${chain.size}")
                val loginPacket = LoginPacket()
                loginPacket.protocolVersion = pornohaxRelaySession.server.codec.protocolVersion
                loginPacket.authPayload = CertificateChainPayload(chain, AuthType.SELF_SIGNED)
                loginPacket.clientJwt = skinData
                pornohaxRelaySession.serverBoundImmediately(loginPacket)

                println("Login success")
            } catch (e: Throwable) {
                pornohaxRelaySession.clientBound(DisconnectPacket().apply {
                    setKickMessage(e.toString())
                })
                println("Login failed: $e")
            }

            return true
        }
        return super.beforeServerBound(packet)
    }

    private fun connectServer() {
        pornohaxRelaySession.pornohaxRelay.connectToServerAsync(pornohaxRelaySession) {
            println("Connected to server")

            val packet = RequestNetworkSettingsPacket()
            packet.protocolVersion = pornohaxRelaySession.server.codec.protocolVersion
            pornohaxRelaySession.serverBoundImmediately(packet)
        }
    }

}
