package com.fire17.parentcontrol.core

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/*
 * Rules v2 (notes/RULES-V2.md §4): the types the kid stores in place of a v1 [Policy].
 *
 * Same conventions as Policy.kt: every type is valid by construction (constructor and `copy` throw
 * [WireFormatException]), codecs are STRICT (unknown or missing fields rejected, every list and
 * string capped), and per-app data is always an ARRAY of objects with a `pkg` field, never a map
 * keyed by package (Privacy.REPLY_FIELD_PATHS uses object keys as path segments).
 *
 * Privacy by construction: no type in this file carries usage. Minutes used live only in the
 * kid-local [Ledger] (RulesEngine.kt), which has no codec.
 */

/** Open or Locked: "מה מותר". */
public enum class Access {
    OPEN, LOCKED;

    public companion object {
        public fun fromWire(s: String): Access? = entries.firstOrNull { it.name == s }
    }
}

/** Who may be called (besides emergency numbers and [Rules.contacts], which are always callable). */
public enum class Calls {
    ANYONE, PARENTS;

    public companion object {
        public fun fromWire(s: String): Calls? = entries.firstOrNull { it.name == s }
    }
}

/** §8: our launcher is the home screen, or the phone's own launcher stays and we only lock. */
public enum class Enforce {
    LAUNCHER, LOCK_ONLY;

    public companion object {
        public fun fromWire(s: String): Enforce? = entries.firstOrNull { it.name == s }
    }
}

/** "מה visible": [WHEN_OPEN] = v1, [ALWAYS] shows a locked app dimmed, [NEVER] hides even when open. */
public enum class Show {
    WHEN_OPEN, ALWAYS, NEVER;

    public companion object {
        public fun fromWire(s: String): Show? = entries.firstOrNull { it.name == s }
    }
}

/** What a tap on a locked, shown app does: lock card with "Ask", lock card without it, nothing. */
public enum class Tap {
    ASK, MESSAGE, NOTHING;

    public companion object {
        public fun fromWire(s: String): Tap? = entries.firstOrNull { it.name == s }
    }
}

/** §4.7: what the child asks for. */
public enum class RequestKind {
    APP, LOOK, NEW_LOOK;

    public companion object {
        public fun fromWire(s: String): RequestKind? = entries.firstOrNull { it.name == s }
    }
}

/** Caps of every Rules field (§4). Anything bigger is rejected, never truncated. */
public object RulesLimits {
    public const val MAX_APP_CARDS: Int = 500
    public const val MAX_CHANGE_APPS: Int = 500
    public const val MAX_WEEKLY: Int = 64
    public const val MAX_ONCE: Int = 64
    public const val MAX_RESETS: Int = 500
    public const val MAX_MSG_LEN: Int = 120
    public const val MAX_WINDOW_NAME_LEN: Int = 32
    public const val MAX_TIMER_MIN: Int = 720
    public const val MAX_FOR_MIN: Int = 720
    public const val MINUTES_PER_DAY: Int = 1440
    public const val MAX_TZ_LEN: Int = 64
    public const val MAX_STYLE_LEN: Int = 32
    public const val MAX_ID_LEN: Int = 16
    public const val MAX_NOTE_LEN: Int = 80
    public const val MAX_WAITING_REQUESTS: Int = 3
    public val WANT_MIN: Set<Int> = setOf(15, 30, 60)
    public const val DEFAULT_TZ: String = "Asia/Jerusalem"
    public const val DEFAULT_STYLE: String = "default"
}

/** Syntax of the ids in Rules. */
public object RuleIds {
    private val WINDOW = Regex("^[a-z0-9]{1,${RulesLimits.MAX_ID_LEN}}$")
    private val REQUEST = Regex("^[0-9a-f]{16}$")
    private val STYLE = Regex("^[a-z0-9-]{1,${RulesLimits.MAX_STYLE_LEN}}$")

    /** Weekly and Once ids: `[a-z0-9]{1,16}`, parent-made (a Once id is also its idempotency key). */
    public fun isWindowId(s: String): Boolean = WINDOW.matches(s)

    /** ChildRequest ids: exactly 16 lower-case hex, kid-random. */
    public fun isRequestId(s: String): Boolean = REQUEST.matches(s)

    /** Look style ids: `[a-z0-9-]{1,32}` (an id in the catalogue shipped in the kid app). */
    public fun isStyle(s: String): Boolean = STYLE.matches(s)

    /** An IANA region id the JVM knows (fixed offsets like "+02:00" are not accepted). */
    public fun isZone(s: String): Boolean = s.length <= RulesLimits.MAX_TZ_LEN && s in ZoneId.getAvailableZoneIds()
}

private fun bad(m: String): Nothing = throw WireFormatException(m)

/** Package list checks shared by base cards and changes. */
private fun checkPkgs(pkgs: List<String>, max: Int, what: String) {
    if (pkgs.size > max) bad("$what larger than $max")
    for (p in pkgs) {
        if (!Packages.isValid(p)) bad("$what package invalid")
        // §4.2: nobody can block (or name) the dialer / system UI / in-call UI / emergency info.
        // Own package and default dialer are device-specific: [Rules.requireNoAlwaysAllowed] checks those.
        if (p in AlwaysAllowed.SYSTEM_PACKAGES) bad("$what names an always-allowed package")
    }
    if (pkgs.toSet().size != pkgs.size) bad("$what has duplicate packages")
}

private fun checkText(s: String?, max: Int, what: String) {
    if (s != null && !Text.isCleanName(s, max)) bad("$what invalid")
}

// ---- strict-reader helpers (StrictObj is internal to core) ----

private fun StrictObj.int(k: String, range: IntRange): Int {
    val v = long(k)
    if (v < range.first || v > range.last) fail("$k out of range $range")
    return v.toInt()
}

private fun StrictObj.optInt(k: String, range: IntRange): Int? = if (has(k)) int(k, range) else null

private fun StrictObj.optLong(k: String): Long? = if (has(k)) long(k) else null

private fun StrictObj.optString(k: String, max: Int): String? = if (has(k)) string(k, max) else null

private fun <T> StrictObj.enumOf(k: String, parse: (String) -> T?): T = parse(string(k, 16)) ?: fail("unknown $k")

private fun <T> StrictObj.optEnum(k: String, parse: (String) -> T?): T? = if (has(k)) enumOf(k, parse) else null

private fun <T> StrictObj.objects(k: String, max: Int, f: (JSONObject) -> T): List<T> {
    val a = array(k, max)
    return (0 until a.length()).map { f((a.opt(it) as? JSONObject) ?: fail("$k entries must be objects")) }
}

private fun <T> JSONObject.putList(k: String, xs: List<T>, f: (T) -> Any): JSONObject =
    put(k, JSONArray().also { a -> xs.forEach { a.put(f(it)) } })

/**
 * The card of one app in the normal day (§4.2). [show]/[tap]/[msg] only shape the display;
 * [minutes] is the daily timer (null = none), [resetAt] the minute of day in [Rules.tz] it resets
 * by itself (null = only a parent resets).
 */
public data class AppCard(
    val pkg: String,
    val access: Access,
    val show: Show = Show.WHEN_OPEN,
    val tap: Tap = Tap.ASK,
    val msg: String? = null,
    val minutes: Int? = null,
    val resetAt: Int? = null,
) {
    init {
        checkPkgs(listOf(pkg), 1, "card")
        checkText(msg, RulesLimits.MAX_MSG_LEN, "card msg")
        if (minutes != null && minutes !in 1..RulesLimits.MAX_TIMER_MIN) bad("card minutes out of range")
        if (resetAt != null && resetAt !in 0 until RulesLimits.MINUTES_PER_DAY) bad("card resetAt out of range")
        if (resetAt != null && minutes == null) bad("card resetAt without minutes")
    }

    public fun toJson(): JSONObject = JSONObject()
        .put("pkg", pkg).put("access", access.name).put("show", show.name).put("tap", tap.name)
        .also { o -> msg?.let { o.put("msg", it) }; minutes?.let { o.put("minutes", it) }; resetAt?.let { o.put("resetAt", it) } }

    public companion object {
        public val REQUIRED: Set<String> = setOf("pkg", "access", "show", "tap")
        public val OPTIONAL: Set<String> = setOf("msg", "minutes", "resetAt")

        public fun fromJson(o: JSONObject): AppCard {
            val r = StrictObj(o, "card")
            r.onlyKeys(REQUIRED, OPTIONAL)
            return AppCard(
                pkg = r.string("pkg", Limits.MAX_PKG_LEN),
                access = r.enumOf("access", { Access.fromWire(it) }),
                show = r.enumOf("show", { Show.fromWire(it) }),
                tap = r.enumOf("tap", { Tap.fromWire(it) }),
                msg = r.optString("msg", RulesLimits.MAX_MSG_LEN),
                minutes = r.optInt("minutes", 1..RulesLimits.MAX_TIMER_MIN),
                resetAt = r.optInt("resetAt", 0 until RulesLimits.MINUTES_PER_DAY),
            )
        }
    }
}

/** One app named in a [Change]: only Open/Locked, never show/tap/timers (§4.3). */
public data class AppAccess(val pkg: String, val access: Access) {
    init {
        checkPkgs(listOf(pkg), 1, "change app")
    }

    public fun toJson(): JSONObject = JSONObject().put("pkg", pkg).put("access", access.name)

    public companion object {
        public fun fromJson(o: JSONObject): AppAccess {
            val r = StrictObj(o, "change app")
            r.onlyKeys(setOf("pkg", "access"))
            return AppAccess(r.string("pkg", Limits.MAX_PKG_LEN), r.enumOf("access", { Access.fromWire(it) }))
        }
    }
}

/**
 * What a weekly window or a one-time change does (§4.3). Null [others]/[calls] = no opinion.
 * Its opinion about an app: its [apps] entry if named, else [others].
 */
public data class Change(
    val others: Access? = null,
    val calls: Calls? = null,
    val apps: List<AppAccess> = emptyList(),
) {
    init {
        checkPkgs(apps.map { it.pkg }, RulesLimits.MAX_CHANGE_APPS, "change apps")
    }

    private val byPkg: Map<String, Access> = apps.associate { it.pkg to it.access }

    /** The access this change names [pkg] with, or null if it does not name it. */
    public fun named(pkg: String): Access? = byPkg[pkg]

    /** True if this change takes anything away (an app, every other app, or calls). */
    public fun restrictsAnything(): Boolean =
        others == Access.LOCKED || calls == Calls.PARENTS || apps.any { it.access == Access.LOCKED }

    internal fun putInto(o: JSONObject): JSONObject {
        others?.let { o.put("others", it.name) }
        calls?.let { o.put("calls", it.name) }
        return o.putList("apps", apps) { it.toJson() }
    }

    internal companion object {
        val REQUIRED: Set<String> = setOf("apps")
        val OPTIONAL: Set<String> = setOf("others", "calls")

        fun read(r: StrictObj): Change = Change(
            others = r.optEnum("others", { Access.fromWire(it) }),
            calls = r.optEnum("calls", { Calls.fromWire(it) }),
            apps = r.objects("apps", RulesLimits.MAX_CHANGE_APPS, { AppAccess.fromJson(it) }),
        )
    }
}

/** The normal day (§4.2): every app without a card follows [others], including apps installed later. */
public data class Base(
    val others: Access,
    val calls: Calls,
    val apps: List<AppCard> = emptyList(),
) {
    init {
        checkPkgs(apps.map { it.pkg }, RulesLimits.MAX_APP_CARDS, "base apps")
    }

    private val byPkg: Map<String, AppCard> = apps.associateBy { it.pkg }

    public fun card(pkg: String): AppCard? = byPkg[pkg]

    public fun toJson(): JSONObject = JSONObject().put("others", others.name).put("calls", calls.name)
        .putList("apps", apps) { it.toJson() }

    public companion object {
        public fun fromJson(o: JSONObject): Base {
            val r = StrictObj(o, "base")
            r.onlyKeys(setOf("others", "calls", "apps"))
            return Base(
                others = r.enumOf("others", { Access.fromWire(it) }),
                calls = r.enumOf("calls", { Calls.fromWire(it) }),
                apps = r.objects("apps", RulesLimits.MAX_APP_CARDS, { AppCard.fromJson(it) }),
            )
        }
    }
}

/**
 * A weekly window (§4.4). [days] ⊆ 1..7 (ISO, Monday = 1). [from]/[to] are minutes of day in
 * [Rules.tz]; `to <= from` crosses midnight and the window belongs to the day it STARTS
 * (`to == from` = 24 hours).
 */
public data class Weekly(
    val id: String,
    val name: String,
    val days: Set<Int>,
    val from: Int,
    val to: Int,
    val change: Change,
) {
    init {
        if (!RuleIds.isWindowId(id)) bad("weekly id invalid")
        checkText(name, RulesLimits.MAX_WINDOW_NAME_LEN, "weekly name")
        if (days.isEmpty() || days.any { it !in 1..7 }) bad("weekly days invalid")
        if (from !in 0 until RulesLimits.MINUTES_PER_DAY || to !in 0 until RulesLimits.MINUTES_PER_DAY) bad("weekly from/to out of range")
    }

    public fun toJson(): JSONObject = change.putInto(
        JSONObject().put("id", id).put("name", name)
            .put("days", JSONArray().also { a -> days.sorted().forEach { a.put(it) } })
            .put("from", from).put("to", to),
    )

    public companion object {
        public fun fromJson(o: JSONObject): Weekly {
            val r = StrictObj(o, "weekly")
            r.onlyKeys(setOf("id", "name", "days", "from", "to") + Change.REQUIRED, Change.OPTIONAL)
            val da = r.array("days", 7)
            val days = (0 until da.length()).map { (da.opt(it) as? Int) ?: r.fail("days entries must be integers") }
            if (days.toSet().size != days.size) r.fail("days has duplicates")
            return Weekly(
                id = r.string("id", RulesLimits.MAX_ID_LEN),
                name = r.string("name", RulesLimits.MAX_WINDOW_NAME_LEN),
                days = days.toSet(),
                from = r.int("from", 0 until RulesLimits.MINUTES_PER_DAY),
                to = r.int("to", 0 until RulesLimits.MINUTES_PER_DAY),
                change = Change.read(r),
            )
        }
    }
}

/**
 * A one-time change (§4.5). [from] null = `ARRIVAL` (the kid fills in its trusted time);
 * [until] absolute ms, or [forMin] minutes counted from [from], or neither = until a parent ends it.
 * [createdAt] = the parent's clock, clamped to the kid's trusted time on arrival ([arrive]).
 *
 * Inside [Rules] every Once is ARRIVED: [from] absolute and [forMin] folded into [until]. The
 * arrival order (§4.5 `seq`) is the Once's position in [Rules.once]: the kid appends on arrival,
 * so the stored form never needs `seq` or `forMin` (neither is a §6.5 reply path).
 */
public data class Once(
    val id: String,
    val name: String,
    val from: Long?,
    val until: Long?,
    val forMin: Int?,
    val createdAt: Long,
    val setBy: String,
    val change: Change,
) {
    init {
        if (!RuleIds.isWindowId(id)) bad("once id invalid")
        checkText(name, RulesLimits.MAX_WINDOW_NAME_LEN, "once name")
        if (from != null && from < 0) bad("once from must be >= 0")
        if (until != null && forMin != null) bad("once has both until and forMin")
        if (until != null && until <= (from ?: 0L)) bad("once until must be after from")
        if (forMin != null && forMin !in 1..RulesLimits.MAX_FOR_MIN) bad("once forMin out of range")
        if (createdAt < 0) bad("once createdAt must be >= 0")
        if (setBy.isNotEmpty() && !NodeIds.isValid(setBy)) bad("once setBy is not a node id")
    }

    /** True when stored form: [from] absolute and no [forMin]. */
    public val isArrived: Boolean get() = from != null && forMin == null

    /** The end instant, or null = no end (until a parent removes it). Only meaningful when arrived. */
    public val end: Long? get() = until ?: if (from != null && forMin != null) from + forMin * 60_000L else null

    /** Active at [t]: `from <= t < end`. Not-yet-arrived changes are never active. */
    public fun isActiveAt(t: Long): Boolean = from != null && from <= t && (end?.let { t < it } ?: true)

    /** Ended at [t] (the kid prunes these; arriving already ended = `EXPIRED`). */
    public fun hasEndedAt(t: Long): Boolean = end?.let { t >= it } ?: false

    /**
     * The stored form when it reaches the kid at trusted time [now]: `ARRIVAL` → [now], `forMin`
     * → an absolute until, createdAt clamped to [now]. Null = it had already ended on arrival
     * (§6.2 `st: EXPIRED`; the parent shows "never reached the phone in time").
     */
    public fun arrive(now: Long): Once? {
        val f = from ?: now
        val u = until ?: forMin?.let { f + it * 60_000L }
        if (u != null && u <= maxOf(f, now)) return null
        return Once(id, name, f, u, null, minOf(createdAt, now), setBy, change)
    }

    public fun toJson(): JSONObject = change.putInto(
        JSONObject().put("id", id).put("name", name).put("from", from ?: ARRIVAL)
            .also { o -> until?.let { o.put("until", it) }; forMin?.let { o.put("forMin", it) } }
            .put("createdAt", createdAt).put("setBy", setBy),
    )

    public companion object {
        public const val ARRIVAL: String = "ARRIVAL"

        public fun fromJson(o: JSONObject): Once {
            val r = StrictObj(o, "once")
            r.onlyKeys(setOf("id", "name", "from", "createdAt", "setBy") + Change.REQUIRED, setOf("until", "forMin") + Change.OPTIONAL)
            val from: Long? = when (val f = o.opt("from")) {
                ARRIVAL -> null
                is Int, is Long -> r.long("from")
                else -> r.fail("from must be an integer or \"$ARRIVAL\"")
            }
            return Once(
                id = r.string("id", RulesLimits.MAX_ID_LEN),
                name = r.string("name", RulesLimits.MAX_WINDOW_NAME_LEN),
                from = from,
                until = r.optLong("until"),
                forMin = r.optInt("forMin", 1..RulesLimits.MAX_FOR_MIN),
                createdAt = r.long("createdAt"),
                setBy = r.string("setBy", Limits.MAX_NODE_ID_LEN, allowEmpty = true),
                change = Change.read(r),
            )
        }
    }
}

/** The last manual timer reset of one app (§4.1 `resets`), in trusted time. */
public data class TimerReset(val pkg: String, val at: Long) {
    init {
        checkPkgs(listOf(pkg), 1, "reset")
        if (at < 0) bad("reset at must be >= 0")
    }

    public fun toJson(): JSONObject = JSONObject().put("pkg", pkg).put("at", at)

    public companion object {
        public fun fromJson(o: JSONObject): TimerReset {
            val r = StrictObj(o, "reset")
            r.onlyKeys(setOf("pkg", "at"))
            return TimerReset(r.string("pkg", Limits.MAX_PKG_LEN), r.long("at"))
        }
    }
}

/** The child's look (§4.6). Never an input of the engine's decide(): looks cannot change abilities. */
public data class Look(
    val style: String = RulesLimits.DEFAULT_STYLE,
    val childMayChoose: Boolean = false,
    val childMayAsk: Boolean = false,
) {
    init {
        if (!RuleIds.isStyle(style)) bad("look style invalid")
    }

    public fun toJson(): JSONObject = JSONObject().put("style", style)
        .put("childMayChoose", childMayChoose).put("childMayAsk", childMayAsk)

    public companion object {
        public fun fromJson(o: JSONObject): Look {
            val r = StrictObj(o, "look")
            r.onlyKeys(setOf("style", "childMayChoose", "childMayAsk"))
            return Look(r.string("style", RulesLimits.MAX_STYLE_LEN), r.bool("childMayChoose"), r.bool("childMayAsk"))
        }
    }
}

/**
 * What the kid stores (§4.1), replacing the v1 [Policy]. [rev] continues the v1 rev counter;
 * [baseRev] is the rev at which the passive part (everything but [once] and [resets]) last changed.
 */
public data class Rules(
    val rev: Long,
    val baseRev: Long,
    val setBy: String,
    val ts: Long,
    val tz: String = RulesLimits.DEFAULT_TZ,
    val enforce: Enforce = Enforce.LAUNCHER,
    val contacts: List<Contact> = emptyList(),
    val base: Base,
    val weekly: List<Weekly> = emptyList(),
    val once: List<Once> = emptyList(),
    val resets: List<TimerReset> = emptyList(),
    val look: Look = Look(),
    val msg: String? = null,
) {
    init {
        if (rev < 0) bad("rev must be >= 0")
        if (baseRev !in 0..rev) bad("baseRev must be in 0..rev")
        if (ts < 0) bad("ts must be >= 0")
        if (setBy.isNotEmpty() && !NodeIds.isValid(setBy)) bad("setBy is not a node id")
        if (!RuleIds.isZone(tz)) bad("tz is not an IANA zone")
        if (contacts.size > Limits.MAX_CONTACTS) bad("contacts larger than ${Limits.MAX_CONTACTS}")
        if (weekly.size > RulesLimits.MAX_WEEKLY) bad("weekly larger than ${RulesLimits.MAX_WEEKLY}")
        if (weekly.map { it.id }.toSet().size != weekly.size) bad("weekly has duplicate ids")
        if (once.size > RulesLimits.MAX_ONCE) bad("once larger than ${RulesLimits.MAX_ONCE}")
        if (once.map { it.id }.toSet().size != once.size) bad("once has duplicate ids")
        if (once.any { !it.isArrived }) bad("once in rules must be arrived (absolute from, no forMin)")
        if (resets.size > RulesLimits.MAX_RESETS) bad("resets larger than ${RulesLimits.MAX_RESETS}")
        if (resets.map { it.pkg }.toSet().size != resets.size) bad("resets has duplicate packages")
        checkText(msg, RulesLimits.MAX_MSG_LEN, "msg")
    }

    /** The parent's zone; the phone's own zone is never used. */
    public val zone: ZoneId get() = ZoneId.of(tz)

    /** Last manual reset of [pkg], if any. */
    public fun resetOf(pkg: String): Long? = resets.firstOrNull { it.pkg == pkg }?.at

    /**
     * Device-specific half of the §4.2 rule (own package, default dialer): throws if any card or
     * change names a package in [alwaysAllowed]. The constructor already rejects the fixed system set.
     */
    public fun requireNoAlwaysAllowed(alwaysAllowed: Set<String>): Rules {
        val named = base.apps.map { it.pkg } + (weekly.map { it.change } + once.map { it.change }).flatMap { c -> c.apps.map { it.pkg } }
        if (named.any { it in alwaysAllowed }) bad("rules name an always-allowed package")
        return this
    }

    /** Without the one-time changes that ended at [t] (the kid prunes on every write). */
    public fun pruned(t: Long): Rules = if (once.none { it.hasEndedAt(t) }) this else copy(once = once.filterNot { it.hasEndedAt(t) })

    public fun toJson(): JSONObject = JSONObject()
        .put("rev", rev).put("baseRev", baseRev).put("setBy", setBy).put("ts", ts)
        .put("tz", tz).put("enforce", enforce.name)
        .putList("contacts", contacts) { it.toJson() }
        .put("base", base.toJson())
        .putList("weekly", weekly) { it.toJson() }
        .putList("once", once) { it.toJson() }
        .putList("resets", resets) { it.toJson() }
        .put("look", look.toJson())
        .also { o -> msg?.let { o.put("msg", it) } }

    public companion object {
        public val REQUIRED: Set<String> =
            setOf("rev", "baseRev", "setBy", "ts", "tz", "enforce", "contacts", "base", "weekly", "once", "resets", "look")
        public val OPTIONAL: Set<String> = setOf("msg")

        public fun fromJson(o: JSONObject): Rules {
            val r = StrictObj(o, "rules")
            r.onlyKeys(REQUIRED, OPTIONAL)
            return Rules(
                rev = r.long("rev"),
                baseRev = r.long("baseRev"),
                setBy = r.string("setBy", Limits.MAX_NODE_ID_LEN, allowEmpty = true),
                ts = r.long("ts"),
                tz = r.string("tz", RulesLimits.MAX_TZ_LEN),
                enforce = r.enumOf("enforce", { Enforce.fromWire(it) }),
                contacts = r.objects("contacts", Limits.MAX_CONTACTS, { Contact.fromJson(it) }),
                base = Base.fromJson(r.obj("base")),
                weekly = r.objects("weekly", RulesLimits.MAX_WEEKLY, { Weekly.fromJson(it) }),
                once = r.objects("once", RulesLimits.MAX_ONCE, { Once.fromJson(it) }),
                resets = r.objects("resets", RulesLimits.MAX_RESETS, { TimerReset.fromJson(it) }),
                look = Look.fromJson(r.obj("look")),
                msg = r.optString("msg", RulesLimits.MAX_MSG_LEN),
            )
        }

        /** Strict decode from text (exactly one JSON object, depth-capped). */
        public fun parse(text: String): Rules = fromJson(StrictObj.parseObject(text, "rules"))
    }
}

/**
 * A child's request (§4.7), the ONLY child-originated data. [pkg] for APP, [style] for LOOK,
 * [note] required for NEW_LOOK; [wantMin] ∈ {15, 30, 60} and only for APP; [at] = trusted time
 * rounded to the minute. No "reason" field: a request never says whether a timer ran out.
 */
public data class ChildRequest(
    val id: String,
    val kind: RequestKind,
    val pkg: String? = null,
    val style: String? = null,
    val wantMin: Int? = null,
    val note: String? = null,
    val at: Long,
) {
    init {
        if (!RuleIds.isRequestId(id)) bad("request id invalid")
        when (kind) {
            RequestKind.APP -> if (pkg == null || style != null) bad("APP request needs pkg and no style")
            RequestKind.LOOK -> if (style == null || pkg != null) bad("LOOK request needs style and no pkg")
            RequestKind.NEW_LOOK -> if (note == null || pkg != null || style != null) bad("NEW_LOOK request needs a note only")
        }
        if (pkg != null) checkPkgs(listOf(pkg), 1, "request")
        if (style != null && !RuleIds.isStyle(style)) bad("request style invalid")
        if (wantMin != null && (kind != RequestKind.APP || wantMin !in RulesLimits.WANT_MIN)) bad("request wantMin invalid")
        checkText(note, RulesLimits.MAX_NOTE_LEN, "request note")
        if (at < 0 || at % 60_000L != 0L) bad("request at must be a whole minute")
    }

    public fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind.name)
        .also { o ->
            pkg?.let { o.put("pkg", it) }; style?.let { o.put("style", it) }
            wantMin?.let { o.put("wantMin", it) }; note?.let { o.put("note", it) }
        }
        .put("at", at)

    public companion object {
        public fun fromJson(o: JSONObject): ChildRequest {
            val r = StrictObj(o, "request")
            r.onlyKeys(setOf("id", "kind", "at"), setOf("pkg", "style", "wantMin", "note"))
            return ChildRequest(
                id = r.string("id", 16),
                kind = r.enumOf("kind", { RequestKind.fromWire(it) }),
                pkg = r.optString("pkg", Limits.MAX_PKG_LEN),
                style = r.optString("style", RulesLimits.MAX_STYLE_LEN),
                wantMin = r.optInt("wantMin", 1..60),
                note = r.optString("note", RulesLimits.MAX_NOTE_LEN),
                at = r.long("at"),
            )
        }
    }
}
