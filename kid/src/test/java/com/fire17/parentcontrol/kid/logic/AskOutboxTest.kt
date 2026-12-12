package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.ActStatus
import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.AppAccess
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.Change
import com.fire17.parentcontrol.core.ClockReading
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Once
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.Rules
import com.fire17.parentcontrol.core.RulesRequest
import com.fire17.parentcontrol.core.RulesStore
import com.fire17.parentcontrol.core.Tap
import com.fire17.parentcontrol.core.TrustedTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * "Ask permission" on the kid (RULES-V2 §4.7, §6.4): the outbox limits on a fake monotonic + trusted
 * clock, and the whole path through core's REAL KidSession + RulesStore (rules_state shows the request,
 * act answer applies once). The request is the only child-originated data and carries only core's fields.
 */
class AskOutboxTest {
    private val GAME = "com.example.game"
    private val VIDEO = "com.example.video"
    private val DRAW = "com.example.draw"
    private val BOOKS = "com.example.books"
    private val T0 = 1_796_200_000_000L + 17_000L // not a whole minute on purpose
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private fun min(n: Int) = n * 60_000L

    // ------------------------------------------------------------ a fake phone: clocks + storage

    private class Clocks(var elapsed: Long = 5_000L, var boot: Int = 3, var wall: Long, var ok: Boolean = true) {
        fun mono() = MonoTime(elapsed, boot)
        fun trusted() = TrustedTime(wall, ok)
        fun pass(ms: Long) { elapsed += ms; wall += ms }
    }

    private class Box(val kv: FileKv, val clocks: Clocks, var mayAsk: Boolean = true, val open: MutableSet<String> = mutableSetOf()) {
        var seq = 0
        val outbox = AskOutbox(kv, { clocks.mono() }, { clocks.trusted() }, { mayAsk }, { it in open },
            newId = { "%016x".format(0xa5a5_0000L + ++seq) })
    }

    private fun box(mayAsk: Boolean = true) = Box(FileKv(tempDir()), Clocks(wall = T0), mayAsk)

    // ------------------------------------------------------------ the three limits

    @Test fun atMostThreeWaitingAndOnePerApp() {
        val b = box()
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 30))
        assertEquals(AskResult.ALREADY_WAITING, b.outbox.submit(GAME, 15))
        assertEquals(AskResult.STORED, b.outbox.submit(VIDEO, 15))
        assertEquals(AskResult.STORED, b.outbox.submit(DRAW, 60))
        assertEquals(AskResult.FULL, b.outbox.submit(BOOKS, 30))
        assertEquals(3, b.outbox.waiting().size)
        assertEquals(AskCard.Full, b.outbox.card(BOOKS, offer = true))
        // An answer frees a place.
        b.outbox.answered(b.outbox.waiting().first { it.pkg == GAME }.id, yes = true)
        assertEquals(AskResult.STORED, b.outbox.submit(BOOKS, 30))
    }

    @Test fun tenMinuteCooldownPerAppCountedOnTheMonotonicClock() {
        val b = box()
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 30))
        val id = b.outbox.waiting().single().id
        b.clocks.pass(min(2))
        b.outbox.answered(id, yes = false) // "not now": the cooldown starts again from the answer
        assertEquals(AskCard.Later(T0 + min(2) + min(10)), b.outbox.card(GAME, offer = true))
        assertEquals(AskResult.TOO_SOON, b.outbox.submit(GAME, 30))
        assertEquals(AskResult.STORED, b.outbox.submit(VIDEO, 30)) // per app: another app is fine
        // Moving the phone's clock forward does nothing: the cooldown runs on elapsed time.
        b.clocks.wall += min(60)
        assertEquals(AskResult.TOO_SOON, b.outbox.submit(GAME, 30))
        b.clocks.elapsed += min(10) - 1
        assertEquals(AskResult.TOO_SOON, b.outbox.submit(GAME, 30))
        b.clocks.elapsed += 1
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 30))
    }

    @Test fun aYesDoesNotRestartTheCooldownButTheSendStillCounts() {
        val b = box()
        b.outbox.submit(GAME, 15)
        b.outbox.answered(b.outbox.waiting().single().id, yes = true)
        assertEquals(AskResult.TOO_SOON, b.outbox.submit(GAME, 15)) // 10 min from the send
        b.clocks.pass(min(10))
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 15))
    }

    @Test fun expiresAfterSixtyMinutesAndIsNeverReportedAgain() {
        val b = box()
        b.outbox.submit(GAME, 60)
        b.clocks.pass(min(60) - 1)
        assertEquals(1, b.outbox.waiting().size)
        b.clocks.pass(1)
        assertEquals(emptyList<Any>(), b.outbox.waiting())
        assertEquals(AskCard.CanAsk, b.outbox.card(GAME, offer = true))
        assertNull("nothing left on disk", b.kv.read(AskOutbox.KEY))
    }

    @Test fun waitingTurnsIntoNoAnswerYetAfterFiveMinutes() {
        val b = box()
        b.outbox.submit(GAME, 30)
        assertEquals(AskCard.Waiting(noAnswerYet = false), b.outbox.card(GAME, offer = true))
        b.clocks.pass(AskOutbox.NO_ANSWER_YET_MS)
        assertEquals(AskCard.Waiting(noAnswerYet = true), b.outbox.card(GAME, offer = true))
    }

    @Test fun aRebootDropsWaitingRequestsAndCanOnlyLengthenACooldown() {
        val b = box()
        b.outbox.submit(GAME, 30)
        // Reboot: new boot marker, elapsed starts over, trusted time is low confidence and lags.
        b.clocks.boot = 4; b.clocks.elapsed = 1_000L; b.clocks.ok = false; b.clocks.wall = T0 + min(1)
        assertEquals(emptyList<Any>(), b.outbox.waiting())
        assertEquals(AskResult.TOO_SOON, b.outbox.submit(GAME, 30)) // 1 trusted minute since the send
        b.clocks.wall = T0 + min(10)
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 30))
    }

    // ------------------------------------------------------------ the trusted clock not verified

    @Test fun trustedClockNotVerifiedStillAsksAndStampsAWholeTrustedMinute() {
        val b = box()
        b.clocks.ok = false
        b.clocks.wall = T0 - min(500) // a low-confidence floor, far behind the phone's own clock
        assertEquals(AskResult.STORED, b.outbox.submit(GAME, 30))
        val r = b.outbox.waiting().single()
        assertEquals(0L, r.at % 60_000L)
        assertEquals((T0 - min(500)) / 60_000L * 60_000L, r.at) // trusted time, never the phone's clock
        // Expiry is on the monotonic clock: unaffected by the trusted time being wrong.
        b.clocks.elapsed += min(60)
        assertEquals(emptyList<Any>(), b.outbox.waiting())
    }

    // ------------------------------------------------------------ childMayAsk off = nothing shown, nothing stored

    @Test fun childMayAskOffShowsNothingStoresNothingReportsNothing() {
        val b = box(mayAsk = false)
        assertEquals(AskResult.NOT_ALLOWED, b.outbox.submit(GAME, 30))
        assertNull(b.kv.read(AskOutbox.KEY))
        assertEquals(emptyList<Any>(), b.outbox.waiting())
        // The gate: default rules (childMayAsk false) never offer the button, whatever the app.
        val r = rules(look = Look())
        val v = AppVerdict(false, Why.LOCKED)
        assertFalse(AskGate.offer(GAME, r, false, v, prot))
        assertEquals(AskCard.Hidden, b.outbox.card(GAME, AskGate.offer(GAME, r, false, v, prot)))
    }

    @Test fun turningAskingOffDeletesWhatWasWaiting() {
        val b = box()
        b.outbox.submit(GAME, 30)
        b.mayAsk = false
        assertEquals(emptyList<Any>(), b.outbox.waiting())
        assertNull(b.kv.read(AskOutbox.KEY))
    }

    @Test fun defaultLookKeepsAskingOff() {
        assertFalse(Look().childMayAsk)
        assertFalse(rules(look = Look()).look.childMayAsk)
    }

    @Test fun gateOffersOnlyForABlockedAskableAppWithoutOverride() {
        val r = rules(look = Look(childMayAsk = true))
        val locked = AppVerdict(false, Why.LOCKED)
        assertTrue(AskGate.offer(GAME, r, false, locked, prot))
        assertTrue(AskGate.offer(GAME, r, false, AppVerdict(false, Why.WINDOW, name = "שינה"), prot))
        assertTrue(AskGate.offer(GAME, r, false, AppVerdict(false, Why.TIME_UP), prot))
        assertFalse(AskGate.offer(null, r, false, locked, prot))
        assertFalse(AskGate.offer(GAME, null, false, locked, prot)) // v1 fallback: no asking
        assertFalse(AskGate.offer(GAME, r, true, locked, prot)) // PIN override: a parent is right there
        assertFalse(AskGate.offer(GAME, r, false, AppVerdict(true, Why.OPEN), prot))
        assertFalse(AskGate.offer(GAME, r, false, AppVerdict(true, Why.NOTHING_ENFORCED), prot))
        assertFalse(AskGate.offer(prot.first(), r, false, locked, prot)) // Settings / stores: never
        assertFalse(AskGate.offer(VIDEO, r, false, locked, prot)) // its card says tap = MESSAGE
    }

    // ------------------------------------------------------------ through core's real session

    private inner class Phone {
        val kv = FileKv(tempDir())
        val clocks = Clocks(wall = T0)
        val store = RulesStore(KvRulesStorage(kv), PolicyStore(KvPolicyStorage(kv)))
        val trust = TrustKeeper(kv, object : ClockPort { override fun reading() = ClockReading(clocks.elapsed, clocks.boot, clocks.wall, false) })
        val d = KidDecision()
        fun view() = d.view(DecisionInput(store.current(), { null }, { policy(Mode.LIMITED) }, null, false, null, clocks.mono(), always, prot, trust.now()))
        var seq = 0
        val outbox = AskOutbox(kv, { clocks.mono() }, { trust.now() }, { store.current().look.childMayAsk }, { view().allowed(it) },
            newId = { "%016x".format(0xb0b0_0000L + ++seq) })
        val parents = KvParentStore(kv).also { it.pin(PinnedParent(PARENT_A, "אבא", 1)); it.pin(PinnedParent(PARENT_B, "אמא", 1)) }
        val session = KidSession(PolicyStore(KvPolicyStorage(kv)), parents, KvPairingCodeStore(kv), TestCatalogue(), TestDevice(), TestClock(T0),
            rules = store, rulesDevice = KidRulesDevice({ always - prot }, trust, outbox))

        fun allowAsking(on: Boolean) {
            val r = store.setRules(store.current().baseRev, PassiveRules.of(rules(look = Look(childMayAsk = on))), PARENT_A, clocks.wall, always - prot)
            assertTrue(r.applied)
        }

        fun state(): Reply.RulesState = session.handle(PARENT_A, RulesRequest.RulesState(clocks.wall)).reply as Reply.RulesState
        fun answer(from: String, opId: String, req: String, yes: Boolean): Reply.ActResult {
            val once = if (yes) Once(opId, "אבא אישר", null, null, 30, clocks.wall, "", Change(apps = listOf(AppAccess(GAME, Access.OPEN)))) else null
            return session.handle(from, RulesRequest.Act(clocks.wall, ActOp.Answer(opId, req, yes, once))).reply as Reply.ActResult
        }
    }

    @Test fun theRequestReachesRulesStateWithOnlyCoreFields() {
        val p = Phone()
        p.allowAsking(true)
        assertEquals(AskResult.STORED, p.outbox.submit(GAME, 30))
        val reqs = p.state().requests
        assertEquals(1, reqs.size)
        assertEquals(GAME, reqs.single().pkg)
        assertEquals(30, reqs.single().wantMin)
        val keys = reqs.single().toJson().keys().asSequence().toSet()
        assertEquals(setOf("id", "kind", "pkg", "wantMin", "at"), keys) // nothing about why, nothing about use
    }

    @Test fun answerIsIdempotentTheSameAnswerTwiceAppliesOnce() {
        val p = Phone()
        p.allowAsking(true)
        p.outbox.submit(GAME, 30)
        val id = p.state().requests.single().id
        assertFalse(p.view().allowed(GAME))
        val first = p.answer(PARENT_A, "ans1", id, yes = true)
        assertEquals(ActStatus.APPLIED, first.st)
        assertEquals(ActStatus.DUP, p.answer(PARENT_A, "ans1", id, yes = true).st) // a retry after a lost reply
        assertEquals(ActStatus.GONE, p.answer(PARENT_B, "ans2", id, yes = false).st) // the other parent, later
        assertEquals(1, p.store.current().once.size)
        assertTrue(p.view().allowed(GAME))
        assertEquals(emptyList<Any>(), p.state().requests)
        assertNull(p.kv.read(AskOutbox.KEY)?.takeIf { it.contains("\"w\":[{") })
    }

    /**
     * The approval's name ("אושר: <app>" in the parent app; here "אבא אישר") names the app, and the block
     * card must never name an app. It only ever OPENS that one app, so no verdict may carry it as the
     * reason shown to the child: not for the approved app, not for any other app that stays locked.
     */
    @Test fun anApprovalsNameIsNeverWhatTheBlockCardSays() {
        val p = Phone()
        p.allowAsking(true)
        p.outbox.submit(GAME, 30)
        val id = p.state().requests.single().id
        assertEquals(ActStatus.APPLIED, p.answer(PARENT_A, "ans1", id, yes = true).st)
        val name = p.store.current().once.single().name
        assertEquals("אבא אישר", name)
        val v = p.view()
        assertTrue(v.allowed(GAME))
        assertNull(v.app(GAME).name)
        for (other in listOf(VIDEO, DRAW, BOOKS)) {
            val a = v.app(other)
            assertFalse(other, a.allowed)
            assertNull(other, a.name)
            val said = BlockReason.of(a, v.zone(), p.clocks.wall).text()
            assertTrue(other, said.name == null || !said.name!!.contains(name))
        }
    }

    @Test fun aRequestForAnAppThatBecameOpenMeanwhileIsWithdrawnAndItsAnswerIsGone() {
        val p = Phone()
        p.allowAsking(true)
        p.outbox.submit(GAME, 30)
        val id = p.state().requests.single().id
        // A parent opens the app with "right now" before answering.
        val open = Once("open1", "פתוח", null, null, 60, p.clocks.wall, "", Change(apps = listOf(AppAccess(GAME, Access.OPEN))))
        val r = p.session.handle(PARENT_B, RulesRequest.Act(p.clocks.wall, ActOp.AddOnce("open1", open))).reply as Reply.ActResult
        assertEquals(ActStatus.APPLIED, r.st)
        assertEquals(emptyList<Any>(), p.state().requests)
        assertEquals(ActStatus.GONE, p.answer(PARENT_A, "ans1", id, yes = true).st)
        assertEquals(1, p.store.current().once.size) // only the parent's own change
    }

    @Test fun aRequestThatExpiredBeforeTheAnswerArrivedIsGoneAndOpensNothing() {
        val p = Phone()
        p.allowAsking(true)
        p.outbox.submit(GAME, 30)
        val id = p.state().requests.single().id
        p.clocks.pass(min(61))
        assertEquals(ActStatus.GONE, p.answer(PARENT_A, "ans1", id, yes = true).st)
        assertEquals(0, p.store.current().once.size)
        assertFalse(p.view().allowed(GAME))
    }

    @Test fun withAskingOffTheSessionReportsNoRequests() {
        val p = Phone()
        p.allowAsking(true)
        p.outbox.submit(GAME, 30)
        p.allowAsking(false)
        assertEquals(emptyList<Any>(), p.state().requests)
        assertEquals(AskResult.NOT_ALLOWED, p.outbox.submit(VIDEO, 30))
    }

    // ------------------------------------------------------------ the child-facing words

    @Test fun everyAskStringInHebrewAndEnglishAndNoneNamesTheApp() {
        val re = Regex("<string name=\"([a-z_]+)\">([^<]*)</string>")
        fun read(dir: String) = re.findAll(File("src/main/res/$dir/strings_requests.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val he = read("values")
        val en = read("values-en")
        assertEquals(he.keys, en.keys)
        // The owner's own words for the button (20:30): exactly these.
        assertEquals("בקש רשות", he["ask_button"])
        assertEquals("Ask permission", en["ask_button"])
        assertEquals(setOf("ask_button", "ask_choose", "ask_minutes", "ask_preview", "ask_sent", "ask_no_answer", "ask_later", "ask_full", "ask_failed"), he.keys)
        // Only numbers and one clock time are filled in; never a text placeholder that could carry a name.
        for ((k, v) in he + en.mapKeys { "en." + it.key }) {
            val holes = Regex("%\\d\\$[a-z]").findAll(v).map { it.value }.toList()
            if (k.endsWith("ask_later")) assertEquals(listOf("%1\$s"), holes) else assertTrue("$k: $holes", holes.all { it.endsWith("d") })
        }
    }

    @Test fun theAskSectionDrawsNothingWhenHidden() {
        // The block card's only new line is AskSection; AskView returns before drawing anything when Hidden.
        val ui = File("src/main/java/com/fire17/parentcontrol/kid/AskUi.kt").readText()
        val body = ui.substringAfter("internal fun AskView(").substringAfter("{").trimStart()
        assertTrue(body.startsWith("if (card == AskCard.Hidden) return"))
        val home = File("src/main/java/com/fire17/parentcontrol/kid/HomeActivity.kt").readText()
        assertEquals(1, Regex("AskSection\\(").findAll(home).count())
    }

    // ------------------------------------------------------------ fixtures

    /** Normal day: everything else locked; the game locked with "Ask"; video locked with a message only. */
    private fun rules(look: Look) = Rules(
        rev = 1, baseRev = 1, setBy = PARENT_A, ts = 1,
        base = Base(Access.LOCKED, Calls.ANYONE, listOf(
            AppCard(GAME, Access.LOCKED, tap = Tap.ASK),
            AppCard(VIDEO, Access.LOCKED, tap = Tap.MESSAGE),
            AppCard(DRAW, Access.LOCKED), AppCard(BOOKS, Access.LOCKED),
        )),
        look = look,
    )
}
