package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ChildOpts
import com.fire17.parentcontrol.parent.logic.KidOptsLogic
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.OptsSupport
import com.fire17.parentcontrol.parent.logic.OptsView
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.RulesSupport
import com.fire17.parentcontrol.parent.logic.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The switches on the child's phone from the parent (logic/KidOpts.kt), against core's REAL KidSession. */
class KidOptsControllerTest {
    private val transport = FakeTransport()
    private var ids = 0

    private fun controller(s: MemVaultStore = MemVaultStore(), t: FakeTransport = transport) = ParentController(
        store = s, transport = t, clock = { T0 },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
    )

    private fun paired(k: FakeKid, c: ParentController = controller()): Pair<ParentController, String> = runBlocking {
        c.setParentName("אמא")
        val id = (c.pair(k.pairingText()) as PairResult.Paired).childId
        assertEquals(NetResult.OK, c.refresh(id))
        c to id
    }

    private fun ParentController.child(id: String): Child = vault.value.child(id)!!

    // ------------------------------------------------------------ probe states

    @Test fun supported_kid_reports_its_three_switches_after_the_v2_probe(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        kid.kidOpts.now = KidOpts(blockSwitcher = true, blockReasons = false, timerWarnings = true)
        val (c, id) = paired(kid)
        val o = c.child(id).opts
        assertEquals(OptsSupport.SUPPORTED, o.support)
        assertEquals(kid.kidOpts.now, o.known)
        assertEquals(OptsView.Toggles(kid.kidOpts.now), KidOptsLogic.view(c.child(id)))
        // opts_state only after rules_state succeeded
        assertTrue(kid.requests.indexOf("opts_state") > kid.requests.indexOf("rules_state"))
        assertFalse("set_opts" in kid.requests)
    }

    @Test fun kid_070_answers_bad_request_which_is_not_a_rejected_change(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = false)) // speaks v2, not opts (= kid 0.7.0)
        val (c, id) = paired(kid)
        val ch = c.child(id)
        assertEquals(OptsSupport.NOT_SUPPORTED, ch.opts.support)
        assertNull(ch.opts.known)
        assertEquals(OptsView.NeedsKidUpdate, KidOptsLogic.view(ch))
        // nothing else learned or dropped: v2 stays on, no notice, nothing marked rejected
        assertEquals(RulesSupport.V2, ch.v2.support)
        assertNull(ch.notice); assertNull(ch.v2.notice); assertNull(ch.discarded); assertNull(ch.v2.discarded)
        // not asked again for the same app version
        kid.requests.clear()
        assertEquals(NetResult.OK, c.refresh(id))
        assertFalse("opts_state" in kid.requests)
        // and never set_opts
        assertEquals(NetResult.REJECTED, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertFalse("set_opts" in kid.requests)
    }

    @Test fun a_newer_app_version_is_asked_again(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true))
        val (c, id) = paired(kid)
        val ch = c.child(id)
        assertEquals("0.4.0", ch.opts.notSupportedVersion)
        assertFalse(KidOptsLogic.shouldProbe(ch, "0.4.0"))
        assertTrue(KidOptsLogic.shouldProbe(ch, "0.8.0"))
    }

    @Test fun a_v1_only_kid_is_never_asked(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = false))
        val (c, id) = paired(kid)
        assertFalse("opts_state" in kid.requests)
        assertEquals(OptsSupport.UNKNOWN, c.child(id).opts.support)
        assertEquals(OptsView.NeedsKidUpdate, KidOptsLogic.view(c.child(id)))
        assertEquals(NetResult.REJECTED, c.setOpts(id, KidOptsPatch(timerWarnings = false)))
        assertFalse("set_opts" in kid.requests)
    }

    @Test fun unreachable_kid_stays_unknown_and_nothing_is_sent_before_a_probe_succeeded(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val c = controller()
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.refresh(id))
        assertEquals(OptsSupport.UNKNOWN, c.child(id).opts.support)
        assertEquals(OptsView.NotYetKnown, KidOptsLogic.view(c.child(id)))
        kid.reachable = true
        kid.requests.clear()
        assertEquals(NetResult.REJECTED, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertTrue(kid.requests.isEmpty())
        assertFalse(kid.kidOpts.now.blockSwitcher)
    }

    @Test fun a_lost_opts_reply_keeps_the_sync_result_and_teaches_nothing(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val c = controller()
        c.setParentName("אמא")
        val id = (c.pair(kid.pairingText()) as PairResult.Paired).childId
        kid.dropReplyTo = "opts_state"
        assertEquals(NetResult.OK, c.refresh(id)) // state + rules_state worked
        assertEquals(OptsSupport.UNKNOWN, c.child(id).opts.support)
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(OptsSupport.SUPPORTED, c.child(id).opts.support)
    }

    // ------------------------------------------------------------ set

    @Test fun a_toggle_is_sent_at_once_and_only_that_switch_changes(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val (c, id) = paired(kid)
        kid.requests.clear()
        assertEquals(NetResult.OK, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertEquals(listOf("set_opts"), kid.requests) // no state, no rules, no queue: one command
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = true, timerWarnings = true), kid.kidOpts.now)
        assertEquals(kid.kidOpts.now, c.child(id).opts.known)
        assertEquals(NetResult.OK, c.setOpts(id, KidOptsPatch(timerWarnings = false)))
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = true, timerWarnings = false), c.child(id).opts.known)
    }

    @Test fun a_failed_set_leaves_the_shown_value_alone(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val (c, id) = paired(kid)
        val before = c.child(id).opts
        kid.kidOpts.failWrites = true
        assertEquals(NetResult.KID_ERROR, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertEquals(before, c.child(id).opts)
        kid.kidOpts.failWrites = false
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertEquals(before, c.child(id).opts)
        kid.reachable = true
        kid.dropReplyTo = "set_opts" // the kid applied it but the reply was lost
        assertEquals(NetResult.BROKEN, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertEquals(before, c.child(id).opts) // shown: what the kid last REPORTED
        assertEquals(OptsView.Toggles(KidOpts()), KidOptsLogic.view(c.child(id)))
        // the next contact shows the truth
        c.refresh(id)
        assertTrue(c.child(id).opts.known!!.blockSwitcher)
    }

    @Test fun the_kid_value_is_the_truth_a_change_on_the_kid_phone_shows_on_refresh(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val (c, id) = paired(kid)
        kid.kidOpts.now = KidOpts(blockSwitcher = false, blockReasons = false, timerWarnings = false) // changed on the kid, with the PIN
        c.refresh(id)
        assertEquals(kid.kidOpts.now, c.child(id).opts.known)
    }

    @Test fun not_paired_anymore_is_handled_like_every_other_command(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        val (c, id) = paired(kid)
        kid.parents.list.clear()
        assertEquals(NetResult.NOT_PAIRED, c.setOpts(id, KidOptsPatch(blockSwitcher = true)))
        assertEquals(Notice.NOT_PAIRED_ANYMORE, c.child(id).notice)
        assertEquals(KidOpts(), c.child(id).opts.known)
    }

    // ------------------------------------------------------------ vault

    @Test fun vault_round_trip_with_and_without_the_object(): Unit = runBlocking {
        val base = Child("c", "נועה", KID_ID)
        for (o in listOf(
            ChildOpts(),
            ChildOpts(OptsSupport.SUPPORTED, KidOpts(true, false, true)),
            ChildOpts(OptsSupport.NOT_SUPPORTED, null, "0.7.0"),
        )) {
            val v = com.fire17.parentcontrol.parent.logic.Vault(parentName = "אמא", children = listOf(base.copy(opts = o)))
            val text = VaultCodec.encode(v)
            assertEquals(1, JSONObject(text).getInt("v")) // VERSION stays 1
            assertEquals(o != ChildOpts(), JSONObject(text).getJSONArray("children").getJSONObject(0).has("opts"))
            assertEquals(v, VaultCodec.decode(text))
        }
    }

    @Test fun an_old_vault_loads_and_a_damaged_opts_object_drops_only_itself(): Unit = runBlocking {
        // Written by parent 0.5.0: no "opts" anywhere.
        val old = """{"v":1,"parentName":"אמא","children":[{"id":"c","name":"נועה","nodeId":"$KID_ID","addr":{}}]}"""
        val loaded = VaultCodec.decode(old)
        assertEquals(ChildOpts(), loaded.children.single().opts)
        // And through the controller: it probes on the next contact.
        val kid = transport.add(FakeKid(v2 = true, opts = true))
        kid.parents.pin(com.fire17.parentcontrol.core.PinnedParent(PARENT_ME, "אמא", 0))
        val c = controller(MemVaultStore(old))
        assertEquals(NetResult.OK, c.refresh("c"))
        assertEquals(OptsSupport.SUPPORTED, c.child("c").opts.support)
        for (bad in listOf("""{"support":"SUPPORTED"}""", """{"support":"SUPPORTED","known":{"blockSwitcher":1}}""", """{"support":"MAYBE"}""", "[]", "7")) {
            val t = """{"v":1,"children":[{"id":"c","name":"n","nodeId":"$KID_ID","opts":$bad}]}"""
            val ch = VaultCodec.decode(t).children.single()
            assertEquals(bad, ChildOpts(), ch.opts)
            assertEquals("c", ch.id)
        }
    }

    @Test fun a_kid_that_never_saw_this_screen_gets_no_new_vault_key(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = false))
        val s = MemVaultStore()
        paired(kid, controller(s))
        assertFalse(s.text!!.contains("\"opts\""))
    }

    // ------------------------------------------------------------ words

    @Test fun every_opts_string_exists_in_both_languages_and_says_what_it_must(): Unit = runBlocking {
        val re = Regex("<string name=\"([a-z0-9_]+)\">([^<]*)</string>")
        fun read(f: String) = re.findAll(File(f).readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val he = read("src/main/res/values/strings_opts.xml")
        val en = read("src/main/res/values-en/strings_opts.xml")
        assertEquals(he.keys, en.keys)
        assertEquals("בטלפון של הילד", he["opts_action"])
        assertEquals("On the child\\'s phone", en["opts_action"])
        assertTrue(he["opts_switcher_desc"]!!.contains("מחמיר יותר"))
        assertTrue(he["opts_switcher_desc"]!!.contains("חלקי") && he["opts_switcher_desc"]!!.contains("מוגבל"))
        assertTrue(en["opts_switcher_desc"]!!.contains("Extra restrictive") && en["opts_switcher_desc"]!!.contains("Partial and Limited"))
        assertTrue(he["opts_update_kid"]!!.contains("עדכנו את האפליקציה בטלפון של הילד"))
        // the screen never claims anything about what the child did
        for (t in he.values + en.values) for (w in listOf("נשאר", "השתמש", "used", "left today", "minutes left")) assertFalse("$t: $w", t.contains(w))
    }
}
