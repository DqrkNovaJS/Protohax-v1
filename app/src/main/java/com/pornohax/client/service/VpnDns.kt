package com.pornohax.client.service

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap

/**
 * DNS local de la VPN de PornoHax.
 *
 * Sirve para que NO haga falta elegir un servidor en la app: cuando el juego resuelve el nombre de
 * un servidor (por ejemplo "play.cubecraft.net"), este DNS le contesta con una IP "falsa" del rango
 * 198.18.0.0/16. Ese rango SI va dentro del tunel, asi que sabemos a que servidor se une el jugador
 * (la IP falsa se traduce de vuelta al nombre) y el relay se conecta a ese servidor.
 *
 * Los dominios de Microsoft / Xbox / Mojang / CDN (login, tienda, marketplace...) NO se tocan: se
 * contestan con su IP real y el trafico va directo por la red normal.
 *
 * Esta resolucion la hace la propia app, que queda FUERA del tunel (addAllowedApplication solo mete
 * al juego), asi que usa el DNS normal del telefono.
 */
internal object VpnDns {

    const val DNS_ADDRESS = "10.8.0.1"
    val DNS_ADDRESS_BYTES = byteArrayOf(10, 8, 0, 1)

    /** Rango de IPs falsas (198.18.0.0/16, reservado para pruebas de red: no existe en Internet). */
    const val FAKE_POOL_BASE = "198.18.0.0"
    const val FAKE_POOL_PREFIX = 16
    private const val FAKE_BASE_INT = (198 shl 24) or (18 shl 16)

    private const val TYPE_A = 1
    private const val TYPE_AAAA = 28
    private const val RCODE_SERVFAIL = 2
    private const val RCODE_NXDOMAIN = 3

    private const val LOOKUP_OK_TTL_MS = 60_000L
    private const val LOOKUP_FAIL_TTL_MS = 4_000L

    /** Dominios de la infraestructura del juego: se resuelven normal (IP real), nunca se desvian. */
    private val INFRA_SUFFIXES = listOf(
        "microsoft.com", "microsoftonline.com", "microsoftonline-p.com", "live.com", "live.net",
        "xboxlive.com", "xbox.com", "xboxservices.com", "msftauth.net", "msauth.net", "msftconnecttest.com",
        "windows.com", "windows.net", "windowsazure.com", "azure.com", "azureedge.net", "azurefd.net",
        "trafficmanager.net", "msecnd.net", "msedge.net", "office.com", "office.net", "skype.com", "bing.com",
        "minecraft.net", "minecraftservices.com", "mojang.com", "playfab.com", "playfabapi.com",
        "googleapis.com", "google.com", "gstatic.com", "googleusercontent.com", "gvt1.com", "gvt2.com",
        "android.com", "firebaseio.com", "crashlytics.com", "app-measurement.com", "doubleclick.net",
        "facebook.com", "fbcdn.net", "unity3d.com", "unity.com", "adjust.com", "appsflyer.com",
        "cloudflare.com", "cloudflare-dns.com", "amazonaws.com", "cloudfront.net", "akamai.net",
        "akamaiedge.net", "akamaized.net", "edgekey.net", "edgesuite.net", "fastly.net", "sentry.io",
        // Servicios HTTPS de Bedrock (descubrimiento, autorizacion, tienda). Estaban FUERA de la lista y
        // recibian IP falsa + RST de TCP: el juego se quedaba sin poder conectarse a nada.
        "minecraft-services.net", "minecraftservices.net", "mcservices.net", "xboxab.com", "msn.com",
        "aka.ms", "azure-api.net", "azurewebsites.net", "playfab.net", "gamepass.com", "xbox.net"
    )

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".internal", ".arpa", ".localdomain")

    private class Lookup(val v4: List<ByteArray>, val v6: List<ByteArray>, val rcode: Int, val expiresAt: Long)

    private class Query(val name: String, val type: Int, val questionEnd: Int)

    private class Rr(val type: Int, val data: ByteArray, val ttl: Int)

    private val lookups = ConcurrentHashMap<String, Lookup>()

    /**
     * Si no es null, SOLO este nombre recibe IP falsa; el resto se contesta con su IP real.
     * Se usa cuando el usuario ya eligio un servidor: asi ningun otro dominio del juego (HTTPS, etc.)
     * se desvia al tunel, que solo sabe reenviar UDP. Si es null se usa la deteccion automatica.
     */
    @Volatile
    var hijackOnly: String? = null

    /**
     * Nombres que NO son servidores de juego (alguien intento TCP contra su IP falsa). Se aprenden solos:
     * el primer intento falla (RST), pero el siguiente DNS ya devuelve su IP real y funciona normal.
     */
    private val notGameServers = ConcurrentHashMap.newKeySet<String>()

    fun markNotGameServer(name: String) {
        if (notGameServers.size > 1024) notGameServers.clear()
        notGameServers.add(name)
        nameToIp.remove(name)?.let { ipToName.remove(it) }
    }

    // --- IPs falsas ---------------------------------------------------------------------------

    private val ipToName = ConcurrentHashMap<Int, String>()
    private val nameToIp = ConcurrentHashMap<String, Int>()
    private var nextIndex = 2

    fun reset() {
        lookups.clear()
        notGameServers.clear()
        ipToName.clear()
        nameToIp.clear()
        synchronized(this) { nextIndex = 2 }
    }

    /** true si [ip] (big endian) esta dentro del rango de IPs falsas. */
    fun isFakeIp(ip: Int): Boolean = (ip ushr 16) == (FAKE_BASE_INT ushr 16)

    /** Nombre del servidor al que corresponde una IP falsa, o null si no la hemos entregado. */
    fun nameForFakeIp(ip: Int): String? =
        ipToName[ip]

    @Synchronized
    private fun fakeIpFor(name: String): Int {
        nameToIp[name]?.let { return it }
        val index = nextIndex
        nextIndex = if (nextIndex >= 65_533) 2 else nextIndex + 1
        val ip = FAKE_BASE_INT or index
        // Si damos la vuelta al rango, olvidamos el nombre mas antiguo de esa IP.
        ipToName.put(ip, name)?.let { old -> nameToIp.remove(old) }
        nameToIp[name] = ip
        return ip
    }

    // --- Reglas ---------------------------------------------------------------------------------

    private fun isInfra(name: String): Boolean =
        INFRA_SUFFIXES.any { name == it || name.endsWith(".$it") }

    /** Un nombre se desvia (IP falsa) solo si parece un servidor y no es infraestructura del juego. */
    private fun shouldHijack(name: String): Boolean {
        hijackOnly?.let { return name == it }
        if (!name.contains('.')) return false
        if (name in notGameServers) return false
        if (LOCAL_SUFFIXES.any { name.endsWith(it) }) return false
        return !isInfra(name)
    }

    // --- Resolucion real ------------------------------------------------------------------------

    private fun lookup(name: String): Lookup {
        val now = System.currentTimeMillis()
        lookups[name]?.let { if (it.expiresAt > now) return it }

        val result = try {
            val v4 = ArrayList<ByteArray>()
            val v6 = ArrayList<ByteArray>()
            for (address in InetAddress.getAllByName(name)) {
                if (address.isAnyLocalAddress || address.isLoopbackAddress) continue
                when (address) {
                    is Inet4Address -> v4.add(address.address)
                    is Inet6Address -> if (!address.isLinkLocalAddress) v6.add(address.address)
                }
            }
            if (v4.isEmpty() && v6.isEmpty()) {
                Lookup(emptyList(), emptyList(), RCODE_NXDOMAIN, now + LOOKUP_FAIL_TTL_MS)
            } else {
                Lookup(v4, v6, 0, now + LOOKUP_OK_TTL_MS)
            }
        } catch (_: UnknownHostException) {
            Lookup(emptyList(), emptyList(), RCODE_NXDOMAIN, now + LOOKUP_FAIL_TTL_MS)
        } catch (_: Exception) {
            Lookup(emptyList(), emptyList(), RCODE_SERVFAIL, now + 1_000L)
        }

        if (lookups.size > 512) lookups.clear()
        lookups[name] = result
        return result
    }

    // --- Respuesta a una consulta ---------------------------------------------------------------

    /**
     * Construye la respuesta DNS para la consulta [req]. Bloquea (resuelve de verdad), asi que hay
     * que llamarla desde un hilo de trabajo y no desde el bucle del tunel.
     * Devuelve null si la consulta no es valida (se ignora y el juego reintenta).
     */
    fun answer(req: ByteArray, length: Int): ByteArray? {
        val query = parseQuery(req, length) ?: return null

        if (query.type != TYPE_A && query.type != TYPE_AAAA) {
            return build(req, query, 0, emptyList()) // sin datos para otros tipos
        }

        val hijack = shouldHijack(query.name)
        val real = lookup(query.name)
        if (real.rcode != 0) return build(req, query, real.rcode, emptyList())

        if (hijack) {
            return if (query.type == TYPE_A) {
                val ip = fakeIpFor(query.name)
                val bytes = byteArrayOf(
                    (ip ushr 24).toByte(), (ip ushr 16).toByte(), (ip ushr 8).toByte(), ip.toByte()
                )
                build(req, query, 0, listOf(Rr(TYPE_A, bytes, 10)))
            } else {
                build(req, query, 0, emptyList()) // sin IPv6: el juego usa la IPv4 falsa
            }
        }

        val records = if (query.type == TYPE_A) real.v4 else real.v6
        return build(req, query, 0, records.map { Rr(query.type, it, 30) })
    }

    private fun parseQuery(buf: ByteArray, length: Int): Query? {
        if (length < 12) return null
        val flags = u16(buf, 2)
        if ((flags and 0x8000) != 0) return null // es una respuesta, no una consulta
        if (((flags shr 11) and 0xF) != 0) return null // solo QUERY estandar
        if (u16(buf, 4) != 1) return null // una sola pregunta

        var p = 12
        val name = StringBuilder()
        while (true) {
            if (p >= length) return null
            val labelLength = buf[p].toInt() and 0xFF
            if (labelLength == 0) {
                p++
                break
            }
            if ((labelLength and 0xC0) != 0) return null // compresion en la pregunta: no esperada
            if (p + 1 + labelLength > length) return null
            if (name.isNotEmpty()) name.append('.')
            for (i in 0 until labelLength) name.append((buf[p + 1 + i].toInt() and 0xFF).toChar())
            p += 1 + labelLength
        }
        if (p + 4 > length) return null
        return Query(name.toString().lowercase().trimEnd('.'), u16(buf, p), p + 4)
    }

    private fun build(req: ByteArray, query: Query, rcode: Int, answers: List<Rr>): ByteArray {
        val questionLength = query.questionEnd - 12
        var size = 12 + questionLength
        for (rr in answers) size += 12 + rr.data.size
        val out = ByteArray(size)

        out[0] = req[0]
        out[1] = req[1]
        // QR=1, RD copiado de la consulta, RA=1
        val rd = req[2].toInt() and 0x01
        out[2] = (0x80 or rd).toByte()
        out[3] = (0x80 or (rcode and 0xF)).toByte()
        putU16(out, 4, 1)
        putU16(out, 6, answers.size)
        System.arraycopy(req, 12, out, 12, questionLength)

        var p = 12 + questionLength
        for (rr in answers) {
            putU16(out, p, 0xC00C) // puntero al nombre de la pregunta
            putU16(out, p + 2, rr.type)
            putU16(out, p + 4, 1) // clase IN
            out[p + 6] = (rr.ttl ushr 24).toByte()
            out[p + 7] = (rr.ttl ushr 16).toByte()
            out[p + 8] = (rr.ttl ushr 8).toByte()
            out[p + 9] = rr.ttl.toByte()
            putU16(out, p + 10, rr.data.size)
            System.arraycopy(rr.data, 0, out, p + 12, rr.data.size)
            p += 12 + rr.data.size
        }
        return out
    }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun putU16(b: ByteArray, off: Int, value: Int) {
        b[off] = (value shr 8).toByte()
        b[off + 1] = value.toByte()
    }
}
