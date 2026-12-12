package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException

/**
 * Optional ways to reach the kid phone besides its node id: iroh's home relay URL and the kid's
 * direct UDP socket addresses. Carried in the [PairingPayload] (so the very first dial does not
 * depend on discovery) and in the `state` reply's optional `addr` (so the parent can refresh them).
 *
 * Both parts are optional: iroh can always dial by node id alone via discovery. Valid by
 * construction; throws [WireFormatException] otherwise. Syntax checks only — nothing is resolved.
 *
 * Wire form: `{"relay": "<url>", "direct": ["<ip:port>", ...]}`; `relay` is omitted when null and
 * `direct` when empty; an empty [KidAddr] is never sent (see [isEmpty]).
 *
 * @property relayUrl an `https://` or `http://` URL with a host, no user-info, ≤ [Limits.MAX_RELAY_URL_LEN].
 * @property directAddresses up to [Limits.MAX_DIRECT_ADDRS] of `a.b.c.d:port` or `[ipv6]:port`.
 */
public data class KidAddr(val relayUrl: String? = null, val directAddresses: List<String> = emptyList()) {
    init {
        if (relayUrl != null && !RelayUrls.isValid(relayUrl)) throw WireFormatException("relay url invalid")
        if (directAddresses.size > Limits.MAX_DIRECT_ADDRS) throw WireFormatException("more than ${Limits.MAX_DIRECT_ADDRS} direct addresses")
        directAddresses.forEach { if (!DirectAddrs.isValid(it)) throw WireFormatException("direct address invalid") }
        if (directAddresses.toSet().size != directAddresses.size) throw WireFormatException("direct addresses have duplicates")
    }

    public val isEmpty: Boolean get() = relayUrl == null && directAddresses.isEmpty()

    public fun toJson(): JSONObject = JSONObject().also { o ->
        relayUrl?.let { o.put("relay", it) }
        if (directAddresses.isNotEmpty()) o.put("direct", JSONArray().also { a -> directAddresses.forEach { a.put(it) } })
    }

    public companion object {
        public val NONE: KidAddr = KidAddr()
        public val FIELDS: Set<String> = setOf("relay", "direct")

        /** Strict decode; both fields optional, nothing else allowed. */
        public fun fromJson(o: JSONObject): KidAddr {
            val r = StrictObj(o, "addr")
            r.onlyKeys(emptySet(), FIELDS)
            val relay = if (r.has("relay")) r.string("relay", Limits.MAX_RELAY_URL_LEN) else null
            val direct = if (r.has("direct")) {
                val a = r.array("direct", Limits.MAX_DIRECT_ADDRS)
                (0 until a.length()).map { (a.opt(it) as? String) ?: r.fail("direct entries must be strings") }
            } else emptyList()
            return KidAddr(relay, direct)
        }
    }
}

/** Relay URL syntax check (see [KidAddr.relayUrl]). */
public object RelayUrls {
    public fun isValid(url: String): Boolean {
        if (url.isEmpty() || url.length > Limits.MAX_RELAY_URL_LEN || url.any { it.isWhitespace() || it.isISOControl() }) return false
        val u = try { URI(url) } catch (e: URISyntaxException) { return false }
        return (u.scheme == "https" || u.scheme == "http") && !u.host.isNullOrEmpty() && u.rawUserInfo == null
    }
}

/** Direct socket-address syntax check: `a.b.c.d:port` or `[ipv6]:port`, port 1..65535. */
public object DirectAddrs {
    private val V4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})$")
    private val V6 = Regex("^\\[([0-9A-Fa-f:.]{2,45})]:(\\d{1,5})$")

    public fun isValid(addr: String): Boolean {
        if (addr.length > Limits.MAX_DIRECT_ADDR_LEN) return false
        V4.matchEntire(addr)?.let { m ->
            val g = m.groupValues
            return (1..4).all { g[it].toInt() <= 255 } && port(g[5])
        }
        V6.matchEntire(addr)?.let { m ->
            val host = m.groupValues[1]
            return host.count { it == ':' } in 2..7 && !host.contains(":::") && port(m.groupValues[2])
        }
        return false
    }

    private fun port(p: String): Boolean = p.toInt() in 1..65535
}
