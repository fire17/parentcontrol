package com.fire17.parentcontrol.parent.logic

/**
 * Which `_adb-tls-connect._tcp` service is THE paired watch (b-watchinstall, after the first real try). Pure, tested.
 *
 * A service is accepted when its instance name equals the GUID the watch gave at pairing (case-insensitive; NsdManager
 * may change case or add an escaped suffix like " (2)" on a name clash), OR when it resolves to the SAME IPv4 address
 * the pairing connected to. A service at another address with another name is never accepted: the phone's own
 * wireless debugging (e.g. Shizuku) advertises the same service type.
 */
object WatchFinder {
    data class Seen(val name: String, val host: String?, val port: Int?)

    /** What the search saw, for the failure line: counts and yes/no only. */
    data class Summary(val services: Int, val resolved: Int, val atPairedHost: Boolean, val nameMatch: Boolean) {
        fun detail(): String = "connect services seen: $services, resolved: $resolved, at paired address: ${yn(atPairedHost)}, name match: ${yn(nameMatch)}"
        private fun yn(b: Boolean) = if (b) "yes" else "no"
    }

    fun nameMatches(name: String, guid: String?): Boolean {
        if (guid.isNullOrEmpty() || guid == "-") return false
        val n = name.trim().removeSuffix(".").replace(Regex("\\s*\\(\\d+\\)$"), "")
        return n.equals(guid, ignoreCase = true)
    }

    fun accept(s: Seen, guid: String?, pairedHost: String?): Boolean =
        s.host != null && s.port != null && s.port in 1..65535 && (nameMatches(s.name, guid) || (pairedHost != null && s.host == pairedHost))

    /** The best of [seen]: a name match first, else one at the paired address. */
    fun pick(seen: List<Seen>, guid: String?, pairedHost: String?): Seen? =
        seen.firstOrNull { accept(it, guid, pairedHost) && nameMatches(it.name, guid) } ?: seen.firstOrNull { accept(it, guid, pairedHost) }

    fun summary(seenNames: Set<String>, resolved: List<Seen>, guid: String?, pairedHost: String?) = Summary(
        services = seenNames.size, resolved = resolved.size,
        atPairedHost = pairedHost != null && resolved.any { it.host == pairedHost },
        nameMatch = seenNames.any { nameMatches(it, guid) },
    )
}
