package com.fire17.parentcontrol.parent.logic

/**
 * The parent app's own DIAGNOSTICS record (b-watchinstall; the owner's order: "you should do the error handling
 * yourself"): a bounded ring of the app's OWN events, read over the Genie link (`diag`, read-only). Pure, tested.
 *
 * EVERY entry is built here from TYPED fields by [line]; no other code passes a free string in. Text fields are
 * restricted to a short safe alphabet and cut ([word]); numbers are numbers. What can appear (genie/PROTOCOL.md `diag`):
 *  - installer state names, WatchInstall.Reason names, their short detail (the same words the page shows);
 *  - discovery: the service TYPE, counts, per service yes/no flags, the NSD error code, the port, and the WATCH's LAN
 *    IPv4 address (allowed on purpose: the lead debugs "found at another IP" vs "not found" with it);
 *  - elapsed milliseconds, exception CLASS names (never messages), the phone's API level, version names/codes.
 * NEVER: anything about a child, node ids, tokens, codes (pairing or Genie), the ADB key, exception messages, stack
 * traces, Wi-Fi names, service instance NAMES (only "name equals the stored id: yes/no").
 */
object Diag {
    const val MAX_ENTRIES = 100
    const val MAX_CHARS = 300
    private const val MAX_WORD = 60
    /** A Reason detail may be a longer sentence of counts (WATCH_NOT_FOUND): kept whole up to this. */
    private const val MAX_DETAIL = 120

    /** The typed events. Add a case here (and to [line]) for a new kind of app-side failure. */
    sealed interface Event {
        data class Start(val apiLevel: Int, val carriedName: String?, val carriedCode: Long?, val lastSeenCode: Long?) : Event
        data class State(val state: String, val reason: String?, val detail: String?) : Event
        data class Step(val step: String, val elapsedMs: Long) : Event
        data class SearchStart(val serviceType: String, val byId: Boolean, val byAddress: Boolean, val manual: Boolean) : Event
        data class ServiceFound(val index: Int, val nameIsId: Boolean) : Event
        data class ServiceResolved(val index: Int, val ipv4: String?, val port: Int?, val atPairedIp: Boolean, val accepted: Boolean) : Event
        data class ServiceResolveFailed(val index: Int, val nsdError: Int) : Event
        data class SearchEnd(val found: Int, val resolved: Int, val picked: Boolean, val elapsedMs: Long, val discoveryError: Int?) : Event
        data class Failure(val where: String, val exceptionClass: String?) : Event
        data class WatchReported(val versionCode: Long?, val isWatch: Boolean?) : Event
        /** An AUTOMATIC watch update: [phase] started / skipped / result, [why] the skip reason or the result word. */
        data class AutoUpdate(val phase: String, val why: String?, val carriedCode: Long?, val lastSeenCode: Long?) : Event
        /** The connection to the children's phones started (or did not): exception CLASS only, never its message. */
        data class TransportStart(val ok: Boolean, val exceptionClass: String?, val hasNetwork: Boolean?, val apiLevel: Int) : Event
        /** Where a pairing is sent: typed or found, the watch's pairing address, and whether the search was running. */
        data class PairTarget(val typed: Boolean, val found: Boolean, val ipv4: String?, val port: Int?, val searching: Boolean) : Event
    }

    /** The one builder: "+<seconds since the run's first entry>s <kind> k=v …", at most [MAX_CHARS]. */
    fun line(e: Event, secondsSinceStart: Long): String {
        val t = "+${secondsSinceStart.coerceIn(0, 9_999_999)}s"
        val body = when (e) {
            is Event.Start -> "start api=${e.apiLevel.coerceIn(0, 999)} carried=${word(e.carriedName)}/${num(e.carriedCode)} watch_last=${num(e.lastSeenCode)}"
            is Event.State -> "state ${word(e.state)} reason=${word(e.reason)} detail=${word(e.detail, MAX_DETAIL)}"
            is Event.Step -> "step ${word(e.step)} ms=${e.elapsedMs.coerceIn(0, 99_999_999)}"
            is Event.SearchStart -> "search ${word(e.serviceType)} by_id=${yn(e.byId)} by_address=${yn(e.byAddress)} manual=${yn(e.manual)}"
            is Event.ServiceFound -> "found #${e.index.coerceIn(0, 999)} name_is_id=${yn(e.nameIsId)}"
            is Event.ServiceResolved -> "resolved #${e.index.coerceIn(0, 999)} ip=${ipv4(e.ipv4)} port=${port(e.port)} at_paired_ip=${yn(e.atPairedIp)} accepted=${yn(e.accepted)}"
            is Event.ServiceResolveFailed -> "resolve_failed #${e.index.coerceIn(0, 999)} nsd_error=${e.nsdError.coerceIn(-999, 999)}"
            is Event.SearchEnd -> "search_end found=${e.found.coerceIn(0, 999)} resolved=${e.resolved.coerceIn(0, 999)} picked=${yn(e.picked)} ms=${e.elapsedMs.coerceIn(0, 99_999_999)} discovery_error=${e.discoveryError?.coerceIn(-999, 999) ?: "-"}"
            is Event.Failure -> "failure at=${word(e.where)} class=${word(e.exceptionClass)}"
            is Event.WatchReported -> "watch version=${num(e.versionCode)} is_watch=${e.isWatch?.let { yn(it) } ?: "-"}"
            is Event.AutoUpdate -> "auto_update ${word(e.phase)} why=${word(e.why)} carried=${num(e.carriedCode)} watch_last=${num(e.lastSeenCode)}"
            is Event.TransportStart -> "transport_start ok=${yn(e.ok)} class=${word(e.exceptionClass)} network=${e.hasNetwork?.let { yn(it) } ?: "-"} api=${e.apiLevel.coerceIn(0, 999)}"
            is Event.PairTarget -> "pair_target typed=${yn(e.typed)} found=${yn(e.found)} ip=${ipv4(e.ipv4)} port=${port(e.port)} searching=${yn(e.searching)}"
        }
        return "$t $body".take(MAX_CHARS)
    }

    /** A short safe token: letters, digits and _ . : - / ; anything else becomes "_"; cut to [MAX_WORD]; null → "-". */
    fun word(s: String?, max: Int = MAX_WORD): String {
        if (s.isNullOrEmpty()) return "-"
        val clean = buildString { for (c in s.take(max)) append(if (c.isLetterOrDigit() && c.code < 128 || c in "_.:-/") c else '_') }
        return clean.ifEmpty { "-" }
    }

    /** Only a dotted IPv4 address passes; anything else is "-". */
    fun ipv4(s: String?): String {
        val m = s?.let { Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})").matchEntire(it) } ?: return "-"
        return if ((1..4).all { m.groupValues[it].toInt() <= 255 }) s else "-"
    }

    private fun port(p: Int?) = if (p != null && p in 1..65535) p.toString() else "-"
    private fun num(n: Long?) = n?.coerceIn(-1, 9_999_999_999)?.toString() ?: "-"
    private fun yn(b: Boolean) = if (b) "yes" else "no"

    /** A bounded ring of lines, oldest first. */
    class Ring(private val max: Int = MAX_ENTRIES) {
        private val lines = ArrayDeque<String>()
        private var startAt: Long? = null

        @Synchronized fun add(e: Event, nowMs: Long, newRun: Boolean = false) {
            if (newRun || startAt == null) startAt = nowMs
            val secs = (nowMs - (startAt ?: nowMs)) / 1000
            lines.addLast(line(e, secs))
            while (lines.size > max) lines.removeFirst()
        }

        @Synchronized fun all(): List<String> = lines.toList()

        /** Restores lines read back from the app-private file (each re-cut; only well-formed ones kept). */
        @Synchronized fun restore(saved: List<String>) {
            lines.clear()
            for (l in saved.takeLast(max)) if (l.startsWith("+") && l.length <= MAX_CHARS && l.all { it.code in 32..126 }) lines.addLast(l)
        }
    }
}
