package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.Privacy
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.TimerReset
import com.fire17.parentcontrol.core.TrustedTime
import com.fire17.parentcontrol.core.Usage
import com.fire17.parentcontrol.core.Weekly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** Slice 2: the ledger, time's up, the block card's words, warnings, and that usage never leaves the phone. */
class TimerTest {
    private val zone = ZoneId.of("Asia/Jerusalem")
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private val mono = MonoTime(1_000_000L, 3)
    private val d = KidDecision()
    private val YT = "com.google.android.youtube"
    private val GAME = "com.example.game"
    private val mom = Contact("אמא", "052-765-4321")

    private fun at(s: String): Long = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private fun min(n: Int) = n * 60_000L

    /** Normal day: others LOCKED; YouTube OPEN with 45 min a day, reset 06:00; a game with 30 min and no automatic reset. */
    private fun rules(once: List<Once> = emptyList(), weekly: List<Weekly> = emptyList(), resets: List<TimerReset> = emptyList()) = Rules(
        rev = 3, baseRev = 3, setBy = PARENT_A, ts = 1, contacts = listOf(mom),
        base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(YT, Access.OPEN, minutes = 45, resetAt = 6 * 60), AppCard(GAME, Access.OPEN, minutes = 30))),
        weekly = weekly, once = once, resets = resets,
    )

    private fun view(r: Rules, t: Long, ledger: Ledger, ok: Boolean = true, o: LocalOverride? = null) =
        d.view(DecisionInput(r, { null }, { policy(Mode.LIMITED) }, null, false, o, mono, always, prot, TrustedTime(t, ok), { ledger.usage(it) }))

    /** Drives the ledger the way GuardService does: one tick per second with [fg] in front. */
    private fun use(ledger: Ledger, r: Rules, from: Long, seconds: Int, fg: String?, ok: Boolean = true, screenOn: Boolean = true, call: Boolean = false) {
        for (i in 0 until seconds) {
            val v = view(r, from + i * 1_000L, ledger, ok)
            val counting = fg?.takeIf { screenOn && !call && v.app(it).counted }
            ledger.tick(1_000L, if (counting != null) 1_000L else 0L, counting, from + i * 1_000L, v.timedApps()) { p, u -> v.periodEnded(p, u) }
        }
    }

    @Test fun timesUpBlocksWithTheNextResetThenAResetOpensAgain() {
        val r = rules()
        val l = Ledger()
        val t0 = at("2027-01-05T16:00")
        use(l, r, t0, 44 * 60, YT)
        val v1 = view(r, t0 + min(44), l)
        assertTrue(v1.app(YT).allowed)
        assertEquals(60_000L, v1.app(YT).leftMs)
        use(l, r, t0 + min(44), 60, YT)
        val blocked = view(r, t0 + min(45), l).app(YT)
        assertFalse(blocked.allowed)
        assertEquals(Why.TIME_UP, blocked.why)
        assertEquals(at("2027-01-06T06:00"), blocked.until)
        // Still blocked at 05:59 the next day; the next tick after 06:00 starts a new period from 0.
        assertFalse(view(r, at("2027-01-06T05:59"), l).app(YT).allowed)
        use(l, r, at("2027-01-06T06:00"), 1, null)
        assertEquals(0L, l.usage(YT)!!.usedMs)
        assertTrue(view(r, at("2027-01-06T06:01"), l).app(YT).allowed)
    }

    @Test fun noAutomaticResetMeansUntilAParentResets() {
        val l = Ledger()
        val t0 = at("2027-01-05T10:00")
        use(l, rules(), t0, 30 * 60, GAME)
        val v = view(rules(), t0 + min(30), l).app(GAME)
        assertEquals(Why.TIME_UP, v.why)
        assertNull(v.until)
        assertFalse(view(rules(), at("2027-01-09T10:00"), l).app(GAME).allowed) // days later: still used up
        // A parent's reset (act reset_timer) after the period started → open, and the ledger restarts.
        val reset = rules(resets = listOf(TimerReset(GAME, t0 + min(31))))
        assertTrue(view(reset, t0 + min(32), l).app(GAME).allowed)
        use(l, reset, t0 + min(32), 1, null)
        assertEquals(0L, l.usage(GAME)!!.usedMs)
    }

    @Test fun countsOnlyTheTimedAppInFrontScreenOnNoCall() {
        val l = Ledger()
        val t0 = at("2027-01-05T10:00")
        use(l, rules(), t0, 60, "com.whatsapp")
        assertNull(l.usage("com.whatsapp")) // not timed: never in the ledger
        use(l, rules(), t0, 60, YT, screenOn = false)
        use(l, rules(), t0, 60, YT, call = true)
        assertEquals(null, l.usage(YT)?.usedMs?.takeIf { it > 0 })
        use(l, rules(), t0, 10, YT)
        assertEquals(10_000L, l.usage(YT)!!.usedMs)
        // A PIN override: the app opens without its timer, and its time does not count.
        val full = LocalOverride.start(Mode.FULL, 60, mono, 3)
        assertFalse(view(rules(), t0, l, o = full).app(YT).counted)
    }

    @Test fun aOnceThatNamesTheAppIgnoresTheTimerAndDoesNotCount() {
        val l = Ledger()
        val t0 = at("2027-01-05T16:00")
        use(l, rules(), t0, 45 * 60, YT)
        val more = Once("more30", "אבא אישר", t0 + min(46), t0 + min(76), null, t0 + min(46), "", Change(apps = listOf(AppAccess(YT, Access.OPEN))))
        val r = rules(once = listOf(more))
        val v = view(r, t0 + min(50), l).app(YT)
        assertTrue(v.allowed)
        assertFalse(v.counted)
        use(l, r, t0 + min(50), 60, YT)
        assertEquals(min(45), l.usage(YT)!!.usedMs)
    }

    @Test fun windowsChangeWithTrustedTimeAloneAndTheCardNamesThem() {
        val sleep = Weekly("sleep", "שינה", (1..7).toSet(), 21 * 60, 7 * 60, Change(others = Access.LOCKED, calls = Calls.PARENTS))
        val r = rules(weekly = listOf(sleep))
        val l = Ledger()
        assertTrue(view(r, at("2027-01-05T20:59"), l).app(YT).allowed)
        val night = view(r, at("2027-01-05T21:00"), l).app(YT)
        assertFalse(night.allowed)
        assertEquals(BlockReason.Text(BlockReason.Kind.WINDOW_UNTIL, "שינה", "07:00"), BlockReason.of(night, zone, at("2027-01-05T21:00")).text())
        assertFalse(view(r, at("2027-01-05T21:00"), l).mayCall("0541112222", false))
        assertTrue(view(r, at("2027-01-05T21:00"), l).mayCall("101", false))
        assertTrue(view(r, at("2027-01-05T21:00"), l).mayCall("+972527654321", false))
    }

    // ---- a wrong or moved clock may delay, never refill a timer or end a lock early ----------------

    @Test fun clockMovedForwardAtLowConfidenceDoesNotRefillWithin12h() {
        val l = Ledger()
        val t0 = at("2027-01-05T16:00")
        use(l, rules(), t0, 45 * 60, YT)
        // After a reboot without an anchor (ok=false) "trusted" time is a floor + uptime. Even if it
        // somehow read past 06:00, a reset at low confidence needs 12 h of REAL elapsed time.
        val late = at("2027-01-06T06:30")
        assertFalse(view(rules(), late, l, ok = false).app(YT).allowed)
        use(l, rules(), late, 1, null, ok = false)
        assertEquals(min(45), l.usage(YT)!!.usedMs)
    }

    @Test fun clockMovedBackDoesNotEndALockEarlyOrRefill() {
        val kv = FileKv(tempDir())
        var r = com.fire17.parentcontrol.core.ClockReading(1_000, 4, at("2027-01-05T21:30"), false)
        val keeper = TrustKeeper(kv, object : ClockPort { override fun reading() = r })
        keeper.anchorParent(at("2027-01-05T21:30"))
        r = com.fire17.parentcontrol.core.ClockReading(61_000, 4, at("2027-01-05T20:00"), false) // child sets 20:00
        val t = keeper.now()
        assertEquals(at("2027-01-05T21:31"), t.wallMs)
        val sleep = Weekly("sleep", "שינה", (1..7).toSet(), 21 * 60, 7 * 60, Change(others = Access.LOCKED))
        assertFalse(view(rules(weekly = listOf(sleep)), t.wallMs, Ledger()).app(YT).allowed)
    }

    @Test fun usageCountsOnTheMonotonicClockOnly() {
        // The ledger adds what the guard's monotonic delta says; a huge delta (frozen loop) is capped.
        val l = Ledger()
        val t0 = at("2027-01-05T10:00")
        val v = view(rules(), t0, l)
        l.tick(3_600_000L, 3_600_000L, YT, t0, v.timedApps()) { p, u -> v.periodEnded(p, u) }
        assertEquals(Ledger.MAX_TICK_MS, l.usage(YT)!!.usedMs)
    }

    @Test fun ledgerDropsAppsWhoseTimerWasRemovedAndKeepsAllWhenRulesUnreadable() {
        val l = Ledger(mapOf(YT to Usage(1, 5, 0), GAME to Usage(1, 5, 0)))
        l.tick(0, 0, null, 2, setOf(YT)) { _, _ -> false }
        assertEquals(setOf(YT), l.snapshot().keys)
        l.tick(0, 0, null, 2, null) { _, _ -> false }
        assertEquals(setOf(YT), l.snapshot().keys)
    }

    @Test fun ledgerStoreRoundTripsAndDropsJunk() {
        val l = Ledger(mapOf(YT to Usage(10, 20, 30)))
        assertEquals(l.snapshot(), Ledger.fromStoreText(l.storeText()))
        assertEquals(emptyMap<String, Usage>(), Ledger.fromStoreText("x|1|2\nbad pkg|1|2|3\na.b|-1|2|3\n"))
        assertEquals(emptyMap<String, Usage>(), Ledger.fromStoreText(null))
    }

    // ---- block card words ------------------------------------------------------------------------

    @Test fun blockCardSaysWhyAndUntilAndNeverTheApp() {
        val now = at("2027-01-05T17:11")
        fun t(v: AppVerdict) = BlockReason.of(v, zone, now).text()
        assertEquals(BlockReason.Text(BlockReason.Kind.WINDOW_UNTIL, "ארוחת ערב", "17:45"), t(AppVerdict(false, Why.WINDOW, at("2027-01-05T17:45"), "ארוחת ערב")))
        assertEquals(BlockReason.Text(BlockReason.Kind.WINDOW, "עד שנדבר"), t(AppVerdict(false, Why.WINDOW, null, "עד שנדבר")))
        assertEquals(BlockReason.Text(BlockReason.Kind.TIME_UP_TOMORROW, time = "06:00"), t(AppVerdict(false, Why.TIME_UP, at("2027-01-06T06:00"))))
        assertEquals(BlockReason.Text(BlockReason.Kind.TIME_UP_TODAY, time = "20:00"), t(AppVerdict(false, Why.TIME_UP, at("2027-01-05T20:00"))))
        assertEquals(BlockReason.Text(BlockReason.Kind.TIME_UP_PARENT), t(AppVerdict(false, Why.TIME_UP, null)))
        assertEquals(BlockReason.Text(BlockReason.Kind.PLAIN), t(AppVerdict(false, Why.LOCKED)))
        // The data that reaches the card has no field for the app. (`msg` = the parent's own text, cards lane.)
        assertEquals(setOf("why", "name", "until", "zone", "at", "msg"), BlockReason::class.java.declaredFields.map { it.name }.filterNot { it.startsWith("$") || it == "Companion" }.toSet())
    }

    @Test fun ruleStringsExistInBothLanguagesWithTheSameKeys() {
        val re = Regex("<string name=\"([a-z0-9_]+)\"")
        val he = re.findAll(File("src/main/res/values/strings_rules.xml").readText()).map { it.groupValues[1] }.toSet()
        val en = re.findAll(File("src/main/res/values-en/strings_rules.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(he, en)
        for (k in BlockReason.Kind.entries) assertTrue(k.name, he.any { it.startsWith("rules_block_") })
        assertTrue(File("src/main/res/values/strings_rules.xml").readText().contains("לא זמין עכשיו"))
    }

    @Test fun blockReasonsSwitchOffShowsTodaysTitleForEveryKind() {
        val all = listOf(
            BlockReason.Text(BlockReason.Kind.PLAIN),
            BlockReason.Text(BlockReason.Kind.WINDOW_UNTIL, "ארוחת ערב", "17:45"),
            BlockReason.Text(BlockReason.Kind.WINDOW, "עד שנדבר"),
            BlockReason.Text(BlockReason.Kind.TIME_UP_TOMORROW, time = "06:00"),
            BlockReason.Text(BlockReason.Kind.TIME_UP_TODAY, time = "20:00"),
            BlockReason.Text(BlockReason.Kind.TIME_UP_PARENT),
        )
        assertEquals(BlockReason.Kind.entries.toSet(), all.map { it.kind }.toSet())
        for (r in all + listOf(null)) assertNull("off $r", RulesDisplay.title(r, blockReasons = false)) // null = the plain blocked_title
        for (r in all) assertEquals("on $r", r, RulesDisplay.title(r, blockReasons = true))
        assertEquals(BlockReason.Text(BlockReason.Kind.PLAIN), RulesDisplay.title(null, blockReasons = true))
    }

    @Test fun displaySwitchesDefaultOnAndOnlyZeroMeansOff() {
        // The owner said yes to both: nothing stored = on.
        assertTrue(RulesDisplay.decode(null))
        for (other in listOf("", "1", "true", " 0", "off")) assertTrue("'$other'", RulesDisplay.decode(other))
        assertFalse(RulesDisplay.decode(RulesDisplay.OFF))
        // Kid.kt stores them under their own keys; turning one off is refused without the parent PIN.
        val kid = File("src/main/java/com/fire17/parentcontrol/kid/Kid.kt").readText()
        assertTrue(kid.contains("KEY_BLOCK_REASONS = \"block_reasons\""))
        assertTrue(kid.contains("KEY_TIMER_WARNINGS = \"timer_warnings\""))
        assertTrue(kid.contains("kv.write(key, if (on) null else RulesDisplay.OFF)"))
        val setter = kid.substringAfter("private fun setSwitch(").substringBefore("kv.write(")
        assertTrue(setter.contains("controlDecision() != ControlAccess.Decision.ALLOW) return false"))
    }

    @Test fun timerWarningsSwitchOffShowsNoWarning() {
        for (due in listOf(5, 1, null)) assertNull("off $due", RulesDisplay.warning(due, timerWarnings = false))
        assertEquals(5, RulesDisplay.warning(5, timerWarnings = true))
        assertEquals(1, RulesDisplay.warning(1, timerWarnings = true))
        assertNull(RulesDisplay.warning(null, timerWarnings = true))
        // The guard shows a warning only through this gate.
        val guard = File("src/main/java/com/fire17/parentcontrol/kid/GuardService.kt").readText()
        assertEquals(1, Regex("warn\\(it\\)").findAll(guard).count())
        assertTrue(guard.contains("RulesDisplay.warning(warnings.check("))
    }

    @Test fun warningsAtFiveAndOneMinuteOncePerPeriod() {
        val w = TimerWarnings()
        assertNull(w.check(YT, 1, min(6)))
        assertEquals(5, w.check(YT, 1, min(5)))
        assertNull(w.check(YT, 1, min(4)))
        assertEquals(1, w.check(YT, 1, min(1)))
        assertNull(w.check(YT, 1, 30_000))
        assertNull(w.check(YT, 1, 0))
        assertEquals(5, w.check(YT, 2, min(3))) // a new period warns again
        assertEquals(1, w.check(GAME, 1, 50_000)) // started inside the last minute: only the 1-minute one
    }

    // ---- privacy: usage never leaves the phone -----------------------------------------------------

    @Test fun ledgerHasNoWireFormAndNeverAppearsInAReply() {
        val usageTypes = listOf(Ledger::class.java, Usage::class.java, TimerWarnings::class.java, BlockReason::class.java)
        for (c in usageTypes) {
            val methods = c.declaredMethods.map { it.name }.toSet()
            for (bad in listOf("toJson", "fromJson", "encode", "toWire", "putInto")) assertFalse("${c.simpleName}.$bad", bad in methods)
        }
        // No reply path mentions usage.
        // The only match allowed is v1's permission boolean "is usage access granted" (health, frozen since 0.1).
        val usageLike = Privacy.REPLY_FIELD_PATHS.filter { p ->
            listOf("used", "usage", "left", "ledger", "elapsed", "blocked", "foreground", "timeUp", "warn", "minutesLeft").any { p.contains(it, ignoreCase = true) }
        }.toSet()
        // opts.timerWarnings is the parents' on/off switch for the heads-up (KidOpts), not whether one was shown.
        assertEquals(setOf("health.usageAccess", "opts.timerWarnings"), usageLike)
        // The kid's code never hands the ledger, usage or the block reason to the session, the transport or a reply.
        val main = File("src/main/java")
        val sources = main.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()
        for (f in sources) {
            val text = f.readText()
            // Files that build replies or frames (GuardService only starts the listener: kid.transport.listen).
            val wire = Regex("Reply\\.|Reply\\(|IrohTransport|KidSession\\(|handleFrame|toJson\\(").containsMatchIn(text)
            if (wire) for (bad in listOf("ledger", "lastBlock", "Usage(", "TimerWarnings", "leftMs"))
                assertFalse("${f.name} mixes the wire with '$bad'", f.name != "Kid.kt" && text.contains(bad))
        }
        // Kid.kt builds the session: the rules device it passes must not reach the ledger.
        val wiring = File(main, "com/fire17/parentcontrol/kid/logic/RulesWiring.kt").readText()
        for (bad in listOf("ledger", "Ledger", "Usage", "lastBlock")) assertFalse("RulesWiring.kt: $bad", wiring.contains(bad))
        val kid = File(main, "com/fire17/parentcontrol/kid/Kid.kt").readText()
        val sessionLine = kid.lines().first { it.contains("KidSession(") }
        assertFalse(sessionLine, sessionLine.contains("ledger") || sessionLine.contains("usage"))
    }
}
