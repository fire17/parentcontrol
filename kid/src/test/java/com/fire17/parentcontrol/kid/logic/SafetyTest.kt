package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Government emergency alerts: the parent decides; the default is hidden (owner, 2026-12-02 17:28). */
class SafetyTest {
    private val own = "com.fire17.parentcontrol.kid"
    private val dialer = "com.android.dialer"
    private val alerts = EmergencyAlerts.KNOWN
    private fun always(show: Boolean) = AlwaysAllowed.of(own, dialer, AlertChoice.alwaysAllowedExtra(show, alerts))
    private val prot = ProtectedPackages.build(emptySet(), own, dialer)
    private val decider = GuardDecider()
    private fun policy(m: Mode) = Policy(1, m, emptyList(), emptyList(), "", 1)
    private fun guard(m: Mode, show: Boolean, pkg: String) =
        decider.decide(GuardInput(policy(m), always(show), prot, own, foreground = pkg, screenOn = true, callActive = false))

    // ---- the default: hidden ----

    @Test fun `nothing stored means hidden`() {
        assertFalse(AlertChoice.decode(null))
        for (bad in listOf("", "0", "true", " 1", "1\n", "show")) assertFalse("'$bad'", AlertChoice.decode(bad))
        assertTrue(AlertChoice.decode(AlertChoice.SHOW))
    }

    @Test fun `hidden adds nothing to the always-allowed set`() {
        assertEquals(emptySet<String>(), AlertChoice.alwaysAllowedExtra(false, alerts))
        for (p in alerts) assertFalse(p, p in always(false))
    }

    @Test fun `hidden - the alert screen is covered in partial and limited`() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) for (p in alerts) assertEquals("$m $p", GuardAction.BLOCK, guard(m, false, p))
    }

    @Test fun `hidden - the alert notice is closed in every mode, full included`() {
        for (p in alerts) assertTrue(p, AlertRule.hide(show = false, released = false, pkg = p, alertApps = alerts, clearable = true))
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) for (p in alerts) {
            assertTrue("$m $p", NotifRule.shouldHide(policy(m), always(false), prot, own, p, clearable = true))
        }
    }

    @Test fun `hidden never touches other apps, a released phone, or what cannot be cleared`() {
        assertFalse(AlertRule.hide(false, false, "com.whatsapp", alerts, true))
        assertFalse(AlertRule.hide(false, false, null, alerts, true))
        assertFalse(AlertRule.hide(false, released = true, pkg = alerts.first(), alertApps = alerts, clearable = true))
        assertFalse(AlertRule.hide(false, false, alerts.first(), alerts, clearable = false))
        assertFalse(AlertRule.hide(false, false, alerts.first(), emptySet(), true))
    }

    // ---- when the parent switches them on ----

    @Test fun `shown - the alert screen is never covered`() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) for (p in alerts) assertEquals("$m $p", GuardAction.NONE, guard(m, true, p))
    }

    @Test fun `shown - the alert notice is never closed`() {
        for (p in alerts) assertFalse(p, AlertRule.hide(show = true, released = false, pkg = p, alertApps = alerts, clearable = true))
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) for (p in alerts) {
            assertFalse("$m $p", NotifRule.shouldHide(policy(m), always(true), prot, own, p, clearable = true))
        }
    }

    // ---- in both cases ----

    @Test fun `alert apps are never paused, hidden or shown`() {
        for (show in listOf(false, true)) for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            val paused = OwnerPlan.toPause(decider, policy(m), always(show), prot, own, neverPause = alerts, launchable = alerts.toList())
            assertTrue("show=$show $m $paused", paused.isEmpty())
        }
    }

    @Test fun `calls and the dialer are untouched by this switch`() {
        for (show in listOf(false, true)) for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            assertEquals(GuardAction.NONE, guard(m, show, dialer))
            assertTrue(dialer in always(show))
        }
    }

    @Test fun `settings stays protected even if it shows up among the alert apps`() {
        val withSettings = AlwaysAllowed.of(own, dialer, alerts + "com.android.settings")
        val input = GuardInput(policy(Mode.PARTIAL), withSettings, prot, own, foreground = "com.android.settings", screenOn = true, callActive = false)
        assertEquals(GuardAction.BLOCK, decider.decide(input))
    }
}
