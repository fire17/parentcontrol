package com.fire17.parentcontrol.parent.logic

import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Limits
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.core.PhoneNumbers
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.core.Request
import com.fire17.parentcontrol.core.WireFormatException

/** LIMITED editor: the parents' numbers the child may call. Numbers are stored normalized. */
object ContactsEdit {
    enum class Reason { NAME_INVALID, NUMBER_INVALID, SHORT_NUMBER, DUPLICATE, TOO_MANY }

    sealed interface Result {
        data class Ok(val contacts: List<Contact>) : Result
        data class Error(val reason: Reason) : Result
    }

    fun add(list: List<Contact>, name: String, rawNumber: String, countryCode: String = PhoneNumbers.DEFAULT_COUNTRY_CODE): Result {
        if (list.size >= Limits.MAX_CONTACTS) return Result.Error(Reason.TOO_MANY)
        val n = PhoneNumbers.normalize(rawNumber.trim(), countryCode) ?: return Result.Error(Reason.NUMBER_INVALID)
        // A parent's phone is never a 2-4 digit short code; emergency numbers always work anyway.
        if (!n.startsWith("+") && n.length <= PhoneNumbers.SHORT_CODE_MAX) return Result.Error(Reason.SHORT_NUMBER)
        if (list.any { PhoneNumbers.normalize(it.number, countryCode) == n }) return Result.Error(Reason.DUPLICATE)
        val c = try { Contact(name.trim(), n) } catch (e: WireFormatException) { return Result.Error(Reason.NAME_INVALID) }
        return Result.Ok(list + c)
    }

    fun remove(list: List<Contact>, index: Int): List<Contact> =
        if (index in list.indices) list.filterIndexed { i, _ -> i != index } else list
}

/** One row of the PARTIAL editor. */
data class AppRow(val pkg: String, val label: String, val selected: Boolean)

/** PARTIAL editor: launchable apps with toggles, search, select all / none. */
object AppsSelection {

    /** Rows matching [query] (label or package, case-insensitive), sorted by label. Empty labels show the package. */
    fun rows(apps: List<AppInfo>, allow: Set<String>, query: String): List<AppRow> {
        val q = query.trim()
        return apps.asSequence()
            .map { AppRow(it.pkg, it.label.ifBlank { it.pkg }, it.pkg in allow) }
            .filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) || it.pkg.contains(q, ignoreCase = true) }
            .sortedWith(compareBy<AppRow>({ it.label.lowercase() }, { it.pkg }))
            .toList()
    }

    fun toggle(allow: Set<String>, pkg: String): Set<String> = if (pkg in allow) allow - pkg else allow + pkg

    /** Adds every visible row (stops at the cap). */
    fun selectAll(allow: Set<String>, visible: List<AppRow>): Set<String> {
        val out = LinkedHashSet(allow)
        for (r in visible) { if (out.size >= Limits.MAX_ALLOWLIST) break; out += r.pkg }
        return out
    }

    /** Removes every visible row; packages not shown (search filter, or uninstalled) are kept. */
    fun selectNone(allow: Set<String>, visible: List<AppRow>): Set<String> = allow - visible.map { it.pkg }.toSet()

    /** The allowlist to send: sorted, capped at [Limits.MAX_ALLOWLIST]. */
    fun toAllowlist(allow: Set<String>): List<String> = allow.sorted().take(Limits.MAX_ALLOWLIST)

    fun overCap(allow: Set<String>): Boolean = allow.size > Limits.MAX_ALLOWLIST
}

/** Pairing text typed or pasted by the parent. */
object PairingInput {
    enum class Reason { EMPTY, NOT_A_PAIRING_TEXT, OTHER_VERSION, INVALID }

    sealed interface Result {
        data class Ok(val payload: PairingPayload) : Result
        data class Error(val reason: Reason) : Result
    }

    private val TOKEN = Regex("${PairingPayload.SCHEME}:\\S+")
    private val VERSION = Regex("^${PairingPayload.SCHEME}:(\\d{1,4}):")

    /** Accepts the bare text, or a message that contains it (e.g. pasted from a chat). */
    fun parse(text: String): Result {
        val t = text.trim()
        if (t.isEmpty()) return Result.Error(Reason.EMPTY)
        val token = TOKEN.find(t)?.value ?: return Result.Error(Reason.NOT_A_PAIRING_TEXT)
        VERSION.find(token)?.groupValues?.get(1)?.toIntOrNull()?.let { v ->
            if (v != PairingPayload.VERSION) return Result.Error(Reason.OTHER_VERSION)
        }
        return try {
            Result.Ok(PairingPayload.parse(token))
        } catch (e: WireFormatException) {
            Result.Error(Reason.INVALID)
        }
    }
}

/** The name this parent gives itself on `pair`. */
object ParentName {
    fun isValid(name: String): Boolean = try {
        Request.Pair("AAAAAA", name.trim()); true
    } catch (e: WireFormatException) { false }
}

/** Override-PIN entry: two fields that must match. Hashing is [PinHash.hash] (slow; off the main thread). */
object PinInput {
    enum class Check { OK, INVALID, MISMATCH }

    fun check(pin: String, confirm: String): Check = when {
        !PinHash.isValidPin(pin) -> Check.INVALID
        pin != confirm -> Check.MISMATCH
        else -> Check.OK
    }
}
