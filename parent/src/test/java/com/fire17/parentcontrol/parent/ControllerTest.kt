package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PairingPayload
import com.fire17.parentcontrol.core.PinHash
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.parent.logic.AddParentResult
import com.fire17.parentcontrol.parent.logic.AppsResult
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.PairFailure
import com.fire17.parentcontrol.parent.logic.PairResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.logic.VaultCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerTest {
    private var now = T0
    private val transport = FakeTransport()
    private val kid = transport.add(FakeKid())
    private val store = MemVaultStore()
    private var ids = 0

    private fun controller(s: MemVaultStore = store, t: FakeTransport = transport) = ParentController(
        store = s, transport = t, clock = { now },
        backoff = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0),
        newId = { "child${++ids}" }, io = Dispatchers.Unconfined,
    )

    private fun paired(c: ParentController = controller()): Pair<ParentController, String> = runBlocking {
        assertTrue(c.setParentName("אמא"))
        val r = c.pair(kid.pairingText()) as PairResult.Paired
        c to r.childId
    }

    private fun kidPolicy(): Policy = kid.policies.current()

    // ------------------------------------------------------------ pairing

    @Test fun pairing_pins_this_phone_and_stores_the_child(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(listOf(PARENT_ME), kid.parents.all().map { it.nodeId })
        assertEquals("אמא", kid.parents.all().single().name)
        val child = c.vault.value.child(id)!!
        assertEquals("הטלפון של נועה", child.name)
        assertEquals(KID_ID, child.nodeId)
        assertEquals("https://relay.example.org/", child.addr.relayUrl)
        assertEquals(Mode.FULL, child.known!!.policy.mode) // state read right after pair
        assertEquals(PARENT_ME, c.vault.value.myNodeId)
        // Persisted (encrypted on Android; plain codec here).
        assertEquals(1, VaultCodec.decode(store.text!!).children.size)
    }

    @Test fun pairing_needs_a_parent_name_and_a_valid_text(): Unit = runBlocking {
        val c = controller()
        assertEquals(PairFailure.NO_PARENT_NAME, (c.pair(kid.pairingText()) as PairResult.Failed).why)
        c.setParentName("אבא")
        assertEquals(PairFailure.NOT_A_PAIRING_TEXT, (c.pair("hello") as PairResult.Failed).why)
        assertEquals(PairFailure.OTHER_VERSION, (c.pair("pcontrol:9:$KID_ID:AB3K9Z") as PairResult.Failed).why)
        assertEquals(0, transport.opens)
    }

    @Test fun wrong_code_is_rejected_and_nothing_is_stored(): Unit = runBlocking {
        val c = controller(); c.setParentName("אבא")
        kid.session.issueCode()
        val r = c.pair(PairingPayload(KID_ID, "ZZZZZZ").format())
        assertEquals(PairFailure.CODE_REJECTED, (r as PairResult.Failed).why)
        assertTrue(c.vault.value.children.isEmpty())
    }

    @Test fun lost_pair_reply_then_retry_is_detected_as_already_paired(): Unit = runBlocking {
        val c = controller(); c.setParentName("אבא")
        val text = kid.pairingText()
        kid.dropNextReply = true
        assertEquals(PairFailure.BROKEN, (c.pair(text) as PairResult.Failed).why)
        assertTrue(kid.parents.isPinned(PARENT_ME)) // the kid did pin us
        val again = c.pair(text) as PairResult.Paired // code is burned → auth → state works
        assertTrue(again.alreadyPaired)
        assertEquals(1, c.vault.value.children.size)
    }

    @Test fun unreachable_or_wrong_phone_at_pairing(): Unit = runBlocking {
        val c = controller(); c.setParentName("אבא")
        kid.reachable = false
        assertEquals(PairFailure.UNREACHABLE, (c.pair(kid.pairingText()) as PairResult.Failed).why)
        kid.reachable = true
        transport.impostorFor += KID_ID
        assertEquals(PairFailure.WRONG_PHONE, (c.pair(kid.pairingText()) as PairResult.Failed).why)
        assertTrue(kid.parents.all().isEmpty())
    }

    @Test fun several_children(): Unit = runBlocking {
        val (c, a) = paired()
        val kid2 = transport.add(FakeKid(KID2_ID))
        val b = (c.pair(kid2.pairingText()) as PairResult.Paired).childId
        assertEquals(2, c.vault.value.children.size)
        assertTrue(a != b)
        c.applyChange(b, PolicyDraft(Mode.LIMITED, emptyList(), emptyList()))
        assertEquals(Mode.LIMITED, kid2.policies.current().mode)
        assertEquals(Mode.FULL, kidPolicy().mode)
    }

    // ------------------------------------------------------------ applying changes

    @Test fun change_is_sent_with_rev_plus_one_and_shown_from_the_kid_reply(): Unit = runBlocking {
        val (c, id) = paired()
        val r = c.applyChange(id, PolicyDraft(Mode.PARTIAL, listOf("com.whatsapp"), emptyList()))
        assertEquals(NetResult.OK, r)
        assertEquals(1L, kidPolicy().rev)
        val child = c.vault.value.child(id)!!
        assertNull(child.pending)
        assertEquals(Mode.PARTIAL, child.known!!.policy.mode)
        assertEquals(PARENT_ME, child.known!!.policy.setBy) // stamped by the kid
        c.applyChange(id, PolicyDraft(Mode.LIMITED, listOf("com.whatsapp"), listOf(Contact("אבא", "+972501234567"))))
        assertEquals(2L, kidPolicy().rev)
        assertEquals(Mode.LIMITED, kidPolicy().mode)
    }

    @Test fun unreachable_kid_keeps_the_change_pending_and_never_shows_it_applied(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        assertEquals(NetResult.UNREACHABLE, c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        val child = c.vault.value.child(id)!!
        assertNotNull(child.pending)
        assertEquals(Mode.FULL, child.known!!.policy.mode) // still what the kid last said
        assertEquals(1, child.pending!!.attempts)
        assertEquals(now + 1000, c.nextRetryAt())
        // Not due yet: nothing is dialed.
        val opens = transport.opens
        assertEquals(1, c.retryDue()); assertEquals(opens, transport.opens)
        // Due, still unreachable: backoff doubles.
        now += 1000; c.retryDue()
        assertEquals(now + 2000, c.nextRetryAt())
        // Reachable again: applied, pending cleared.
        kid.reachable = true; now += 2000
        assertEquals(0, c.retryDue())
        assertEquals(Mode.LIMITED, kidPolicy().mode)
        assertNull(c.vault.value.child(id)!!.pending)
        assertEquals(Mode.LIMITED, c.vault.value.child(id)!!.known!!.policy.mode)
    }

    @Test fun pending_change_survives_an_app_restart(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        c.applyChange(id, PolicyDraft(Mode.PARTIAL, listOf("com.whatsapp"), emptyList()))
        val c2 = controller(MemVaultStore(store.text))
        assertEquals(Mode.PARTIAL, c2.vault.value.child(id)!!.pending!!.draft.mode)
        kid.reachable = true
        assertEquals(NetResult.OK, c2.refresh(id))
        assertEquals(Mode.PARTIAL, kidPolicy().mode)
        assertNull(c2.vault.value.child(id)!!.pending)
    }

    @Test fun a_newer_edit_replaces_the_pending_one(): Unit = runBlocking {
        val (c, id) = paired()
        kid.reachable = false
        c.applyChange(id, PolicyDraft(Mode.PARTIAL, emptyList(), emptyList()))
        c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList()))
        assertEquals(Mode.LIMITED, c.vault.value.child(id)!!.pending!!.draft.mode)
        kid.reachable = true
        c.refresh(id)
        assertEquals(Mode.LIMITED, kidPolicy().mode)
        assertEquals(1L, kidPolicy().rev) // one send, not two
    }

    @Test fun another_parent_wins_then_this_parent_can_redo(): Unit = runBlocking {
        val (mine, id) = paired()
        // Second parent pairs through add_parent and sets LIMITED while my phone is away.
        val otherT = FakeTransport(PARENT_OTHER).also { it.add(kid) }
        val other = controller(MemVaultStore(), otherT)
        other.setParentName("אבא")
        val code = mine.addParent(id) as AddParentResult.Code
        val otherId = (other.pair(code.pairingText) as PairResult.Paired).childId
        kid.reachable = false
        mine.applyChange(id, PolicyDraft(Mode.PARTIAL, listOf("com.whatsapp"), emptyList()))
        kid.reachable = true
        assertEquals(NetResult.OK, other.applyChange(otherId, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        // My retry sees a newer rev by another parent: theirs wins, mine is kept for a redo.
        assertEquals(NetResult.CONFLICT, mine.refresh(id))
        var child = mine.vault.value.child(id)!!
        assertNull(child.pending)
        assertEquals(Notice.CONFLICT, child.notice)
        assertEquals(Mode.PARTIAL, child.discarded!!.mode)
        assertEquals(Mode.LIMITED, child.known!!.policy.mode)
        assertEquals(PARENT_OTHER, child.known!!.policy.setBy)
        assertEquals(Mode.LIMITED, kidPolicy().mode)
        // Redo, on top of the kid's current rev.
        assertEquals(NetResult.OK, mine.redoDiscarded(id))
        assertEquals(Mode.PARTIAL, kidPolicy().mode)
        assertEquals(2L, kidPolicy().rev)
        child = mine.vault.value.child(id)!!
        assertNull(child.discarded); assertNull(child.notice)
    }

    @Test fun lost_set_policy_reply_is_reconciled_without_a_second_write(): Unit = runBlocking {
        val (c, id) = paired()
        kid.dropReplyTo = "set_policy" // the kid applies it, but its answer never arrives
        assertEquals(NetResult.BROKEN, c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        assertEquals(Mode.LIMITED, kidPolicy().mode) // applied on the kid…
        val child = c.vault.value.child(id)!!
        assertNotNull(child.pending) // …but NOT shown as applied here
        assertEquals(Mode.FULL, child.known!!.policy.mode)
        // Next retry: state shows rev 1 set by this phone with the same rules → done, nothing re-sent.
        kid.requests.clear()
        now += 1000
        assertEquals(0, c.retryDue())
        assertEquals(listOf("state"), kid.requests)
        assertNull(c.vault.value.child(id)!!.pending)
        assertEquals(Mode.LIMITED, c.vault.value.child(id)!!.known!!.policy.mode)
        assertEquals(1L, kidPolicy().rev)
    }

    @Test fun kid_that_cannot_save_keeps_the_change_pending(): Unit = runBlocking {
        val (c, id) = paired()
        kid.storage.failWrites = true
        assertEquals(NetResult.KID_ERROR, c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        val child = c.vault.value.child(id)!!
        assertNotNull(child.pending)
        assertEquals(Notice.KID_COULD_NOT_SAVE, child.notice)
        assertEquals(Mode.FULL, child.known!!.policy.mode)
        kid.storage.failWrites = false
        now += 1000
        c.retryDue()
        assertEquals(Mode.LIMITED, c.vault.value.child(id)!!.known!!.policy.mode)
        assertNull(c.vault.value.child(id)!!.pending)
        assertNull(c.vault.value.child(id)!!.notice) // the "could not save" notice clears on success
    }

    @Test fun kid_that_forgot_this_phone_blocks_retries_and_says_so(): Unit = runBlocking {
        val (c, id) = paired()
        kid.parents.list.clear()
        assertEquals(NetResult.NOT_PAIRED, c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())))
        val child = c.vault.value.child(id)!!
        assertEquals(Notice.NOT_PAIRED_ANYMORE, child.notice)
        assertTrue(child.pending!!.blocked)
        assertNull(c.nextRetryAt())
        val opens = transport.opens
        now += 1_000_000; c.retryDue()
        assertEquals(opens, transport.opens)
        // Pairing again (new code from the kid) unblocks it and the retry goes through.
        assertTrue(c.pair(kid.pairingText()) is PairResult.Paired)
        assertFalse(c.vault.value.child(id)!!.pending!!.blocked)
        c.retryDue()
        assertEquals(Mode.LIMITED, kidPolicy().mode)
    }

    @Test fun policy_reset_on_the_kid_is_reported_and_reapplied_only_on_tap(): Unit = runBlocking {
        val (c, id) = paired()
        val rules = PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אבא", "+972501234567")))
        c.applyChange(id, rules)
        // The kid's storage became unreadable: it answers state with UNPAIRED (rev 0, FULL, setBy "").
        val fresh = FakeKid().also { it.parents.list += kid.parents.list }
        transport.kids[KID_ID] = fresh
        fresh.requests.clear()
        c.refresh(id)
        var child = c.vault.value.child(id)!!
        assertEquals(Notice.POLICY_RESET, child.notice)
        assertEquals(Mode.FULL, child.known!!.policy.mode)
        assertEquals(Mode.LIMITED, child.lostPolicy!!.mode)
        assertEquals(listOf("state"), fresh.requests) // nothing re-applied silently
        // Later refreshes keep the offer and send nothing.
        c.refresh(id)
        assertEquals(listOf("state", "state"), fresh.requests)
        // One tap: sent with rev = kid rev + 1.
        assertEquals(NetResult.OK, c.reapplyLost(id))
        assertEquals(1L, fresh.policies.current().rev)
        assertEquals(Mode.LIMITED, fresh.policies.current().mode)
        assertEquals(rules.contacts, fresh.policies.current().contacts)
        child = c.vault.value.child(id)!!
        assertNull(child.lostPolicy); assertNull(child.notice); assertNull(child.pending)
    }

    @Test fun dismissing_the_reset_notice_drops_the_offer(): Unit = runBlocking {
        val (c, id) = paired()
        c.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList()))
        transport.kids[KID_ID] = FakeKid().also { it.parents.list += kid.parents.list }
        c.refresh(id)
        c.dismissNotice(id)
        assertNull(c.vault.value.child(id)!!.lostPolicy)
        assertEquals(NetResult.NO_CHILD, c.reapplyLost(id))
    }

    @Test fun reset_already_fixed_by_another_parent_is_a_distinct_explicit_choice(): Unit = runBlocking {
        val (mine, id) = paired()
        mine.applyChange(id, PolicyDraft(Mode.LIMITED, emptyList(), emptyList())) // I saw rev 1
        mine.applyChange(id, PolicyDraft(Mode.PARTIAL, listOf("com.whatsapp"), emptyList())) // rev 2
        // Kid loses its settings; the OTHER parent (already pinned) sets FULL->LIMITED first: rev 1.
        val fresh = FakeKid().also { it.parents.list += kid.parents.list }
        fresh.parents.list += com.fire17.parentcontrol.core.PinnedParent(PARENT_OTHER, "אבא", T0)
        fresh.policies.propose(Policy(1, Mode.LIMITED, emptyList(), emptyList(), "", 0), PARENT_OTHER, T0)
        transport.kids[KID_ID] = fresh
        fresh.requests.clear()
        mine.refresh(id)
        val child = mine.vault.value.child(id)!!
        assertEquals(Notice.POLICY_RESET_SET_BY_OTHER, child.notice)
        assertEquals(Mode.PARTIAL, child.lostPolicy!!.mode) // my old rules, for the side-by-side view
        assertEquals(Mode.LIMITED, child.known!!.policy.mode) // the other parent's fresh choice
        assertEquals(listOf("state"), fresh.requests)
        // Only an explicit re-apply overwrites it, with rev = kid rev + 1.
        assertEquals(NetResult.OK, mine.reapplyLost(id))
        assertEquals(2L, fresh.policies.current().rev)
        assertEquals(Mode.PARTIAL, fresh.policies.current().mode)
    }

    @Test fun already_paired_without_a_known_name_stores_empty_never_shown_and_rename_is_local(): Unit = runBlocking {
        val c = controller(); c.setParentName("אבא")
        val text = kid.pairingText()
        kid.dropNextReply = true
        c.pair(text)
        val id = (c.pair(text) as PairResult.Paired).childId
        assertEquals("", c.vault.value.child(id)!!.name) // the UI shows the default label for ""
        assertTrue(c.renameChild(id, "נועה"))
        assertFalse(c.renameChild(id, "   "))
        assertEquals("נועה", c.vault.value.child(id)!!.name)
        kid.requests.clear()
        c.renameChild(id, "נועה הקטנה")
        assertTrue(kid.requests.isEmpty()) // local only
        // Pairing again keeps the parent's own name for the child.
        c.pair(kid.pairingText())
        assertEquals("נועה הקטנה", c.vault.value.child(id)!!.name)
    }

    @Test fun unreadable_saved_data_is_never_overwritten_until_the_parent_starts_over() {
        val s = MemVaultStore("garbage")
        val c = controller(s)
        assertTrue(c.unreadableAtStart.value)
        assertTrue(c.vault.value.children.isEmpty())
        c.setParentName("אמא")
        assertTrue(runCatching { c.secretKey { ByteArray(32) { 1 } } }.isFailure) // no throwaway key
        assertEquals("garbage", s.text) // every save blocked
        assertFalse(c.retrySave())
        // "Try again": still unreadable.
        assertFalse(c.retryLoad())
        assertTrue(c.unreadableAtStart.value)
        // "Start over" (confirmed): old file moved aside, never deleted; fresh vault saved.
        assertTrue(c.startOver())
        assertEquals("garbage", s.quarantined)
        assertFalse(c.unreadableAtStart.value)
        assertEquals(Vault.EMPTY, c.vault.value)
        c.setParentName("אמא")
        assertEquals("אמא", VaultCodec.decode(s.text!!).parentName)
    }

    @Test fun try_again_recovers_when_the_data_becomes_readable() {
        val good = MemVaultStore().also { it.save(com.fire17.parentcontrol.parent.logic.Vault(parentName = "אמא")) }.text
        val s = MemVaultStore("garbage")
        val c = controller(s)
        assertTrue(c.unreadableAtStart.value)
        s.text = good
        assertTrue(c.retryLoad())
        assertEquals("אמא", c.vault.value.parentName)
        assertFalse(c.unreadableAtStart.value)
        assertNull(s.quarantined)
    }

    @Test fun kid_closing_an_idle_session_does_not_matter_one_connection_per_action(): Unit = runBlocking {
        val (c, id) = paired()
        val before = transport.opens
        c.refresh(id); c.apps(id); c.refresh(id)
        assertEquals(before + 3, transport.opens)
    }

    @Test fun same_rules_as_the_kid_send_nothing(): Unit = runBlocking {
        val (c, id) = paired()
        val opens = transport.opens
        assertEquals(NetResult.OK, c.applyChange(id, PolicyDraft(Mode.FULL, emptyList(), emptyList())))
        assertEquals(opens, transport.opens)
    }

    // ------------------------------------------------------------ apps, icons, PIN, second parent

    @Test fun apps_and_icons_in_memory(): Unit = runBlocking {
        val (c, id) = paired()
        val apps = (c.apps(id) as AppsResult.Ok).apps
        assertEquals(setOf("com.whatsapp", "com.android.chrome"), apps.map { it.pkg }.toSet())
        val got = mutableListOf<String>()
        assertEquals(NetResult.OK, c.loadIcons(id, apps.map { it.pkg } + "com.gone") { got += it })
        assertEquals(setOf("com.whatsapp", "com.android.chrome"), got.toSet())
        assertNotNull(c.icons.get(id, "com.whatsapp"))
        assertFalse(store.text!!.contains("png")) // never persisted
        val opens = transport.opens
        c.loadIcons(id, listOf("com.whatsapp")) {}
        assertEquals(opens, transport.opens) // cached
    }

    @Test fun pin_is_hashed_before_sending(): Unit = runBlocking {
        val (c, id) = paired()
        assertEquals(NetResult.OK, c.setPin(id, "4821"))
        val h = kid.pinHash!!
        assertFalse(h.contains("4821"))
        assertTrue(PinHash.verify("4821", h))
        assertEquals(NetResult.REJECTED, c.setPin(id, "12"))
    }

    @Test fun add_parent_text_carries_a_fresh_code_and_no_direct_addresses(): Unit = runBlocking {
        val (c, id) = paired()
        kid.addr = com.fire17.parentcontrol.core.KidAddr("https://relay.example.org/", listOf("10.0.0.2:4433"))
        c.refresh(id)
        val r = c.addParent(id) as AddParentResult.Code
        val p = PairingPayload.parse(r.pairingText)
        assertEquals(KID_ID, p.nodeId)
        assertEquals(kid.session.activeCode(), p.code)
        assertEquals("https://relay.example.org/", p.addr.relayUrl)
        assertTrue(p.addr.directAddresses.isEmpty())
        assertFalse(r.toString().contains(KID_ID))
    }

    @Test fun offline_phone_is_reported_as_offline(): Unit = runBlocking {
        val (c, id) = paired()
        transport.offline = true
        assertEquals(NetResult.OFFLINE, c.refresh(id))
        assertTrue(c.apps(id) is AppsResult.Failed)
    }

    @Test fun failed_save_keeps_state_in_memory_and_retries(): Unit = runBlocking {
        val (c, _) = paired()
        store.failSaves = true
        c.setParentName("אבא")
        assertTrue(c.storageProblem.value)
        assertEquals("אבא", c.vault.value.parentName) // kept in memory
        assertFalse(c.retrySave())
        store.failSaves = false
        assertTrue(c.retrySave())
        assertFalse(c.storageProblem.value)
        assertEquals("אבא", VaultCodec.decode(store.text!!).parentName)
    }

    @Test fun secret_key_is_created_once() {
        val c = controller()
        var gens = 0
        val k1 = c.secretKey { gens++; ByteArray(32) { 7 } }
        val k2 = controller(MemVaultStore(store.text)).secretKey { gens++; ByteArray(32) { 9 } }
        assertTrue(k1.contentEquals(k2))
        assertEquals(1, gens)
    }
}
