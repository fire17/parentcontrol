package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The button that opens the phone's own emergency-alert settings (the only place where KINDS can be
 * chosen). The app itself still decides by package only: no kind, no channel, no content.
 */
class AlertSettingsScreenTest {

    @Test fun `the AOSP settings activity name`() {
        assertEquals("com.android.cellbroadcastreceiver.CellBroadcastSettings", AlertSettingsScreen.ACTIVITY)
    }

    @Test fun `known alert packages come first, in the preferred order`() {
        val c = AlertSettingsScreen.candidates(EmergencyAlerts.KNOWN)
        assertEquals(AlertSettingsScreen.PREFERRED, c.take(AlertSettingsScreen.PREFERRED.size))
        assertEquals(EmergencyAlerts.KNOWN, c.toSet())
        assertEquals(c.size, c.toSet().size)
    }

    @Test fun `a maker's own alert app found on the phone is tried too, after the known ones`() {
        val c = AlertSettingsScreen.candidates(setOf("com.oem.cmas", "com.android.cellbroadcastreceiver.module"))
        assertEquals(listOf("com.android.cellbroadcastreceiver.module", "com.oem.cmas"), c)
    }

    @Test fun `only packages that are really alert apps are tried`() {
        assertEquals(emptyList<String>(), AlertSettingsScreen.candidates(emptySet()))
        assertEquals(emptyList<String>(), AlertSettingsScreen.candidates(setOf("", " ")))
        for (p in AlertSettingsScreen.PREFERRED) assertTrue(p, p in EmergencyAlerts.KNOWN)
    }

    @Test fun `the default stays hidden`() {
        assertFalse(AlertChoice.decode(null))
    }

    @Test fun `the listener still decides by package only - no kind, no channel`() {
        val src = File("src/main/java/com/fire17/parentcontrol/kid/KidNotificationGuard.kt").readText()
        for (b in listOf("channel", "Channel", "getChannelId", "category")) assertFalse("listener must not contain '$b'", src.contains(b))
        val safety = File("src/main/java/com/fire17/parentcontrol/kid/logic/Safety.kt").readText()
        assertFalse(safety.contains("getChannelId"))
        assertFalse(safety.contains("getNotification"))
    }

    // ---- the screen is let through only inside the parent-PIN window ----

    private val alertApps = EmergencyAlerts.KNOWN
    private val pkg = "com.android.cellbroadcastreceiver.module"

    @Test fun `inside the PIN window the alert settings screen is let through`() {
        assertTrue(AlertSettingsPass.allows(true, pkg, AlertSettingsScreen.ACTIVITY, alertApps))
    }

    @Test fun `without a PIN window it is not`() {
        assertFalse(AlertSettingsPass.allows(false, pkg, AlertSettingsScreen.ACTIVITY, alertApps))
    }

    @Test fun `only that one screen of an alert app, and nothing of any other app`() {
        assertFalse(AlertSettingsPass.allows(true, pkg, "com.android.cellbroadcastreceiver.CellBroadcastAlertDialog", alertApps))
        assertFalse(AlertSettingsPass.allows(true, pkg, null, alertApps))
        assertFalse(AlertSettingsPass.allows(true, null, AlertSettingsScreen.ACTIVITY, alertApps))
        assertFalse(AlertSettingsPass.allows(true, "com.android.settings", AlertSettingsScreen.ACTIVITY, alertApps))
        assertFalse(AlertSettingsPass.allows(true, "com.evil.app", AlertSettingsScreen.ACTIVITY, alertApps))
        assertFalse(AlertSettingsPass.allows(true, pkg, AlertSettingsScreen.ACTIVITY, emptySet()))
    }
}
