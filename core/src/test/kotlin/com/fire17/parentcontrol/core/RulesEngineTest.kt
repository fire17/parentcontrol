package com.fire17.parentcontrol.core

import com.fire17.parentcontrol.core.Fam.CALC
import com.fire17.parentcontrol.core.Fam.FRI
import com.fire17.parentcontrol.core.Fam.GAMEX
import com.fire17.parentcontrol.core.Fam.MON
import com.fire17.parentcontrol.core.Fam.SETTINGS
import com.fire17.parentcontrol.core.Fam.STORE
import com.fire17.parentcontrol.core.Fam.THU
import com.fire17.parentcontrol.core.Fam.TIKTOK
import com.fire17.parentcontrol.core.Fam.TUE
import com.fire17.parentcontrol.core.Fam.WA
import com.fire17.parentcontrol.core.Fam.YT
import com.fire17.parentcontrol.core.Fam.at
import com.fire17.parentcontrol.core.Fam.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class RulesEngineTest {
    private val engine = RulesEngine()
    private val WED = "2027-01-06"

    private fun d(r: Rules, pkg: String, wall: Long, usage: Usage? = null, override: Mode? = null, ok: Boolean = true, call: Boolean = false): Verdict =
        engine.decide(r, pkg, TrustedTime(wall, ok), usage, override, Fam.device, call)

    private fun blocked(v: Verdict, reason: String, until: Long?, layer: Layer) {
        assertFalse("expected BLOCKED: $v", v.allowed)
        assertEquals(reason, v.reason)
        assertEquals(until, v.until)
        assertEquals(layer, v.layer)
    }

    private fun allowed(v: Verdict, layer: Layer, counted: Boolean = false, until: Long? = null) {
        assertTrue("expected ALLOWED: $v", v.allowed)
        assertEquals(layer, v.layer)
        assertEquals(counted, v.counted)
        assertEquals(until, v.until)
    }

    // ---- E1. A timer runs out mid-use ----

    @Test fun e1TimerRunsOut() {
        val r = Fam.rules()
        val started = at(TUE, "06:00")
        allowed(d(r, YT, at(TUE, "16:20"), Usage(started, min(40), min(600))), Layer.BASE, counted = true)
        allowed(d(r, YT, at(TUE, "16:24"), Usage(started, min(44), min(604))), Layer.BASE, counted = true)
        val up = d(r, YT, at(TUE, "16:25"), Usage(started, min(45), min(605)))
        blocked(up, Verdict.TIME_UP, at(WED, "06:00"), Layer.TIMER)
        assertEquals(Tap.ASK, up.tap)
        // Wed 06:00 crosses resetAt → new period. (Spec says "open again" at 06:00, but "שינה"
        // runs to 07:00 every day, so at 06:00 the weekly layer still locks it; open from 07:00.)
        blocked(d(r, YT, at(WED, "06:00"), Usage(started, min(45), min(1440))), "שינה", at(WED, "07:00"), Layer.WEEKLY)
        allowed(d(r, YT, at(WED, "07:00"), Usage(started, min(45), min(1500))), Layer.BASE, counted = true)
        assertEquals(0L, engine.usedInPeriod(r, r.base.card(YT)!!, YT, TrustedTime(at(WED, "06:00")), Usage(started, min(45), 0)))
        // A new ledger period (started 06:00 Wed) keeps its count.
        assertEquals(min(5), engine.usedInPeriod(r, r.base.card(YT)!!, YT, TrustedTime(at(WED, "07:10")), Usage(at(WED, "06:00"), min(5), 0)))
    }

    @Test fun manualResetStartsNewPeriodAndTimerWithoutResetAtNeverAutoResets() {
        val noAuto = Fam.base.copy(apps = Fam.base.apps.map { if (it.pkg == YT) it.copy(resetAt = null) else it })
        val r = Fam.rules().copy(base = noAuto)
        val u = Usage(at(MON, "16:00"), min(45), min(2000))
        blocked(d(r, YT, at(TUE, "16:30"), u), Verdict.TIME_UP, null, Layer.TIMER) // until = "when a parent resets"
        val reset = r.copy(resets = listOf(TimerReset(YT, at(TUE, "16:31"))))
        allowed(d(reset, YT, at(TUE, "16:32"), u), Layer.BASE, counted = true)
    }

    // ---- E2. A tightening one-time change over a loosening schedule ----

    @Test fun e2DinnerOverFreeFriday() {
        val r0 = Fam.rules()
        allowed(d(r0, GAMEX, at(FRI, "17:10")), Layer.WEEKLY, until = at(FRI, "18:00"))
        val dinner = Fam.once("dinner", "ארוחת ערב", Change(others = Access.LOCKED), until = at(FRI, "17:45"), createdAt = at(FRI, "17:10"))
            .arrive(at(FRI, "17:11"))!!
        val r = Fam.rules(once = listOf(dinner))
        blocked(d(r, GAMEX, at(FRI, "17:11")), "ארוחת ערב", at(FRI, "17:45"), Layer.ONCE)
        blocked(d(r, WA, at(FRI, "17:30")), "ארוחת ערב", at(FRI, "17:45"), Layer.ONCE)
        assertTrue(engine.mayCall(r, "052-765-4321", TrustedTime(at(FRI, "17:30")), null))
        assertTrue(engine.mayCall(r, "101", TrustedTime(at(FRI, "17:30")), null))
        allowed(d(r, Fam.DIALER, at(FRI, "17:30")), Layer.ALWAYS)
        // 17:45 the Once ends → "שישי חופשי" again; YouTube's timer counts (a weekly window never pauses timers).
        allowed(d(r, GAMEX, at(FRI, "17:45")), Layer.WEEKLY, until = at(FRI, "18:00"))
        val yt = d(r, YT, at(FRI, "17:45"), Usage(at(FRI, "07:00"), min(10), min(600)))
        assertTrue(yt.allowed); assertTrue(yt.counted)
        blocked(d(r, GAMEX, at(FRI, "18:00")), Verdict.LOCKED, null, Layer.BASE)
    }

    // ---- E3. A request approved for 30 minutes ----

    @Test fun e3RequestApproved() {
        blocked(d(Fam.rules(), TIKTOK, at(TUE, "16:42")), Verdict.LOCKED, null, Layer.BASE)
        val yes = Fam.once("ans1", "אבא אישר: טיקטוק", Change(apps = listOf(AppAccess(TIKTOK, Access.OPEN))), forMin = 30, createdAt = at(TUE, "16:50"))
            .arrive(at(TUE, "16:51"))!!
        assertEquals(at(TUE, "16:51"), yes.from); assertEquals(at(TUE, "17:21"), yes.until)
        val r = Fam.rules(once = listOf(yes))
        allowed(d(r, TIKTOK, at(TUE, "16:51")), Layer.ONCE, counted = false, until = at(TUE, "17:21"))
        allowed(d(r, TIKTOK, at(TUE, "17:20")), Layer.ONCE, counted = false, until = at(TUE, "17:21"))
        blocked(d(r, TIKTOK, at(TUE, "17:21")), Verdict.LOCKED, null, Layer.BASE)
    }

    @Test fun e3MoreYouTubeAfterTimerRanOutIgnoresTimer() {
        val more = Fam.once("ans2", "עוד יוטיוב", Change(apps = listOf(AppAccess(YT, Access.OPEN))), forMin = 30, createdAt = at(TUE, "16:30"))
            .arrive(at(TUE, "16:31"))!!
        val r = Fam.rules(once = listOf(more))
        val used = Usage(at(TUE, "06:00"), min(45), min(600))
        allowed(d(r, YT, at(TUE, "16:40"), used), Layer.ONCE, counted = false, until = at(TUE, "17:01"))
        blocked(d(r, YT, at(TUE, "17:01"), used), Verdict.TIME_UP, at(WED, "06:00"), Layer.TIMER)
    }

    // ---- E4. The clock moved back (engine side; TrustClockTest covers the clock) ----

    @Test fun e4SleepHoldsAtTrustedTimeAndLowConfidenceResetNeeds12h() {
        val r = Fam.rules()
        // Trusted time stays 21:30 whatever the system clock says → still "שינה".
        blocked(d(r, WA, at(MON, "21:30"), ok = false), "שינה", at(TUE, "07:00"), Layer.WEEKLY)
        // Low confidence: trusted time crossed 06:00 but real elapsed since the last reset < 12 h → no refill.
        val used = Usage(at(MON, "06:00"), min(45), min(5 * 60))
        blocked(d(r, YT, at(TUE, "07:10"), used, ok = false), Verdict.TIME_UP, at(WED, "06:00"), Layer.TIMER)
        allowed(d(r, YT, at(TUE, "07:10"), used.copy(realElapsedSinceResetMs = min(12 * 60)), ok = false), Layer.BASE, counted = true)
        allowed(d(r, YT, at(TUE, "07:10"), used, ok = true), Layer.BASE, counted = true)
    }

    // ---- E5. Overlapping weekly windows and midnight ----

    @Test fun e5OverlapAndMidnight() {
        val r = Fam.rules()
        allowed(d(r, CALC, at(TUE, "12:30")), Layer.WEEKLY, until = at(TUE, "13:00"))
        blocked(d(r, GAMEX, at(TUE, "12:30")), "שיעורים", at(TUE, "16:00"), Layer.WEEKLY) // latest end among the locking ones
        blocked(d(r, WA, at(TUE, "12:30")), "בית ספר", at(TUE, "13:00"), Layer.WEEKLY) // stricter wins
        allowed(d(r, WA, at(TUE, "13:30")), Layer.DEFAULT)
        blocked(d(r, GAMEX, at(TUE, "13:30")), "שיעורים", at(TUE, "16:00"), Layer.WEEKLY)
        blocked(d(r, WA, at(FRI, "06:30")), "שינה", at(FRI, "07:00"), Layer.WEEKLY)
    }

    @Test fun midnightWindowBelongsToTheDayItStarts() {
        val thuNight = Weekly("thu", "חמישי", setOf(4), 21 * 60, 7 * 60, Change(others = Access.LOCKED))
        val r = Fam.rules(weekly = listOf(thuNight)).copy(base = Base(Access.OPEN, Calls.ANYONE))
        assertFalse(d(r, WA, at(FRI, "06:30")).allowed) // started Thursday
        assertTrue(d(r, WA, at(FRI, "07:00")).allowed)
        assertTrue(d(r, WA, at(THU, "06:30")).allowed) // would belong to Wednesday: not in days
        assertFalse(d(r, WA, at(THU, "23:59")).allowed)
        assertTrue(d(r, WA, at(THU, "20:59")).allowed)
        // to == from: a full 24 h starting on its day
        val all = Weekly("all", "יום", setOf(1), 600, 600, Change(others = Access.LOCKED))
        val r2 = Fam.rules(weekly = listOf(all)).copy(base = Base(Access.OPEN, Calls.ANYONE))
        assertFalse(d(r2, WA, at("2027-01-05", "09:59")).allowed)
        assertTrue(d(r2, WA, at("2027-01-05", "10:00")).allowed)
    }

    @Test fun overlappingWeeklyOpenAndLockStricterWins() {
        val open = Weekly("a", "פתוח", setOf(2), 600, 720, Change(apps = listOf(AppAccess(TIKTOK, Access.OPEN))))
        val lock = Weekly("b", "נעול", setOf(2), 660, 690, Change(apps = listOf(AppAccess(TIKTOK, Access.LOCKED))))
        val r = Fam.rules(weekly = listOf(open, lock))
        assertTrue(d(r, TIKTOK, at(TUE, "10:30")).allowed)
        blocked(d(r, TIKTOK, at(TUE, "11:15")), "נעול", at(TUE, "11:30"), Layer.WEEKLY)
    }

    // ---- DST in Asia/Jerusalem ----

    @Test fun dstSpring20270326() {
        val z = Fam.zone
        val day = LocalDate.parse("2027-03-26") // Friday: 02:00 → 03:00
        val gapStart = Instant.parse("2027-03-26T00:00:00Z").toEpochMilli() // 03:00 IDT, first instant after the gap
        assertEquals(gapStart, ZoneTime.instant(day, 2 * 60 + 30, z))
        // A reset inside the gap fires at the first instant after it.
        assertEquals(gapStart, ZoneTime.nextAfter(gapStart - min(45), 2 * 60 + 30, z))
        // A window inside the gap does not occur that day.
        val inGap = Weekly("gap", "חור", setOf(5), 2 * 60 + 10, 2 * 60 + 50, Change(others = Access.LOCKED))
        val r = Fam.rules(weekly = listOf(inGap)).copy(base = Base(Access.OPEN, Calls.ANYONE))
        for (t in listOf(gapStart - 1, gapStart, gapStart + min(30))) assertTrue(d(r, WA, t).allowed)
        assertFalse(d(r, WA, at("2027-04-02", "02:30")).allowed) // occurs the next Friday
        // "שינה" Thu 21:00 IST → Fri 07:00 IDT (10 local hours, 9 real).
        val f = Fam.rules()
        blocked(d(f, WA, at("2027-03-26", "06:59")), "שינה", at("2027-03-26", "07:00"), Layer.WEEKLY)
        assertTrue(d(f, WA, at("2027-03-26", "07:00")).allowed)
        assertEquals(9 * 3_600_000L, at("2027-03-26", "07:00") - at("2027-03-25", "21:00"))
    }

    @Test fun dstAutumn20271031() {
        val z = Fam.zone
        val day = LocalDate.parse("2027-10-31") // Sunday: 02:00 → 01:00, 01:00–02:00 happens twice
        val first130 = Instant.parse("2027-10-30T22:30:00Z").toEpochMilli() // 01:30 +03:00 (earlier offset)
        assertEquals(first130, ZoneTime.instant(day, 90, z))
        val w = Weekly("rep", "חוזר", setOf(7), 90, 105, Change(others = Access.LOCKED))
        val r = Fam.rules(weekly = listOf(w)).copy(base = Base(Access.OPEN, Calls.ANYONE))
        blocked(d(r, WA, first130 + min(5)), "חוזר", first130 + min(15), Layer.WEEKLY)
        assertTrue(d(r, WA, first130 + min(65)).allowed) // the repeated 01:35 (+02:00) does not count again
        // A daily reset at 01:30 fires once, at the earlier instant.
        assertEquals(first130, ZoneTime.nextAfter(first130 - 1, 90, z))
        assertEquals(Instant.parse("2027-10-31T23:30:00Z").toEpochMilli(), ZoneTime.nextAfter(first130, 90, z))
        // "שינה" Sat 21:00 IDT → Sun 07:00 IST (11 real hours).
        val f = Fam.rules()
        assertFalse(d(f, WA, at("2027-10-31", "06:59")).allowed)
        assertTrue(d(f, WA, at("2027-10-31", "07:00")).allowed)
        assertEquals(11 * 3_600_000L, at("2027-10-31", "07:00") - at("2027-10-30", "21:00"))
    }

    // ---- One-time layer ----

    @Test fun newestOneTimeChangeWins() {
        // §10: Mom approves YouTube at 20:10; Dad's 20:00 lock (queued offline) arrives at 20:30.
        val mom = Fam.once("mom", "אמא אישרה", Change(apps = listOf(AppAccess(YT, Access.OPEN))), forMin = 60, createdAt = at(TUE, "20:10")).arrive(at(TUE, "20:10"))!!
        val dad = Fam.once("dad", "אבא נעל", Change(others = Access.LOCKED), from = at(TUE, "20:00"), createdAt = at(TUE, "20:00")).arrive(at(TUE, "20:30"))!!
        val r = Fam.rules(once = listOf(mom, dad), weekly = emptyList())
        allowed(d(r, YT, at(TUE, "20:31")), Layer.ONCE, until = at(TUE, "21:10"))
        blocked(d(r, WA, at(TUE, "20:31")), "אבא נעל", null, Layer.ONCE)
        // Equal createdAt → later arrival (position) wins.
        val a = Fam.once("a", "א", Change(apps = listOf(AppAccess(WA, Access.LOCKED))), from = 0, createdAt = 5)
        val b = Fam.once("b", "ב", Change(apps = listOf(AppAccess(WA, Access.OPEN))), from = 0, createdAt = 5)
        assertTrue(d(Fam.rules(once = listOf(a, b)), WA, at(TUE, "10:00")).allowed)
        assertFalse(d(Fam.rules(once = listOf(b, a)), WA, at(TUE, "10:00")).allowed)
        // A Once without an opinion about the app leaves it to lower layers.
        val other = Fam.once("o", "ס", Change(apps = listOf(AppAccess(GAMEX, Access.LOCKED))), from = 0, createdAt = 9)
        blocked(d(Fam.rules(once = listOf(other)), WA, at(TUE, "12:30")), "בית ספר", at(TUE, "13:00"), Layer.WEEKLY)
        // Not yet started.
        val later = Fam.once("l", "אח״כ", Change(others = Access.LOCKED), from = at(TUE, "15:00"), createdAt = 0)
        assertTrue(d(Fam.rules(once = listOf(later)), WA, at(TUE, "14:59")).allowed)
    }

    @Test fun freeHourDoesNotOpenProtectedOrStopTimers() {
        val free = Fam.once("free", "שעה חופשית", Change(others = Access.OPEN), forMin = 60, createdAt = at(TUE, "16:00")).arrive(at(TUE, "16:00"))!!
        val r = Fam.rules(once = listOf(free))
        allowed(d(r, GAMEX, at(TUE, "16:10")), Layer.ONCE, until = at(TUE, "17:00"))
        blocked(d(r, SETTINGS, at(TUE, "16:10")), Verdict.LOCKED, null, Layer.BASE)
        assertFalse(d(r, STORE, at(TUE, "16:10")).allowed)
        blocked(d(r, YT, at(TUE, "16:10"), Usage(at(TUE, "06:00"), min(45), min(600))), Verdict.TIME_UP, at(WED, "06:00"), Layer.TIMER)
        val v = d(r, YT, at(TUE, "16:10"), Usage(at(TUE, "06:00"), min(10), min(600)))
        assertTrue(v.allowed); assertTrue(v.counted)
        // Naming Settings opens it.
        val named = Fam.once("s", "הגדרות", Change(apps = listOf(AppAccess(SETTINGS, Access.OPEN))), forMin = 10, createdAt = 0).arrive(at(TUE, "16:00"))!!
        assertTrue(d(Fam.rules(once = listOf(named)), SETTINGS, at(TUE, "16:05")).allowed)
        // A weekly `others OPEN` never opens it either.
        assertFalse(d(Fam.rules(), SETTINGS, at(FRI, "15:00")).allowed)
        assertTrue(d(Fam.rules(), GAMEX, at(FRI, "15:00")).allowed)
    }

    @Test fun protectedOpenWhenNothingIsRestricted() {
        val open = Rules(1, 1, "", 0, base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard(WA, Access.OPEN))))
        assertTrue(d(open, SETTINGS, 0).allowed)
        assertTrue(engine.restrictsNothing(open, 0))
        val timed = open.copy(base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard(YT, Access.OPEN, minutes = 30))))
        assertFalse(d(timed, SETTINGS, 0).allowed)
        val locking = open.copy(weekly = listOf(Weekly("w", "w", setOf(1), 0, 1, Change(apps = listOf(AppAccess(GAMEX, Access.LOCKED))))))
        assertFalse(d(locking, SETTINGS, at(TUE, "12:00")).allowed)
        val lockedCard = open.copy(base = Base(Access.OPEN, Calls.ANYONE, listOf(AppCard(GAMEX, Access.LOCKED))))
        assertFalse(d(lockedCard, SETTINGS, 0).allowed)
        // An ended one-time lock does not count.
        val ended = open.copy(once = listOf(Fam.once("x", "x", Change(others = Access.LOCKED), from = 0, until = 10, createdAt = 0)))
        assertTrue(d(ended, SETTINGS, 100).allowed)
    }

    // ---- E6. "Lock everything until we talk", then an emergency ----

    @Test fun e6LockEverythingThenEmergency() {
        val talk = Fam.once("talk", "עד שנדבר", Change(others = Access.LOCKED, calls = Calls.PARENTS), createdAt = at(TUE, "15:00")).arrive(at(TUE, "15:00"))!!
        val r = Fam.rules(once = listOf(talk))
        val t = TrustedTime(at(TUE, "15:30"))
        blocked(d(r, WA, t.wallMs), "עד שנדבר", null, Layer.ONCE)
        blocked(d(r, CALC, t.wallMs), "עד שנדבר", null, Layer.ONCE)
        assertTrue(engine.mayCall(r, "101", t, null))
        assertTrue(engine.mayCall(r, "0527654321", t, null)) // Mom, national format
        assertTrue(engine.mayCall(r, "+972 50-123-4567", t, null)) // Dad
        assertFalse(engine.mayCall(r, "+972541112222", t, null)) // a friend → CallRedirection cancels
        assertFalse(engine.mayCall(r, "*123#", t, null))
        allowed(d(r, Fam.DIALER, t.wallMs), Layer.ALWAYS)
        allowed(d(r, WA, t.wallMs, call = true), Layer.ALWAYS) // a call is ringing / active
        // The PIN on the kid phone (step 1).
        allowed(d(r, WA, t.wallMs, override = Mode.FULL), Layer.OVERRIDE)
        allowed(d(r, WA, t.wallMs, override = Mode.PARTIAL), Layer.OVERRIDE)
        assertFalse(d(r, TIKTOK, t.wallMs, override = Mode.PARTIAL).allowed)
        assertFalse(d(r, WA, t.wallMs, override = Mode.LIMITED).allowed)
        assertTrue(engine.mayCall(r, "+972541112222", t, Mode.FULL))
    }

    @Test fun emergencyAndParentsCallableInEveryState() {
        val t = at(TUE, "22:00")
        val talk = Fam.once("talk", "עד שנדבר", Change(others = Access.LOCKED, calls = Calls.PARENTS), from = 0, createdAt = 0)
        val states = listOf(
            Fam.rules(),
            Fam.rules(once = listOf(talk)),
            Fam.rules().copy(base = Fam.base.copy(calls = Calls.PARENTS)),
            RulesMigration.migrate(Policy.UNPAIRED).copy(contacts = listOf(Fam.mom, Fam.dad)),
            RulesMigration.migrate(Policy(3, Mode.LIMITED, emptyList(), listOf(Fam.mom, Fam.dad), "", 0)),
        )
        for (r in states) for (o in listOf(null, Mode.FULL, Mode.PARTIAL, Mode.LIMITED)) for (ok in listOf(true, false)) {
            for (n in listOf("101", "112", "100", "911", "052-765-4321", "+972501234567")) {
                assertTrue("$n callable", engine.mayCall(r, n, TrustedTime(t, ok), o))
            }
            assertTrue(engine.mayCall(r, "1201", TrustedTime(t, ok), o, extraEmergency = setOf("1201")))
            assertTrue(d(r, Fam.DIALER, t, override = o, ok = ok).allowed)
            assertTrue(d(r, "com.android.phone", t, override = o, ok = ok).allowed)
            assertTrue(d(r, "com.android.emergency", t, override = o, ok = ok).allowed)
        }
        // Weekly "שינה" sets calls PARENTS.
        assertFalse(engine.mayCall(Fam.rules(), "+972541112222", TrustedTime(t), null))
        assertTrue(engine.mayCall(Fam.rules(), "+972541112222", TrustedTime(at(TUE, "20:00")), null))
    }

    // ---- Display ----

    @Test fun displayRules() {
        val cards = Fam.base.apps + listOf(
            AppCard(GAMEX, Access.LOCKED, Show.ALWAYS, Tap.NOTHING, "לא עכשיו"),
            AppCard("com.hidden.cam", Access.OPEN, Show.NEVER),
        )
        val r = Fam.rules().copy(base = Fam.base.copy(apps = cards), msg = "ברירת מחדל")
        val t = at(TUE, "14:00")
        val gx = d(r.copy(weekly = emptyList()), GAMEX, t)
        assertFalse(gx.allowed); assertTrue(gx.visible); assertEquals(Tap.NOTHING, gx.tap); assertEquals("לא עכשיו", gx.msg)
        val tk = d(r, TIKTOK, t)
        assertFalse(tk.visible); assertEquals("ברירת מחדל", tk.msg)
        val cam = d(r, "com.hidden.cam", t)
        assertTrue(cam.allowed); assertFalse(cam.visible)
        assertTrue(d(r, WA, t).visible)
        val lockOnly = r.copy(enforce = Enforce.LOCK_ONLY, weekly = emptyList())
        val gx2 = d(lockOnly, GAMEX, t)
        assertEquals(Tap.MESSAGE, gx2.tap); assertTrue(gx2.visible)
        assertTrue(d(lockOnly, "com.hidden.cam", t).visible)
    }

    @Test fun lookIsNeverAnInputAndNeverChangesAbilities() {
        val all = RulesEngine::class.java.methods.filter { it.name == "decide" || it.name == "mayCall" || it.name == "callsInForce" }
        assertTrue(all.isNotEmpty())
        all.forEach { m -> assertTrue(m.parameterTypes.none { it == Look::class.java }) }
        val r = Fam.rules()
        val r2 = r.copy(look = Look("galaxy-like", childMayChoose = true, childMayAsk = true))
        for (pkg in listOf(WA, YT, TIKTOK, GAMEX, SETTINGS)) for (hhmm in listOf("10:00", "12:30", "16:20", "22:00")) {
            assertEquals(d(r, pkg, at(TUE, hhmm)), d(r2, pkg, at(TUE, hhmm)))
        }
    }

    @Test fun nothingInRulesCarriesUsage() {
        val names = listOf(Rules::class.java, Base::class.java, AppCard::class.java, Change::class.java, Weekly::class.java, Once::class.java, TimerReset::class.java, ChildRequest::class.java)
            .flatMap { c -> c.declaredFields.map { it.name.lowercase() } }
        assertTrue(names.none { "used" in it || "usage" in it || "elapsed" in it })
        assertNull(Usage::class.java.methods.firstOrNull { it.name == "toJson" })
    }
}
