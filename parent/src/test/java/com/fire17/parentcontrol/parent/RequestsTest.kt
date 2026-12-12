package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Access
import com.fire17.parentcontrol.core.ActOp
import com.fire17.parentcontrol.core.AppCard
import com.fire17.parentcontrol.core.Base
import com.fire17.parentcontrol.core.Calls
import com.fire17.parentcontrol.core.ChildRequest
import com.fire17.parentcontrol.core.Look
import com.fire17.parentcontrol.core.PassiveRules
import com.fire17.parentcontrol.core.RequestKind
import com.fire17.parentcontrol.core.RulesDevice
import com.fire17.parentcontrol.parent.android.RequestCheck
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RequestNews
import com.fire17.parentcontrol.parent.logic.RequestOps
import com.fire17.parentcontrol.parent.logic.RulesNotice
import com.fire17.parentcontrol.parent.logic.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The child's requests on the parent, against core's REAL KidSession + RulesStore. The kid's outbox is a
 * small fake [RulesDevice] here (the kid module tests the real one): requests arrive by pull only, are
 * answered with the existing `act answer`, and are never written to the vault.
 */
class RequestsTest {
    private var now = T0
    private val GAME = "com.example.game"
    private val REQ = "5eed00c0ffee7a11"

    /** The kid's outbox: what `rules_state` reports, and what the session tells it after an answer. */
    private class Outbox : RulesDevice {
        val waiting = mutableListOf<ChildRequest>()
        val answered = mutableListOf<Pair<String, Boolean>>()
        override fun waitingRequests(): List<ChildRequest> = waiting.toList()
        override fun onAnswered(id: String, yes: Boolean) { answered += id to yes; waiting.removeAll { it.id == id } }
    }

    private val outbox = Outbox()
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid(v2 = true, rulesDevice = outbox))
    private val store = MemVaultStore()
    private var ops = 0

    private fun controller(t: FakeTransport = transport, myId: String? = null) = ParentController(
        store = if (myId == null) store else MemVaultStore(), transport = t, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child1" }, io = Dispatchers.Unconfined, newOpId = { "op${++ops}" },
    )

    private fun paired(c: ParentController = controller()): Pair<ParentController, String> = runBlocking {
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    private fun request(id: String = REQ, want: Int? = 30) = ChildRequest(id, RequestKind.APP, pkg = GAME, wantMin = want, at = (T0 / 60_000L) * 60_000L)

    private fun askingOn(c: ParentController, id: String) = runBlocking {
        val cur = c.vault.value.child(id)!!.v2.editBase()!!
        val next = cur.copy(base = Base(Access.LOCKED, Calls.ANYONE, listOf(AppCard(GAME, Access.LOCKED))), look = cur.look.copy(childMayAsk = true))
        assertEquals(NetResult.OK, c.applyRules(id, next))
    }

    // ------------------------------------------------------------ the switch

    @Test fun askingIsOffByDefaultAndTheSwitchIsAPassiveEdit(): Unit = runBlocking {
        val (c, id) = paired()
        assertFalse(c.vault.value.child(id)!!.v2.known!!.rules.look.childMayAsk)
        assertFalse(Look().childMayAsk)
        askingOn(c, id)
        assertTrue(kid.rules!!.current().look.childMayAsk)
        assertTrue("set_rules" in kid.requests)
        assertEquals(kid.rules!!.current().rev, kid.rules!!.current().baseRev) // passive: baseRev moved with it
    }

    // ------------------------------------------------------------ pull

    @Test fun requestsArriveByPullOnRefreshAndAreNeverSavedInTheVault(): Unit = runBlocking {
        val (c, id) = paired()
        askingOn(c, id)
        assertEquals(emptyList<ChildRequest>(), c.inbox.of(id))
        outbox.waiting += request()
        assertEquals(emptyList<ChildRequest>(), c.inbox.of(id)) // nothing pushed: the parent has not looked
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(listOf(request()), c.inbox.of(id))
        assertFalse("no request in the saved vault", store.text!!.contains(REQ) || store.text!!.contains(GAME + "\",\"wantMin"))
        assertFalse(VaultCodec.encode(c.vault.value).contains(REQ))
    }

    @Test fun checkRequestsDialsOnlyChildrenWhoMayAsk(): Unit = runBlocking {
        val (c, id) = paired()
        outbox.waiting += request()
        kid.requests.clear()
        assertEquals(emptyMap<String, List<ChildRequest>>(), c.checkRequests())
        assertEquals(emptyList<String>(), kid.requests) // asking off: this child's phone is not even dialed
        askingOn(c, id)
        kid.requests.clear()
        assertEquals(mapOf(id to listOf(request())), c.checkRequests())
        assertTrue("rules_state" in kid.requests)
        assertFalse("set_rules" in kid.requests || "act" in kid.requests) // a look changes nothing
    }

    // ------------------------------------------------------------ answers

    @Test fun approveOpensTheAppForTheChosenMinutesFromArrival(): Unit = runBlocking {
        val (c, id) = paired()
        askingOn(c, id)
        outbox.waiting += request(want = 30)
        c.refresh(id)
        val r = c.inbox.of(id).single()
        assertEquals(30, RequestOps.defaultMinutes(r))
        now += 5 * 60_000L // the parent answers 5 minutes later; the child still gets the full time
        kid.now = now
        assertEquals(NetResult.OK, c.answer(id, r, yes = true, minutes = 60, name = "אושר: משחק"))
        assertEquals(listOf(REQ to true), outbox.answered)
        val once = kid.rules!!.current().once.single()
        assertEquals(60 * 60_000L, once.end!! - once.from!!)
        assertEquals(listOf(GAME), once.change.apps.map { it.pkg })
        assertEquals(Access.OPEN, once.change.apps.single().access)
        assertEquals(emptyList<ChildRequest>(), c.inbox.of(id))
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
    }

    @Test fun denyRemovesTheRequestAndChangesNothingElse(): Unit = runBlocking {
        val (c, id) = paired()
        askingOn(c, id)
        outbox.waiting += request()
        c.refresh(id)
        val before = kid.rules!!.current()
        assertEquals(NetResult.OK, c.answer(id, c.inbox.of(id).single(), yes = false, minutes = 30, name = "x"))
        assertEquals(listOf(REQ to false), outbox.answered)
        val after = kid.rules!!.current()
        assertEquals(before.once, after.once)
        assertEquals(before.base, after.base)
        assertEquals(emptyList<ChildRequest>(), c.inbox.of(id))
    }

    @Test fun theSameAnswerTwiceAppliesOnceEvenWhenTheReplyIsLost(): Unit = runBlocking {
        val (c, id) = paired()
        askingOn(c, id)
        outbox.waiting += request()
        c.refresh(id)
        val r = c.inbox.of(id).single()
        kid.dropReplyTo = "act" // the kid stores the answer; the reply never arrives
        c.answer(id, r, yes = true, minutes = 30, name = "אושר")
        assertEquals(1, c.vault.value.child(id)!!.v2.acts.size) // still waiting here, same op id
        assertTrue(RequestOps.isAnswering(c.vault.value.child(id)!!.v2, REQ))
        assertEquals(NetResult.OK, c.answer(id, r, yes = true, minutes = 30, name = "אושר")) // a second tap: not queued twice
        assertEquals(1, c.vault.value.child(id)!!.v2.acts.size)
        now += 2_000; c.retryNow() // the retry reuses the op id → DUP = success
        assertTrue(c.vault.value.child(id)!!.v2.acts.isEmpty())
        assertEquals(1, kid.rules!!.current().once.size)
        assertEquals(1, outbox.answered.size)
        assertNull(c.vault.value.child(id)!!.v2.notice)
    }

    @Test fun anAnswerToARequestThatExpiredOrWasAnsweredByTheOtherParentIsGone(): Unit = runBlocking {
        val (c, id) = paired()
        askingOn(c, id)
        outbox.waiting += request()
        c.refresh(id)
        val r = c.inbox.of(id).single()
        outbox.waiting.clear() // expired on the kid (60 min), or the other parent answered meanwhile
        assertEquals(NetResult.GONE, c.answer(id, r, yes = true, minutes = 30, name = "אושר"))
        assertEquals(RulesNotice.GONE, c.vault.value.child(id)!!.v2.notice)
        assertEquals(0, kid.rules!!.current().once.size)
        assertEquals(emptyList<ChildRequest>(), c.inbox.of(id))
    }

    @Test fun theAnswerOpIsTheExistingActAnswerAndCarriesNothingNew() {
        val r = request()
        val yes = RequestOps.answer("op1", r, true, 15, "אושר: משחק", T0)
        assertEquals(ActOp.Answer("op1", REQ, true, yes.once), yes)
        assertNull(yes.once!!.from) // ARRIVAL: never EXPIRED, the full time from when it reaches the phone
        assertEquals(15, yes.once!!.forMin)
        assertEquals(yes, ActOp.fromJson(yes.toJson()))
        val no = RequestOps.answer("op2", r, false, 15, "x", T0)
        assertNull(no.once)
        assertEquals(setOf("op", "opId", "request", "yes"), no.toJson().keys().asSequence().toSet())
        assertEquals(RequestOps.CHOICES, listOf(15, 30, 60))
        assertEquals(30, RequestOps.defaultMinutes(request(want = null)))
    }

    // ------------------------------------------------------------ background check

    @Test fun backgroundCheckIsOffByDefaultAndAnnouncesEachRequestOnce() {
        assertFalse(RequestCheck.decode(null))
        assertFalse(RequestCheck.decode("off"))
        assertFalse(RequestCheck.decode("garbage"))
        assertTrue(RequestCheck.decode("on"))
        val first = RequestNews.fresh(emptySet(), listOf("a", "b"))
        assertEquals(setOf("a", "b"), first)
        val seen = RequestNews.remember(emptyList(), listOf("a", "b"))
        assertEquals(emptySet<String>(), RequestNews.fresh(seen.toSet(), listOf("a", "b")))
        assertEquals(setOf("c"), RequestNews.fresh(seen.toSet(), listOf("b", "c")))
        assertEquals(RequestNews.MAX_SEEN, RequestNews.remember((1..100).map { "x$it" }, listOf("y")).size)
    }

    @Test fun theManifestAddsOnlyTheJobServiceAndNoPermission() {
        val xml = File("src/main/AndroidManifest.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        assertTrue(xml.contains("android:name=\".android.RequestCheckJob\""))
        assertTrue(xml.contains("android.permission.BIND_JOB_SERVICE"))
        assertFalse(xml.contains("RECEIVE_BOOT_COMPLETED"))
        val perms = Regex("<uses-permission[^>]*android:name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toSet()
        val base = File("permissions-baseline.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()
        assertEquals(base, perms)
    }

    @Test fun everyRequestStringInHebrewAndEnglish() {
        val re = Regex("<string name=\"([a-z_]+)\">")
        val he = re.findAll(File("src/main/res/values/strings_requests.xml").readText()).map { it.groupValues[1] }.toSet()
        val en = re.findAll(File("src/main/res/values-en/strings_requests.xml").readText()).map { it.groupValues[1] }.toSet()
        assertEquals(he, en)
        assertTrue(he.size >= 18)
        // The owner's word family for this feature: רשות / permission, never "גישה" / "access".
        for ((dir, word, bad) in listOf(Triple("values", "רשות", "גישה"), Triple("values-en", "ermission", "access"))) {
            val text = File("src/main/res/$dir/strings_requests.xml").readText()
            for (k in listOf("rq_title", "rq_switch_title", "rq_badge_one", "rq_badge")) {
                val v = Regex("<string name=\"$k\">([^<]*)</string>").find(text)!!.groupValues[1]
                assertTrue("$dir $k: $v", v.contains(word))
            }
            assertFalse(dir, text.contains(bad))
        }
    }

    @Test fun everyRequestActionGoesThroughTheAppLock() {
        // RequestsSection's switch and both answers call `run` (ChildScreen's `act` = lock.guard); no other path.
        val ui = File("src/main/java/com/fire17/parentcontrol/parent/ui/RequestsUi.kt").readText()
        assertEquals(2, Regex("run \\{ controller\\.").findAll(ui).count())
        assertFalse(ui.contains("scope.launch"))
        val child = File("src/main/java/com/fire17/parentcontrol/parent/ui/ParentUi.kt").readText()
        assertTrue(child.contains("RequestsSection(controller, child, busy) { a -> act(a) }"))
        assertTrue(child.contains("lock.guard(lockTitle, lockSub, onFail = { lockError = it?.toString() }) {\n            lockError = null"))
    }
}
