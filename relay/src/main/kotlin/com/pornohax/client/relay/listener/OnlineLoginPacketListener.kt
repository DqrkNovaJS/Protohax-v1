package com.pornohax.client.relay.listener

import com.pornohax.client.relay.PornoHaxRelaySession
import com.pornohax.client.relay.util.AuthUtils
import com.pornohax.client.relay.util.warmUp
import com.pornohax.client.relay.util.isExpired
import net.raphimc.minecraftauth.bedrock.BedrockAuthManager
import org.cloudburstmc.protocol.bedrock.data.PacketCompressionAlgorithm
import org.cloudburstmc.protocol.bedrock.data.auth.AuthType
import org.cloudburstmc.protocol.bedrock.data.auth.TokenPayload
import org.cloudburstmc.protocol.bedrock.packet.*
import org.cloudburstmc.protocol.bedrock.util.EncryptionUtils
import org.cloudburstmc.protocol.bedrock.util.JsonUtils
import org.jose4j.json.JsonUtil
import org.jose4j.json.internal.json_simple.JSONObject
import org.jose4j.jws.JsonWebSignature
import org.jose4j.jwx.HeaderParameterNames
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi


@Suppress("MemberVisibilityCanBePrivate")
class OnlineLoginPacketListener(
    val pornohaxRelaySession: PornoHaxRelaySession,
    val authManager: BedrockAuthManager
) : PornoHaxRelayPacketListener {

    private var skinData: JSONObject? = null

    override fun beforeClientBound(packet: BedrockPacket): Boolean {
        if (packet is LoginPacket) {
            if (authManager.isExpired) {
                pornohaxRelaySession.server.disconnect("Your session was expired, you need to delete account then login again in the PornoHax Relay")
                return true
            }

            try {
                println("Handle online login data")
                val jws = JsonWebSignature()
                jws.compactSerialization = packet.clientJwt

                skinData = JSONObject(JsonUtil.parseJson(jws.unverifiedPayload))

                // warm the auth chain off the netty thread while the server dial runs â€”
                // the lazy holders would otherwise block the event loop for seconds and
                // time the MC client out
                kotlin.concurrent.thread(name = "AuthWarmUp") {
                    runCatching { authManager.warmUp() }
                }

                connectServer()
            } catch (e: Throwable) {
                println("Online login failed: ${e.stackTraceToString()}")
                runCatching {
                    pornohaxRelaySession.server.disconnect("PornoHax: no se pudo leer el login del juego (${e.message})")
                }
            }
            return true
        }
        return false
    }

    @OptIn(ExperimentalEncodingApi::class)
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
                // build the login OFF the netty event loop: the auth holders may hit
                // the network (MSA/XBL/Mojang chain) and blocking here times the MC
                // client out; netty channels accept writes from any thread
                kotlin.concurrent.thread(name = "OnlineLoginBuild") {
                    try {
                        val authStart = System.currentTimeMillis()
                        val token = AuthUtils.fetchOnlineToken(authManager)
                        println("[TIMING] online token ready: ${System.currentTimeMillis() - authStart} ms")
                        runCatching {
                            val jws = org.jose4j.jws.JsonWebSignature()
                            jws.compactSerialization = token
                        }
                        val skinData =
                            AuthUtils.fetchOnlineSkinData(
                                authManager,
                                skinData!!,
                                pornohaxRelaySession.remoteAddress
                                    ?: error("No remote server configured for this connection")
                            )

                        runCatching {
                            val sjws = org.jose4j.jws.JsonWebSignature()
                            sjws.compactSerialization = skinData
                        }

                        val loginPacket = LoginPacket()
                        loginPacket.protocolVersion = pornohaxRelaySession.server.codec.protocolVersion
                        loginPacket.authPayload = TokenPayload(token, AuthType.FULL)
                        loginPacket.clientJwt = skinData
                        pornohaxRelaySession.serverBoundImmediately(loginPacket)

                        println("[TIMING] login sent after ${System.currentTimeMillis() - authStart} ms")
                        println("Login success")
                    } catch (e: Throwable) {
                        pornohaxRelaySession.clientBound(DisconnectPacket().apply {
                            setKickMessage(e.toString())
                        })
                        println("Login failed: $e")
                    }
                }
            } catch (e: Throwable) {
                pornohaxRelaySession.clientBound(DisconnectPacket().apply {
                    setKickMessage(e.toString())
                })
                println("Login dispatch failed: $e")
            }

            return true
        }
        if (packet is ServerToClientHandshakePacket) {
            val jws = JsonWebSignature().apply {
                compactSerialization = packet.jwt
            }

            val saltJwt = JSONObject(JsonUtil.parseJson(jws.unverifiedPayload))
            val x5u = jws.getHeader(HeaderParameterNames.X509_URL)
            val serverKey = EncryptionUtils.parseKey(x5u)
            val key = EncryptionUtils.getSecretKey(
                authManager.sessionKeyPair.private, serverKey,
                Base64.decode(JsonUtils.childAsType(saltJwt, "salt", String::class.java))
            )
            pornohaxRelaySession.client!!.enableEncryption(key)
            println("Encryption enabled")

            pornohaxRelaySession.serverBoundImmediately(ClientToServerHandshakePacket())
            return true
        }
        return false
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
