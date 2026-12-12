package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.KidPrefs
import com.fire17.parentcontrol.core.Reply
import com.fire17.parentcontrol.core.SwitcherMode
import com.fire17.parentcontrol.core.SwitcherMode.BLOCKED
import com.fire17.parentcontrol.core.SwitcherMode.OURS
import com.fire17.parentcontrol.core.SwitcherMode.REGULAR
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ChildPrefs
import com.fire17.parentcontrol.parent.logic.KidPrefsLogic
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.OptsSupport
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.SwitcherView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The switcher choice from the parent (logic/KidOpts.kt KidPrefsLogic), against core's REAL KidSession. */
class KidPrefsControllerTest {
    private val transport = FakeTransport()
    private var ids = 0

    private fun controller(s: MemVaultStore = MemVaultStore()) = ParentController(
        store = s, transport = transport, clock = { T0 },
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

    // ------------------------------------------------------------ new kid

    @Test fun new_kid_reports_its_mode_after_opts_and_offers_all_three(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = true))
        kid.kidPrefs.setPrefs(com.fire17.parentcontrol.core.KidPrefsPatch(OURS))
        val (c, id) = paired(kid)
        assertEquals(ChildPrefs(OptsSupport.SUPPORTED, KidPrefs(OURS)), c.child(id).prefs)
        assertEquals(SwitcherView.Choice(OURS, oursNeedsUpdate = false), KidPrefsLogic.view(c.child(id)))
        assertTrue(kid.requests.indexOf("prefs_state") > kid.requests.indexOf("opts_state"))
        assertFalse("set_prefs" in kid.requests)
    }

    @Test fun each_choice_reaches_the_new_kid_and_the_old_switch_view_follows(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = true))
        val (c, id) = paired(kid)
        for (m in listOf(OURS, BLOCKED, REGULAR, OURS)) {
            assertEquals(NetResult.OK, c.setSwitcher(id, m))
            assertEquals(m, kid.kidPrefs.prefs().switcher)
            assertEquals(m, c.child(id).prefs.known!!.switcher)
            assertEquals(m == BLOCKED, c.child(id).opts.known!!.blockSwitcher) // blocked ⇔ true, both sides
            assertEquals(m == BLOCKED, kid.kidOpts.now.blockSwitcher)
        }
        assertTrue("set_prefs" in kid.requests)
        assertFalse("set_opts" in kid.requests)
    }

    @Test fun a_refused_value_shows_what_the_kid_holds(): Unit = runBlocking {
        val p = ChildPrefs(OptsSupport.SUPPORTED, KidPrefs(REGULAR))
        val (next, res) = KidPrefsLogic.onSet(p, Reply.PrefsResult(KidPrefs(BLOCKED), applied = false), "0.9.0")
        assertEquals(NetResult.REJECTED, res)
        assertEquals(KidPrefs(BLOCKED), next.known)
    }

    @Test fun a_newer_kids_unknown_value_is_shown_as_not_known_and_nothing_is_sent(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = true))
        val (c, id) = paired(kid)
        // what the kid's reply carried: {"switcher":"future"} decodes to null (core KidPrefsTest pins the wire)
        val decoded = com.fire17.parentcontrol.core.PrefsReplies.fromJson(com.fire17.parentcontrol.core.PrefsCmd.PREFS_STATE,
            org.json.JSONObject("""{"ok":true,"prefs":{"switcher":"future"}}"""))
        val ch = c.child(id).copy(prefs = KidPrefsLogic.onProbe(c.child(id).prefs, decoded, "9.0.0"))
        assertEquals(OptsSupport.SUPPORTED, ch.prefs.support)
        assertEquals(SwitcherView.UpdateThisApp, KidPrefsLogic.view(ch))
        assertFalse(KidPrefsLogic.canSet(ch))
        for (m in SwitcherMode.entries) assertEquals(KidPrefsLogic.Route.NONE, KidPrefsLogic.route(ch, m))
        // never written to the vault as a value
        assertEquals(ChildPrefs(), KidPrefsLogic.fromVault(KidPrefsLogic.toVault(ch.prefs)))
    }

    // ------------------------------------------------------------ kid 0.8.1 (opts, no prefs)

    @Test fun kid_081_answers_bad_request_and_still_offers_regular_and_blocked(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = false))
        kid.kidOpts.now = KidOpts(blockSwitcher = true)
        val (c, id) = paired(kid)
        val ch = c.child(id)
        assertEquals(OptsSupport.NOT_SUPPORTED, ch.prefs.support)
        assertEquals(OptsSupport.SUPPORTED, ch.opts.support) // the probe error dropped nothing else
        assertEquals(SwitcherView.Choice(BLOCKED, oursNeedsUpdate = true), KidPrefsLogic.view(ch))
        // regular / blocked go as the old on/off
        assertEquals(NetResult.OK, c.setSwitcher(id, REGULAR))
        assertFalse(kid.kidOpts.now.blockSwitcher)
        assertEquals(SwitcherView.Choice(REGULAR, oursNeedsUpdate = true), KidPrefsLogic.view(c.child(id)))
        assertEquals(NetResult.OK, c.setSwitcher(id, BLOCKED))
        assertTrue(kid.kidOpts.now.blockSwitcher)
        // "ours" is never sent to it: nothing silently dropped, the screen says "update"
        val before = kid.requests.toList()
        assertEquals(NetResult.REJECTED, c.setSwitcher(id, OURS))
        assertEquals(before, kid.requests)
        assertTrue(kid.kidOpts.now.blockSwitcher)
        assertFalse("set_prefs" in kid.requests)
    }

    @Test fun the_probe_is_not_repeated_for_the_same_old_version_but_is_after_an_update(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = false))
        val (c, id) = paired(kid)
        val n = kid.requests.count { it == "prefs_state" }
        assertEquals(NetResult.OK, c.refresh(id))
        assertEquals(n, kid.requests.count { it == "prefs_state" })
        kid.version = "0.9.0"
        c.refresh(id)
        assertEquals(n + 1, kid.requests.count { it == "prefs_state" })
    }

    @Test fun kid_070_without_opts_is_never_asked_for_prefs(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = true, opts = false))
        val (c, id) = paired(kid)
        assertFalse("prefs_state" in kid.requests)
        assertEquals(SwitcherView.Hidden, KidPrefsLogic.view(c.child(id)))
        assertEquals(NetResult.REJECTED, c.setSwitcher(id, BLOCKED))
    }

    // ------------------------------------------------------------ old parent 0.7.0 + new kid

    @Test fun an_old_parent_on_a_new_kid_works_exactly_as_today(): Unit = runBlocking {
        // parent 0.7.0 speaks only opts: same kid object, opts commands only.
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = true))
        val (c, id) = paired(kid)
        assertEquals(NetResult.OK, c.setOpts(id, com.fire17.parentcontrol.core.KidOptsPatch(blockSwitcher = true)))
        assertEquals(BLOCKED, kid.kidPrefs.prefs().switcher)
        assertEquals(NetResult.OK, c.setOpts(id, com.fire17.parentcontrol.core.KidOptsPatch(blockSwitcher = false)))
        assertEquals(REGULAR, kid.kidPrefs.prefs().switcher)
    }

    // ------------------------------------------------------------ vault

    @Test fun vault_round_trips_and_damage_is_asked_again(): Unit = runBlocking {
        for (p in listOf(ChildPrefs(), ChildPrefs(OptsSupport.SUPPORTED, KidPrefs(OURS)), ChildPrefs(OptsSupport.NOT_SUPPORTED, null, "0.8.1")))
            assertEquals(p, KidPrefsLogic.fromVault(KidPrefsLogic.toVault(p)))
        assertEquals(ChildPrefs(), KidPrefsLogic.fromVault(org.json.JSONObject("""{"support":"SUPPORTED","known":{"switcher":"bubbles"}}""")))
        assertEquals(ChildPrefs(), KidPrefsLogic.fromVault(org.json.JSONObject("""{"support":"WHAT"}""")))
        val kid = transport.add(FakeKid(v2 = true, opts = true, prefs = true))
        val s = MemVaultStore()
        val (c, id) = paired(kid, controller(s))
        c.setSwitcher(id, OURS)
        assertTrue(s.text!!.contains("\"prefs\""))
        val again = controller(s)
        assertEquals(KidPrefs(OURS), again.child(id).prefs.known)
    }

    @Test fun a_kid_that_never_spoke_prefs_adds_no_vault_key(): Unit = runBlocking {
        val kid = transport.add(FakeKid(v2 = false))
        val s = MemVaultStore()
        paired(kid, controller(s))
        assertFalse(s.text!!.contains("\"prefs\""))
        assertNull(controller(s).vault.value.children.first().prefs.known)
    }

    // ------------------------------------------------------------ words

    @Test fun switcher_words_exist_in_both_languages_and_say_nothing_about_the_child(): Unit = runBlocking {
        val re = Regex("<string name=\"([a-z0-9_]+)\">([^<]*)</string>")
        fun read(f: String) = re.findAll(File(f).readText()).associate { it.groupValues[1] to it.groupValues[2] }
        val he = read("src/main/res/values/strings_opts.xml").filterKeys { it.startsWith("opts_sw_") }
        val en = read("src/main/res/values-en/strings_opts.xml").filterKeys { it.startsWith("opts_sw_") }
        assertEquals(he.keys, en.keys)
        assertEquals(listOf("רגיל", "שלנו", "חסום"), listOf(he["opts_sw_regular"], he["opts_sw_ours"], he["opts_sw_blocked"]))
        assertTrue(he["opts_sw_ours_update"]!!.contains("עדכנו את האפליקציה בטלפון של הילד"))
        for (t in he.values + en.values) for (w in listOf("נשאר", "השתמש", "used", "left today", "minutes left")) assertFalse("$t: $w", t.contains(w))
        assertEquals(SwitcherMode.entries.size, 3)
    }
}
