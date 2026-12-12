package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GuardLogicTest {
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)
    private val d = GuardDecider()

    private fun input(mode: Mode, fg: String?, allow: List<String> = emptyList(), screenOn: Boolean = true, call: Boolean = false) =
        GuardInput(policy(mode, allow = allow), always, prot, OWN, fg, screenOn, call)

    @Test fun fullBlocksNothingIncludingSettingsAndStore() {
        for (p in listOf("com.android.settings", "com.android.vending", "com.android.packageinstaller", "com.random.game"))
            assertEquals(p, GuardAction.NONE, d.decide(input(Mode.FULL, p)))
    }

    @Test fun partialBlocksUnlistedAndProtected() {
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.PARTIAL, "com.random.game")))
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.PARTIAL, "com.android.settings")))
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.PARTIAL, "com.android.vending")))
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.PARTIAL, "com.android.packageinstaller")))
        assertEquals(GuardAction.NONE, d.decide(input(Mode.PARTIAL, "com.whatsapp", allow = listOf("com.whatsapp"))))
    }

    @Test fun partialAllowsProtectedWhenAllowlisted() {
        assertEquals(GuardAction.NONE, d.decide(input(Mode.PARTIAL, "com.android.vending", allow = listOf("com.android.vending"))))
    }

    @Test fun limitedBlocksProtectedEvenIfAllowlisted() {
        // core ignores the allowlist in LIMITED; protected packages follow the same rule.
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.LIMITED, "com.android.settings", allow = listOf("com.android.settings"))))
        assertEquals(GuardAction.BLOCK, d.decide(input(Mode.LIMITED, "com.whatsapp", allow = listOf("com.whatsapp"))))
    }

    @Test fun alwaysAllowedNeverBlockedInAnyMode() {
        for (m in Mode.entries) for (p in listOf(OWN, DIALER, "com.android.systemui", "com.android.server.telecom", "com.android.phone", "com.android.emergency"))
            assertEquals("$m $p", GuardAction.NONE, d.decide(input(m, p)))
    }

    @Test fun protectedSetCanNeverContainTheAlwaysAllowedCore() {
        val p = ProtectedPackages.build(setOf("com.android.phone", DIALER, OWN, "com.android.systemui", "com.oem.store"), OWN, DIALER)
        assertFalse("com.android.phone" in p)
        assertFalse(DIALER in p)
        assertFalse(OWN in p)
        assertFalse("com.android.systemui" in p)
        assertTrue("com.oem.store" in p)
        assertTrue("com.android.settings" in p)
    }

    @Test fun neverActsDuringCallOrScreenOff() {
        assertEquals(GuardAction.NONE, d.decide(input(Mode.LIMITED, "com.random.game", call = true)))
        assertEquals(GuardAction.NONE, d.decide(input(Mode.LIMITED, "com.random.game", screenOn = false)))
    }

    @Test fun unknownForegroundIsNotBlocked() {
        assertEquals(GuardAction.NONE, d.decide(input(Mode.LIMITED, null)))
        assertEquals(GuardAction.NONE, d.decide(input(Mode.LIMITED, " ")))
    }

    private val grant = "com.android.permissioncontroller.permission.ui.GrantPermissionsActivity"
    private val gpc = "com.google.android.permissioncontroller"

    private fun dialog(mode: Mode, pkg: String, cls: String?, under: String?, allow: List<String> = emptyList()) =
        GuardInput(policy(mode, allow = allow), always, prot, OWN, pkg, true, false, cls, under)

    @Test fun permissionDialogOfAllowedAppPassesInPartial() {
        assertEquals(GuardAction.NONE, d.decide(dialog(Mode.PARTIAL, gpc, grant, "com.whatsapp", listOf("com.whatsapp"))))
    }

    @Test fun permissionDialogOverBlockedOrUnknownAppIsBlocked() {
        assertEquals(GuardAction.BLOCK, d.decide(dialog(Mode.PARTIAL, gpc, grant, "com.random.game")))
        assertEquals(GuardAction.BLOCK, d.decide(dialog(Mode.PARTIAL, gpc, grant, null)))
    }

    @Test fun otherPermissionControllerScreensStayBlocked() {
        // e.g. the app-permissions settings page in the same package
        assertEquals(GuardAction.BLOCK, d.decide(dialog(Mode.PARTIAL, gpc,
            "com.android.permissioncontroller.permission.ui.ManagePermissionsActivity", "com.whatsapp", listOf("com.whatsapp"))))
        assertEquals(GuardAction.BLOCK, d.decide(dialog(Mode.PARTIAL, gpc, null, "com.whatsapp", listOf("com.whatsapp"))))
    }

    @Test fun chooserPassesOverAllowedAppAndOverOwnHome() {
        assertEquals(GuardAction.NONE, d.decide(dialog(Mode.PARTIAL, "android", "com.android.internal.app.ResolverActivity", "com.whatsapp", listOf("com.whatsapp"))))
        assertEquals(GuardAction.NONE, d.decide(dialog(Mode.LIMITED, "com.android.intentresolver", "com.android.intentresolver.ChooserActivity", OWN)))
        assertEquals(GuardAction.BLOCK, d.decide(dialog(Mode.PARTIAL, "android", "com.android.internal.app.ResolverActivity", "com.random.game")))
    }

    @Test fun trackerUnderneathSkipsDialogs() {
        val tr = ForegroundTracker()
        tr.onResumed("com.whatsapp", 1, "com.whatsapp.Main")
        tr.onResumed(gpc, 2, grant)
        assertEquals(gpc, tr.current)
        assertEquals(grant, tr.currentClass)
        assertEquals("com.whatsapp", tr.underneath)
        tr.onResumed(gpc, 3, "com.android.permissioncontroller.permission.ui.ManagePermissionsActivity")
        assertEquals(gpc, tr.underneath)
    }

    @Test fun throttleFiresOncePerCooldownPerPackage() {
        val t = GuardThrottle(1_000)
        assertTrue(t.shouldFire("a", 0))
        assertFalse(t.shouldFire("a", 500))
        assertTrue(t.shouldFire("b", 600))
        assertTrue(t.shouldFire("a", 700))
        assertTrue(t.shouldFire("a", 1_800))
        t.reset()
        assertTrue(t.shouldFire("a", 1_801))
    }

    @Test fun trackerKeepsNewestAndIgnoresOlderEvents() {
        val tr = ForegroundTracker()
        assertNull(tr.current)
        tr.onResumed("a", 10)
        tr.onResumed("b", 20)
        tr.onResumed("c", 15) // overlapping poll: older event ignored
        assertEquals("b", tr.current)
        tr.onResumed(null, 30)
        assertEquals("b", tr.current)
        tr.clear()
        assertNull(tr.current)
    }

    @Test fun clockMovedBackDoesNotBlindTheTrackerAcrossPolls() {
        val tr = ForegroundTracker()
        tr.startBatch(); tr.onResumed("a", 1_000_000)
        tr.startBatch(); tr.onResumed("b", 5) // next poll, clock moved back
        assertEquals("b", tr.current)
        tr.startBatch() // empty poll keeps the last known foreground
        assertEquals("b", tr.current)
    }

    @Test fun callStateTreatsEveryNonNormalAudioModeAsACall() {
        assertFalse(CallState.isCallActive(0))
        for (m in listOf(1, 2, 3, 4, 5, -1, -2)) assertTrue("$m", CallState.isCallActive(m))
    }
}
