package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.RequestKind
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesLimits
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.core.TrustedTime
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/*
 * The child's "ask permission" (RULES-V2 §4.7, §6.4 pull, §9 c). A request is the ONLY child-originated
 * data that ever leaves this phone, and only as core's [ChildRequest] (id, kind APP, pkg, wantMin, at).
 * Everything else here (the outbox, the cooldowns, the monotonic times) stays on the phone, in FileKv
 * key [AskOutbox.KEY]. Nothing here knows why an app is blocked or how long it was used.
 */

/** What the block card shows about asking, for the app it covers. */
sealed interface AskCard {
    /** Nothing at all: the card looks exactly as it does without requests. */
    object Hidden : AskCard

    /** The "ask permission" button. */
    object CanAsk : AskCard

    /** A request for this app is waiting. [noAnswerYet] = waiting for [AskOutbox.NO_ANSWER_YET_MS] or more. */
    data class Waiting(val noAnswerYet: Boolean) : AskCard

    /** Asked (or told "not now") a moment ago: the child may ask again at [atWallMs] (trusted time). */
    data class Later(val atWallMs: Long) : AskCard

    /** [AskOutbox.MAX_WAITING] requests for other apps are already waiting. */
    object Full : AskCard
}

/** What [AskOutbox.submit] did. Only [STORED] stores anything. */
enum class AskResult { STORED, NOT_ALLOWED, ALREADY_WAITING, TOO_SOON, FULL, FAILED }

/**
 * May the block card offer "ask permission" for [pkg]? Only when ALL hold:
 * the parent allowed asking (`look.childMayAsk`, false by default), the rules engine decided (v2
 * rules, no PIN override: a parent who typed the PIN is standing right there), the app is blocked by
 * the rules (locked, a window, or its time ran out; never "always allowed" or "nothing enforced"),
 * it is not a protected package (Settings, installers, stores), and its card says `tap = ASK`.
 */
object AskGate {
    fun offer(pkg: String?, rules: Rules?, overrideActive: Boolean, verdict: AppVerdict?, protectedPackages: Set<String>): Boolean {
        if (pkg == null || rules == null || verdict == null) return false
        if (!rules.look.childMayAsk || overrideActive) return false
        if (verdict.allowed || verdict.why !in ASKABLE) return false
        if (pkg in protectedPackages) return false
        return (rules.base.card(pkg)?.tap ?: Tap.ASK) == Tap.ASK
    }

    private val ASKABLE = setOf(Why.LOCKED, Why.WINDOW, Why.TIME_UP)
}

/** What the session needs from the outbox (core's RulesDevice delegates here). */
interface AskSource {
    /** The requests waiting right now (≤ [AskOutbox.MAX_WAITING]); empty when asking is off. */
    fun waiting(): List<ChildRequest>

    /** A parent answered [id] (the answer is already stored with the rules). */
    fun answered(id: String, yes: Boolean)
}

/**
 * The kid-local outbox. Limits (§4.7, §10 "spam"):
 * - at most [MAX_WAITING] waiting requests, one per app;
 * - one request per app per [COOLDOWN_MS], counted from the send, and again from a "no";
 * - a request expires [EXPIRY_MS] after it was sent (then it is deleted, never reported again).
 * Times are counted on the monotonic clock ([MonoTime]), so moving the phone's clock changes nothing.
 * After a reboot the monotonic time is gone: waiting requests are dropped (they are stale; the child
 * can ask again) and a cooldown is measured on trusted time instead, which after a reboot can only run
 * late, never early (§7), so a reboot can only lengthen a cooldown.
 *
 * [mayAsk] = the parent's switch in the rules in force; when it is off nothing is stored and nothing is
 * reported, and what was stored is deleted. [isOpen] = the app is open now: its request is moot and is
 * withdrawn (one less thing leaves the phone). Thread-safe. Never throws to its callers.
 */
class AskOutbox(
    private val kv: FileKv,
    private val mono: () -> MonoTime,
    private val trusted: () -> TrustedTime,
    private val mayAsk: () -> Boolean,
    private val isOpen: (String) -> Boolean,
    private val newId: () -> String = ::randomId,
) : AskSource {
    private data class Entry(val id: String, val pkg: String, val want: Int, val at: Long, val boot: Int, val el: Long, val wall: Long)
    private data class Cool(val pkg: String, val boot: Int, val el: Long, val wall: Long)
    private data class State(val waiting: List<Entry>, val cools: List<Cool>)

    private val lock = Any()

    /** The child taps a duration: stores one request for [pkg]. The caller has checked [AskGate.offer]. */
    fun submit(pkg: String, wantMin: Int): AskResult = synchronized(lock) {
        if (!safe(false) { mayAsk() }) { clearQuietly(); return AskResult.NOT_ALLOWED }
        if (wantMin !in RulesLimits.WANT_MIN) return AskResult.NOT_ALLOWED
        val now = mono()
        val t = trusted()
        val s = pruned(load(), now, t)
        when {
            s.waiting.any { it.pkg == pkg } -> return AskResult.ALREADY_WAITING
            coolUntil(s, pkg, now, t) != null -> return AskResult.TOO_SOON
            s.waiting.size >= MAX_WAITING -> return AskResult.FULL
        }
        val at = (t.wallMs - Math.floorMod(t.wallMs, MINUTE)).coerceAtLeast(0L)
        val id = generateSequence { newId() }.take(8).firstOrNull { c -> s.waiting.none { it.id == c } } ?: return AskResult.FAILED
        val e = Entry(id, pkg, wantMin, at, now.boot, now.elapsedMs, t.wallMs)
        // Valid on the wire, or nothing is stored (core's constructor is the contract).
        if (runCatching { request(e) }.isFailure) return AskResult.FAILED
        val next = State(s.waiting + e, s.cools.filter { it.pkg != pkg } + Cool(pkg, now.boot, now.elapsedMs, t.wallMs))
        return if (save(next)) AskResult.STORED else AskResult.FAILED
    }

    override fun waiting(): List<ChildRequest> = synchronized(lock) {
        if (!safe(false) { mayAsk() }) { clearQuietly(); return emptyList() }
        val now = mono()
        val t = trusted()
        val loaded = load()
        val s = pruned(loaded, now, t).let { p -> p.copy(waiting = p.waiting.filterNot { safe(false) { isOpen(it.pkg) } }) }
        if (s != loaded) save(s)
        s.waiting.take(MAX_WAITING).mapNotNull { runCatching { request(it) }.getOrNull() }
    }

    override fun answered(id: String, yes: Boolean) {
        synchronized(lock) {
            val s = load()
            val e = s.waiting.firstOrNull { it.id == id } ?: return
            val now = mono()
            // A "no" restarts that app's cooldown from now (§4.7: "after a no, when they may ask again").
            val cools = if (yes) s.cools else s.cools.filter { it.pkg != e.pkg } + Cool(e.pkg, now.boot, now.elapsedMs, trusted().wallMs)
            save(State(s.waiting.filterNot { it.id == id }, cools))
        }
    }

    /** What the card shows for [pkg]; [offer] = [AskGate.offer]. */
    fun card(pkg: String?, offer: Boolean): AskCard = synchronized(lock) {
        if (!offer || pkg == null) return AskCard.Hidden
        val now = mono()
        val t = trusted()
        val s = pruned(load(), now, t)
        s.waiting.firstOrNull { it.pkg == pkg }?.let { e ->
            val since = sinceSameBoot(e.boot, e.el, now) ?: 0L
            return AskCard.Waiting(since >= NO_ANSWER_YET_MS)
        }
        coolUntil(s, pkg, now, t)?.let { return AskCard.Later(it) }
        if (s.waiting.size >= MAX_WAITING) return AskCard.Full
        AskCard.CanAsk
    }

    // ---- internals ----

    private fun request(e: Entry) = ChildRequest(e.id, RequestKind.APP, pkg = e.pkg, wantMin = e.want, at = e.at)

    /** Same boot and the monotonic clock did not go back: the time since; else null (another boot). */
    private fun sinceSameBoot(boot: Int, el: Long, now: MonoTime): Long? =
        if (boot == now.boot && now.elapsedMs >= el) now.elapsedMs - el else null

    /** Expired or other-boot requests and finished cooldowns are dropped. */
    private fun pruned(s: State, now: MonoTime, t: TrustedTime): State = State(
        s.waiting.filter { e -> sinceSameBoot(e.boot, e.el, now)?.let { it < EXPIRY_MS } ?: false },
        s.cools.filter { c -> coolLeft(c, now, t) > 0L },
    )

    private fun coolLeft(c: Cool, now: MonoTime, t: TrustedTime): Long {
        val since = sinceSameBoot(c.boot, c.el, now) ?: (t.wallMs - c.wall).coerceAtLeast(0L)
        return COOLDOWN_MS - since
    }

    /** Trusted time at which [pkg] may be asked for again, or null if it may be now. */
    private fun coolUntil(s: State, pkg: String, now: MonoTime, t: TrustedTime): Long? =
        s.cools.filter { it.pkg == pkg }.maxOfOrNull { coolLeft(it, now, t) }?.takeIf { it > 0L }?.let { t.wallMs + it }

    private fun <T> safe(default: T, f: () -> T): T = try { f() } catch (x: Throwable) { default }

    private fun clearQuietly() {
        try { if (kv.read(KEY) != null) kv.write(KEY, null) } catch (x: Throwable) { /* next call retries */ }
    }

    private fun load(): State = try { decode(kv.read(KEY)) } catch (x: Throwable) { EMPTY }

    private fun save(s: State): Boolean = try {
        kv.write(KEY, if (s.waiting.isEmpty() && s.cools.isEmpty()) null else encode(s))
        true
    } catch (x: Throwable) {
        false
    }

    private fun encode(s: State): String {
        val w = JSONArray()
        for (e in s.waiting) w.put(JSONObject().put("id", e.id).put("pkg", e.pkg).put("want", e.want).put("at", e.at).put("boot", e.boot).put("el", e.el).put("wall", e.wall))
        val c = JSONArray()
        for (x in s.cools) c.put(JSONObject().put("pkg", x.pkg).put("boot", x.boot).put("el", x.el).put("wall", x.wall))
        return JSONObject().put("w", w).put("c", c).toString()
    }

    /** Anything unreadable is an empty outbox (the child can ask again). */
    private fun decode(raw: String?): State {
        if (raw == null) return EMPTY
        return try {
            val o = JSONObject(raw)
            val w = o.getJSONArray("w")
            val c = o.getJSONArray("c")
            State(
                (0 until minOf(w.length(), MAX_WAITING)).map { i ->
                    val e = w.getJSONObject(i)
                    Entry(e.getString("id"), e.getString("pkg"), e.getInt("want"), e.getLong("at"), e.getInt("boot"), e.getLong("el"), e.getLong("wall"))
                },
                (0 until minOf(c.length(), MAX_COOLS)).map { i ->
                    val x = c.getJSONObject(i)
                    Cool(x.getString("pkg"), x.getInt("boot"), x.getLong("el"), x.getLong("wall"))
                },
            )
        } catch (x: Exception) {
            EMPTY
        }
    }

    companion object {
        const val KEY = "ask_outbox"
        val MAX_WAITING: Int = RulesLimits.MAX_WAITING_REQUESTS
        const val COOLDOWN_MS: Long = 10 * 60_000L
        const val EXPIRY_MS: Long = 60 * 60_000L

        /** After this long without an answer the card says "no answer yet" (spec silent; chosen). */
        const val NO_ANSWER_YET_MS: Long = 5 * 60_000L
        private const val MAX_COOLS = 64
        private const val MINUTE = 60_000L
        private val EMPTY = State(emptyList(), emptyList())
        private val rnd = SecureRandom()

        /** 16 lower-case hex (core's request id syntax), random. */
        fun randomId(): String = ByteArray(8).also { rnd.nextBytes(it) }.joinToString("") { "%02x".format(it) }
    }
}
