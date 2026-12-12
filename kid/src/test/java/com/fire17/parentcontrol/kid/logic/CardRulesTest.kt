package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Enforce
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.Show
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.core.TrustedTime
import com.fire17.parentcontrol.core.Usage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The per-app choices on the kid (CardRules.kt): what is shown, what a tap does, the parent's text. */
class CardRulesTest {
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private val mono = MonoTime(1_000_000L, 3)
    private val T = 1_800_000_000_000L
    private val d = KidDecision()
    private val GAME = "com.example.game"
    private val MATH = "com.example.math"

    private fun rules(base: Base, enforce: Enforce = Enforce.LAUNCHER, msg: String? = null, ask: Boolean = true) =
        Rules(rev = 9, baseRev = 9, setBy = PARENT_A, ts = 1, enforce = enforce, base = base, look = Look(childMayAsk = ask), msg = msg)

    private fun view(r: Rules, usage: (String) -> Usage? = { null }, o: LocalOverride? = null) =
        d.view(DecisionInput(r, { null }, { policy(Mode.LIMITED) }, null, false, o, mono, always, prot, TrustedTime(T), usage))

    private fun card(access: Access, show: Show = Show.WHEN_OPEN, tap: Tap = Tap.ASK, msg: String? = null, minutes: Int? = null) =
        AppCard(GAME, access, show, tap, msg, minutes, if (minutes != null) 0 else null)

    /** A timed app whose time ran out (locked by the timer: "an app with a daily time becomes locked"). */
    private val spent: (String) -> Usage? = { p -> if (p == GAME) Usage(T - 60_000, 31 * 60_000L, 60_000) else null }

    // ---- the safety table: a locked app NEVER opens, in every combination ------------------------

    @Test fun lockedStaysLockedInEveryCombination() {
        for (enforce in Enforce.entries) for (show in Show.entries) for (tap in Tap.entries) for (msg in listOf(null, "אחרי שיעורי הבית")) {
            val name = "$enforce $show $tap msg=${msg != null}"
            // locked by its card
            val locked = view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, show, tap, msg))), enforce)).app(GAME)
            assertFalse("$name locked", locked.allowed)
            // locked because its daily time is up
            val timed = view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.OPEN, show, tap, msg, minutes = 30))), enforce), spent).app(GAME)
            assertFalse("$name time up", timed.allowed)
            for (v in listOf(locked, timed)) {
                assertFalse("$name never visible as open", v.visible)
                // shown dimmed only for ALWAYS on our launcher; lock-only ignores show
                assertEquals("$name dimmed", show == Show.ALWAYS && enforce == Enforce.LAUNCHER, v.dimmed)
                assertEquals("$name on grid", v.dimmed, CardRules.onGrid(v))
                // a tap never launches a locked app
                assertTrue("$name tap", CardRules.tap(v) != CardRules.TapAction.LAUNCH || !v.dimmed)
                if (v.dimmed) assertEquals("$name tap action", if (tap == Tap.NOTHING) CardRules.TapAction.NOTHING else CardRules.TapAction.CARD, CardRules.tap(v))
                // lock-only: NOTHING becomes MESSAGE (§8)
                assertEquals("$name tap resolved", if (enforce == Enforce.LOCK_ONLY && tap == Tap.NOTHING) Tap.MESSAGE else tap, v.tap)
                assertEquals("$name msg", msg, v.msg)
            }
            // the guard's question is unchanged: still blocked
            assertFalse(name, view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, show, tap, msg))), enforce)).allowed(GAME))
        }
    }

    @Test fun openAppsFollowShow() {
        for (enforce in Enforce.entries) for (show in Show.entries) for (tap in Tap.entries) {
            val v = view(rules(Base(Access.LOCKED, Calls.ANYONE, listOf(card(Access.OPEN, show, tap))), enforce)).app(GAME)
            assertTrue(v.allowed)
            assertFalse(v.dimmed)
            // NEVER hides an open app from our grid (and our switcher, which asks allowed && visible)
            assertEquals("$enforce $show", enforce == Enforce.LOCK_ONLY || show != Show.NEVER, v.visible)
            assertEquals(CardRules.TapAction.LAUNCH, CardRules.tap(v))
        }
    }

    // ---- defaults must not move ------------------------------------------------------------------

    @Test fun defaultsLookAndActAsBefore() {
        val r = rules(Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(MATH, Access.OPEN), AppCard(GAME, Access.LOCKED))))
        val v = view(r)
        val m = v.app(MATH)
        val g = v.app(GAME)
        assertTrue(m.visible); assertFalse(m.dimmed); assertEquals(Tap.ASK, m.tap); assertNull(m.msg)
        assertFalse(g.visible); assertFalse(g.dimmed); assertEquals(Tap.ASK, g.tap); assertNull(g.msg)
        assertFalse(CardRules.onGrid(g))
        // a tap on any icon launches as before (the guard decides, as in 0.8.2)
        assertEquals(CardRules.TapAction.LAUNCH, CardRules.tap(m))
        assertEquals(CardRules.TapAction.LAUNCH, CardRules.tap(g))
        // the grid is exactly HomeGrid.visible, none dimmed
        val installed = listOf(OWN, MATH, GAME, "com.other")
        assertEquals(HomeGrid.visible(v, OWN, installed) { it }, CardRules.grid(v, OWN, installed) { it }.map { it.app })
        assertTrue(CardRules.grid(v, OWN, installed) { it }.none { it.dimmed || it.inert })
        // the block card says nothing extra
        assertNull(BlockReason.of(g, null, T).msg)
    }

    @Test fun gridKeepsOrderAndAddsDimmed() {
        val r = rules(Base(Access.LOCKED, Calls.ANYONE, listOf(
            AppCard(MATH, Access.OPEN),
            AppCard(GAME, Access.LOCKED, Show.ALWAYS, Tap.NOTHING),
            AppCard("com.example.hidden", Access.OPEN, Show.NEVER),
        )))
        val g = CardRules.grid(view(r), OWN, listOf(GAME, OWN, "com.example.hidden", MATH, "com.other")) { it }
        assertEquals(listOf(GAME, MATH), g.map { it.app })
        assertTrue(g[0].dimmed && g[0].inert)
        assertFalse(g[1].dimmed || g[1].inert)
    }

    // ---- the parent's text ----------------------------------------------------------------------

    @Test fun messageCardFirstThenGeneral() {
        val withCard = rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, msg = "אחרי שיעורי הבית"))), msg = "נדבר בערב")
        assertEquals("אחרי שיעורי הבית", BlockReason.of(view(withCard).app(GAME), null, T).msg)
        val general = rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED))), msg = "נדבר בערב")
        assertEquals("נדבר בערב", BlockReason.of(view(general).app(GAME), null, T).msg)
        assertEquals(BlockReason.Kind.PLAIN, BlockReason.of(view(general).app(GAME), null, T).text().kind) // reason line unchanged
    }

    /**
     * The guard's own path (GuardService: BlockReason.of(view.app(fg), ...)) for an app opened any other way
     * (a notification, another app): NOT dimmed, the message still reaches the card.
     */
    @Test fun messageOnOrdinaryGuardBlock() {
        // locked by its card, default show (not on the grid at all): the card's text
        val locked = view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, msg = "אחרי שיעורי הבית"))))).app(GAME)
        assertFalse(locked.allowed); assertFalse(locked.dimmed)
        assertEquals("אחרי שיעורי הבית", BlockReason.of(locked, null, T).msg)
        // its timer ran out
        val timed = view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.OPEN, msg = "מחר עוד חצי שעה", minutes = 30)))), spent).app(GAME)
        assertFalse(timed.allowed); assertEquals(Why.TIME_UP, timed.why); assertFalse(timed.dimmed)
        assertEquals("מחר עוד חצי שעה", BlockReason.of(timed, null, T).msg)
        // an app with NO card, locked by "every other app": the general message
        val other = view(rules(Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(MATH, Access.OPEN))), msg = "נדבר בערב")).app("com.example.nocard")
        assertFalse(other.allowed); assertFalse(other.dimmed)
        assertEquals("נדבר בערב", BlockReason.of(other, null, T).msg)
        // lock-only: the message still shows
        val lo = view(rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, Show.ALWAYS, Tap.NOTHING, "אחרי שיעורי הבית"))), Enforce.LOCK_ONLY)).app(GAME)
        assertEquals("אחרי שיעורי הבית", BlockReason.of(lo, null, T).msg)
        assertEquals(Tap.MESSAGE, lo.tap)
    }

    @Test fun noteIsCappedAtFourLines() { assertEquals(4, com.fire17.parentcontrol.kid.ParentNoteLimits.MAX_LINES) }

    // ---- ask: only for tap = ASK (and only when the parent allows asking, as today) --------------

    @Test fun askOnlyForAsk() {
        for (tap in Tap.entries) for (mayAsk in listOf(true, false)) {
            val r = rules(Base(Access.OPEN, Calls.ANYONE, listOf(card(Access.LOCKED, Show.ALWAYS, tap))), ask = mayAsk)
            assertEquals("$tap $mayAsk", mayAsk && tap == Tap.ASK, AskGate.offer(GAME, r, false, view(r).app(GAME), prot))
        }
    }

    // ---- PIN override: its preset decides, display follows the verdict ---------------------------

    @Test fun overrideFullOpensNothingDimmed() {
        val r = rules(Base(Access.LOCKED, Calls.ANYONE, listOf(card(Access.LOCKED, Show.ALWAYS, Tap.NOTHING))))
        val v = view(r, o = LocalOverride.start(Mode.FULL, 60, mono, 9)).app(GAME)
        assertTrue(v.allowed)
        assertFalse(v.dimmed)
        assertEquals(CardRules.TapAction.LAUNCH, CardRules.tap(v))
    }
}
