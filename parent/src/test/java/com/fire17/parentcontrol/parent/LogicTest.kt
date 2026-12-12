package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.core.Contact
import com.fire17.parentcontrol.core.ErrorCode
import com.fire17.parentcontrol.core.Health
import com.fire17.parentcontrol.core.KidAddr
import com.fire17.parentcontrol.core.Limits
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import com.fire17.parentcontrol.core.AppInfo
import com.fire17.parentcontrol.parent.logic.AppsSelection
import com.fire17.parentcontrol.parent.logic.Backoff
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.ContactsEdit
import com.fire17.parentcontrol.parent.logic.HealthIssue
import com.fire17.parentcontrol.parent.logic.HealthMapper
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.KnownState
import com.fire17.parentcontrol.parent.logic.LockPolicy
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.ModeWarning
import com.fire17.parentcontrol.parent.logic.ModeWarnings
import com.fire17.parentcontrol.parent.logic.Overall
import com.fire17.parentcontrol.parent.logic.PairingInput
import com.fire17.parentcontrol.parent.logic.ParentName
import com.fire17.parentcontrol.parent.logic.PendingChange
import com.fire17.parentcontrol.parent.logic.PinInput
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import com.fire17.parentcontrol.parent.logic.Reconcile
import com.fire17.parentcontrol.parent.logic.SetBy
import com.fire17.parentcontrol.parent.logic.SetByMapper
import com.fire17.parentcontrol.parent.logic.Vault
import com.fire17.parentcontrol.parent.logic.VaultCodec
import com.fire17.parentcontrol.parent.net.DialTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {
    @Test fun grows_then_caps_without_jitter() {
        val b = Backoff(baseMs = 1000, maxMs = 10_000, jitterFraction = 0.0)
        assertEquals(listOf(1000L, 2000L, 4000L, 8000L, 10_000L, 10_000L), (0..5).map { b.delayMs(it) })
        assertEquals(10_000L, b.delayMs(1000))
        assertEquals(1000L, b.delayMs(-3))
    }

    @Test fun jitter_only_shortens_and_stays_in_bounds() {
        val b = Backoff(baseMs = 1000, maxMs = 10_000, jitterFraction = 0.2, random = { 0.999 })
        assertTrue(b.delayMs(0) in 800..1000)
        assertTrue(b.delayMs(10) in 8000..10_000)
    }
}

class ReconcileTest {
    private fun kid(rev: Long, mode: Mode, setBy: String, allow: List<String> = emptyList()) =
        Policy(rev, mode, allow, emptyList(), setBy, T0)

    private fun pending(mode: Mode, baseRev: Long, allow: List<String> = emptyList()) =
        PendingChange(PolicyDraft(mode, allow, emptyList()), baseRev, T0)

    @Test fun sends_with_rev_last_seen_plus_one() {
        val plan = Reconcile.plan(pending(Mode.PARTIAL, 4), kid(4, Mode.FULL, PARENT_ME), PARENT_ME)
        val send = plan as Reconcile.Plan.Send
        assertEquals(5L, send.policy.rev)
        assertEquals(Mode.PARTIAL, send.policy.mode)
    }

    @Test fun already_applied_when_kid_has_the_same_rules() {
        assertEquals(Reconcile.Plan.AlreadyApplied, Reconcile.plan(pending(Mode.LIMITED, 4), kid(5, Mode.LIMITED, PARENT_ME), PARENT_ME))
        // Same rules set by someone else: nothing to do either.
        assertEquals(Reconcile.Plan.AlreadyApplied, Reconcile.plan(pending(Mode.LIMITED, 4), kid(5, Mode.LIMITED, PARENT_OTHER), PARENT_ME))
    }

    @Test fun newer_rev_from_another_parent_wins() {
        val plan = Reconcile.plan(pending(Mode.PARTIAL, 4), kid(5, Mode.LIMITED, PARENT_OTHER), PARENT_ME)
        assertTrue(plan is Reconcile.Plan.Conflict)
    }

    @Test fun newer_rev_from_this_phone_is_not_a_conflict() {
        // Our own earlier change applied (reply lost), then the parent edited again.
        val plan = Reconcile.plan(pending(Mode.PARTIAL, 4), kid(5, Mode.LIMITED, PARENT_ME), PARENT_ME)
        assertEquals(6L, (plan as Reconcile.Plan.Send).policy.rev)
    }

    @Test fun unknown_own_id_treats_newer_rev_as_conflict() {
        assertTrue(Reconcile.plan(pending(Mode.PARTIAL, 4), kid(5, Mode.LIMITED, PARENT_ME), null) is Reconcile.Plan.Conflict)
    }

    @Test fun result_is_judged_from_the_kid_reply_only() {
        val d = PolicyDraft(Mode.PARTIAL, listOf("com.whatsapp"), emptyList())
        val sent = d.toPolicy(5)
        assertEquals(Reconcile.Result.APPLIED, Reconcile.result(sent, d, kid(5, Mode.PARTIAL, PARENT_ME, listOf("com.whatsapp"))))
        assertEquals(Reconcile.Result.CONFLICT, Reconcile.result(sent, d, kid(5, Mode.LIMITED, PARENT_OTHER)))
        assertEquals(Reconcile.Result.CONFLICT, Reconcile.result(sent, d, kid(7, Mode.FULL, PARENT_OTHER)))
        assertEquals(Reconcile.Result.NOT_SAVED, Reconcile.result(sent, d, kid(4, Mode.FULL, PARENT_ME)))
    }

    @Test fun error_effects() {
        assertEquals(Reconcile.ErrorEffect.STOP_NOT_PAIRED, Reconcile.onError(ErrorCode.AUTH))
        assertEquals(Reconcile.ErrorEffect.DROP_REJECTED, Reconcile.onError(ErrorCode.BAD_REQUEST))
        assertEquals(Reconcile.ErrorEffect.RETRY_LATER, Reconcile.onError(ErrorCode.INTERNAL))
        assertEquals(Reconcile.ErrorEffect.RETRY_LATER, Reconcile.onError(ErrorCode.NOT_FOUND))
    }

    @Test fun apply_state_keeps_the_lost_rules_on_a_regress() {
        val before = Child("c", "n", KID_ID, known = KnownState(kid(5, Mode.LIMITED, PARENT_ME), 1, Health.NONE, "1"))
        val st = com.fire17.parentcontrol.core.Reply.State(Policy.UNPAIRED, 1, Health.NONE, "1")
        val after = Reconcile.applyState(before, st)
        assertEquals(Notice.POLICY_RESET, after.notice)
        assertEquals(Mode.LIMITED, after.lostPolicy!!.mode)
        assertEquals(0L, after.known!!.policy.rev)
        // Same rev again: no new reset, offer kept.
        val again = Reconcile.applyState(after.copy(notice = null), st)
        assertNull(again.notice); assertEquals(Mode.LIMITED, again.lostPolicy!!.mode)
        // First state ever (nothing seen before): never a reset.
        assertNull(Reconcile.applyState(before.copy(known = null), st).notice)
        // A kid that answers state accepts us again.
        assertNull(Reconcile.applyState(before.copy(notice = Notice.NOT_PAIRED_ANYMORE), com.fire17.parentcontrol.core.Reply.State(kid(5, Mode.LIMITED, PARENT_ME), 1, Health.NONE, "1")).notice)
    }

    @Test fun reset_detection_and_reschedule() {
        assertTrue(Reconcile.isReset(kid(5, Mode.LIMITED, PARENT_ME), kid(0, Mode.FULL, "")))
        assertFalse(Reconcile.isReset(null, kid(0, Mode.FULL, "")))
        val b = Backoff(baseMs = 1000, maxMs = 8000, jitterFraction = 0.0)
        val p = Reconcile.reschedule(pending(Mode.FULL, 1), T0, b)
        assertEquals(1, p.attempts); assertEquals(T0 + 1000, p.nextAttemptAt)
        assertEquals(T0 + 2000, Reconcile.reschedule(p, T0, b).nextAttemptAt)
    }

    @Test fun draft_comparison_ignores_order_and_number_format() {
        val d = PolicyDraft(Mode.LIMITED, listOf("b.b", "a.a"), listOf(Contact("אבא", "050-1234567")))
        val p = Policy(3, Mode.LIMITED, listOf("a.a", "b.b"), listOf(Contact("אבא", "+972501234567")), PARENT_ME, T0)
        assertTrue(d.sameAs(p))
        assertFalse(d.withMode(Mode.PARTIAL).sameAs(p))
    }

    @Test fun set_by_mapping() {
        assertEquals(SetBy.NOBODY, SetByMapper.of(Policy.UNPAIRED, PARENT_ME))
        assertEquals(SetBy.ME, SetByMapper.of(kid(1, Mode.FULL, PARENT_ME), PARENT_ME))
        assertEquals(SetBy.OTHER_PARENT, SetByMapper.of(kid(1, Mode.FULL, PARENT_OTHER), PARENT_ME))
    }
}

class HealthMapperTest {
    private val all = Health(true, true, true, true, true, true)

    @Test fun all_granted_is_ok() {
        assertEquals(Overall.OK, HealthMapper.overall(HealthMapper.lines(all, Mode.LIMITED, 1)))
    }

    @Test fun missing_call_redirection_is_critical_only_in_limited() {
        val h = all.copy(callRedirection = false)
        val limited = HealthMapper.lines(h, Mode.LIMITED, 1)
        assertEquals(listOf(HealthIssue.NO_CALL_REDIRECTION), limited.map { it.issue })
        assertEquals(Impact.CRITICAL, limited.single().impact)
        assertEquals(Overall.CRITICAL, HealthMapper.overall(limited))
        assertEquals(Impact.INFO, HealthMapper.lines(h, Mode.PARTIAL, 1).single().impact)
        assertEquals(Overall.OK, HealthMapper.overall(HealthMapper.lines(h, Mode.FULL, 1)))
    }

    @Test fun not_default_home_is_critical_in_strict_modes_below_device_owner() {
        val h = all.copy(defaultHome = false)
        assertEquals(Impact.CRITICAL, HealthMapper.lines(h, Mode.PARTIAL, 1).single().impact)
        assertEquals(Impact.WEAKER, HealthMapper.lines(h, Mode.PARTIAL, 2).single().impact)
        assertEquals(Impact.INFO, HealthMapper.lines(h, Mode.FULL, 0).single().impact)
    }

    @Test fun mode_warnings_say_what_is_not_enforced() {
        assertEquals(emptyList<ModeWarning>(), ModeWarnings.of(Health.NONE, Mode.FULL, 0))
        assertEquals(emptyList<ModeWarning>(), ModeWarnings.of(all, Mode.LIMITED, 1))
        assertEquals(listOf(ModeWarning.CALLS_NOT_LIMITED), ModeWarnings.of(all.copy(callRedirection = false), Mode.LIMITED, 1))
        assertEquals(emptyList<ModeWarning>(), ModeWarnings.of(all.copy(callRedirection = false), Mode.PARTIAL, 1))
        assertEquals(listOf(ModeWarning.HIDE_ONLY), ModeWarnings.of(all.copy(overlay = false), Mode.PARTIAL, 0))
        assertEquals(listOf(ModeWarning.HIDE_ONLY), ModeWarnings.of(all.copy(usageAccess = false), Mode.LIMITED, 1))
        assertEquals(emptyList<ModeWarning>(), ModeWarnings.of(all.copy(usageAccess = false), Mode.LIMITED, 2))
        assertEquals(listOf(ModeWarning.NOT_HOME, ModeWarning.HIDE_ONLY, ModeWarning.CALLS_NOT_LIMITED), ModeWarnings.of(Health.NONE, Mode.LIMITED, 0))
    }

    @Test fun lines_sorted_most_serious_first() {
        val lines = HealthMapper.lines(Health.NONE, Mode.LIMITED, 1)
        assertEquals(6, lines.size)
        assertEquals(lines.sortedBy { it.impact.ordinal }, lines)
        assertEquals(Impact.CRITICAL, lines.first().impact)
    }
}

class EditorsTest {
    @Test fun contacts_are_normalized_and_validated() {
        val r = ContactsEdit.add(emptyList(), " אמא ", "050-123 4567") as ContactsEdit.Result.Ok
        assertEquals(Contact("אמא", "+972501234567"), r.contacts.single())
        assertEquals(ContactsEdit.Reason.DUPLICATE, (ContactsEdit.add(r.contacts, "אבא", "+972 50 123 4567") as ContactsEdit.Result.Error).reason)
        assertEquals(ContactsEdit.Reason.NUMBER_INVALID, (ContactsEdit.add(emptyList(), "x", "*21#") as ContactsEdit.Result.Error).reason)
        assertEquals(ContactsEdit.Reason.SHORT_NUMBER, (ContactsEdit.add(emptyList(), "x", "101") as ContactsEdit.Result.Error).reason)
        assertEquals(ContactsEdit.Reason.NAME_INVALID, (ContactsEdit.add(emptyList(), "   ", "0501234567") as ContactsEdit.Result.Error).reason)
        val full = (1..Limits.MAX_CONTACTS).map { Contact("p$it", "+97250000%04d".format(it)) }
        assertEquals(ContactsEdit.Reason.TOO_MANY, (ContactsEdit.add(full, "x", "0501234567") as ContactsEdit.Result.Error).reason)
        assertEquals(1, ContactsEdit.remove(r.contacts + Contact("ב", "+972501111111"), 0).size)
        assertEquals(1, ContactsEdit.remove(r.contacts, 7).size)
    }

    @Test fun app_selection_search_and_bulk() {
        val apps = listOf(AppInfo("com.whatsapp", "WhatsApp"), AppInfo("com.android.chrome", "Chrome"), AppInfo("org.x", ""))
        val rows = AppsSelection.rows(apps, setOf("com.whatsapp"), "")
        assertEquals(listOf("Chrome", "org.x", "WhatsApp"), rows.map { it.label })
        assertTrue(rows.single { it.pkg == "com.whatsapp" }.selected)
        val chromeOnly = AppsSelection.rows(apps, emptySet(), "chr")
        assertEquals(listOf("com.android.chrome"), chromeOnly.map { it.pkg })
        assertEquals(setOf("com.whatsapp", "com.android.chrome"), AppsSelection.selectAll(setOf("com.whatsapp"), chromeOnly))
        // select-none removes only what is visible; hidden selections stay.
        assertEquals(setOf("com.whatsapp"), AppsSelection.selectNone(setOf("com.whatsapp", "com.android.chrome"), chromeOnly))
        assertEquals(setOf("a.b"), AppsSelection.toggle(emptySet(), "a.b"))
        assertEquals(emptySet<String>(), AppsSelection.toggle(setOf("a.b"), "a.b"))
        assertEquals(listOf("a.a", "b.b"), AppsSelection.toAllowlist(setOf("b.b", "a.a")))
    }

    @Test fun pairing_text_parsing() {
        val ok = PairingInput.parse("  pcontrol:1:$KID_ID:ab3k9z  ") as PairingInput.Result.Ok
        assertEquals("AB3K9Z", ok.payload.code)
        assertEquals(KID_ID, ok.payload.nodeId)
        val inChat = PairingInput.parse("הנה הקוד: pcontrol:1:$KID_ID:AB3K9Z?relay=https%3A%2F%2Frelay.example.org%2F תודה")
        assertEquals("https://relay.example.org/", (inChat as PairingInput.Result.Ok).payload.addr.relayUrl)
        assertEquals(PairingInput.Reason.EMPTY, (PairingInput.parse("  ") as PairingInput.Result.Error).reason)
        assertEquals(PairingInput.Reason.NOT_A_PAIRING_TEXT, (PairingInput.parse("hello") as PairingInput.Result.Error).reason)
        assertEquals(PairingInput.Reason.OTHER_VERSION, (PairingInput.parse("pcontrol:2:$KID_ID:AB3K9Z") as PairingInput.Result.Error).reason)
        assertEquals(PairingInput.Reason.INVALID, (PairingInput.parse("pcontrol:1:short:AB3K9Z") as PairingInput.Result.Error).reason)
    }

    @Test fun pin_and_name_checks() {
        assertEquals(PinInput.Check.OK, PinInput.check("1234", "1234"))
        assertEquals(PinInput.Check.MISMATCH, PinInput.check("1234", "1235"))
        assertEquals(PinInput.Check.INVALID, PinInput.check("12a4", "12a4"))
        assertEquals(PinInput.Check.INVALID, PinInput.check("123", "123"))
        assertTrue(ParentName.isValid("אמא"))
        assertFalse(ParentName.isValid("  "))
        assertFalse(ParentName.isValid("x".repeat(Limits.MAX_NAME_LEN + 1)))
    }

    @Test fun lock_policy() {
        val l = LockPolicy(graceMs = 30_000)
        assertTrue(l.isLocked); assertTrue(l.needsAuthForChange(T0))
        l.onAuthenticated(T0)
        assertFalse(l.isLocked)
        assertFalse(l.needsAuthForChange(T0 + 29_000))
        assertTrue(l.needsAuthForChange(T0 + 31_000))
        assertTrue(l.needsAuthForChange(T0 - 1)) // clock went backwards: ask again
        l.onBackground()
        assertTrue(l.isLocked)
    }
}

class VaultCodecTest {
    private val child = Child(
        id = "c1", name = "נועה", nodeId = KID_ID, addr = KidAddr("https://relay.example.org/", listOf("10.0.0.2:4433")),
        known = KnownState(Policy(3, Mode.PARTIAL, listOf("com.whatsapp"), emptyList(), PARENT_ME, T0), 1, Health(true, false, true, true, false, false), "0.1.0"),
        pending = PendingChange(PolicyDraft(Mode.LIMITED, emptyList(), listOf(Contact("אבא", "+972501234567"))), 3, T0, attempts = 2, nextAttemptAt = T0 + 20_000),
        notice = Notice.CONFLICT,
        discarded = PolicyDraft(Mode.FULL, emptyList(), emptyList()),
    )
    private val vault = Vault(parentName = "אמא", myNodeId = PARENT_ME, secretKeyB64 = "c2VjcmV0", children = listOf(child))

    @Test fun round_trip() {
        assertEquals(vault, VaultCodec.decode(VaultCodec.encode(vault)))
        assertEquals(Vault.EMPTY, VaultCodec.decode(VaultCodec.encode(Vault.EMPTY)))
    }

    @Test fun a_damaged_child_is_dropped_not_the_vault() {
        val o = org.json.JSONObject(VaultCodec.encode(vault))
        o.getJSONArray("children").put(org.json.JSONObject().put("id", "broken"))
        val back = VaultCodec.decode(o.toString())
        assertEquals(listOf("c1"), back.children.map { it.id })
    }

    @Test(expected = IllegalArgumentException::class) fun garbage_is_reported() { VaultCodec.decode("not json") }

    @Test(expected = IllegalArgumentException::class) fun other_version_is_reported() { VaultCodec.decode("{\"v\":99}") }

    @Test fun secrets_never_appear_in_debug_strings() {
        for (s in listOf(vault.toString(), child.toString(), DialTarget(KID_ID, child.addr).toString())) {
            assertFalse(s, s.contains(KID_ID))
            assertFalse(s, s.contains("relay.example.org"))
            assertFalse(s, s.contains("10.0.0.2"))
            assertFalse(s, s.contains("c2VjcmV0"))
        }
    }

    @Test fun edit_base_prefers_pending() {
        assertEquals(Mode.LIMITED, child.editBase()!!.mode)
        assertEquals(Mode.PARTIAL, child.copy(pending = null).editBase()!!.mode)
        assertNull(child.copy(pending = null, known = null).editBase())
    }
}
