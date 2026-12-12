package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppSwitcherTest {
    private val homes = setOf("com.sec.android.app.launcher", "com.google.android.apps.nexuslauncher")
    private val recents = "com.android.quickstep.RecentsActivity"

    @Test fun `not blocked by default`() {
        assertFalse(AppSwitcher.decodeBlock(null))
        for (bad in listOf("", "0", "true", " 1", "block")) assertFalse("'$bad'", AppSwitcher.decodeBlock(bad))
        assertTrue(AppSwitcher.decodeBlock(AppSwitcher.BLOCK))
    }

    @Test fun `with the switch off the switcher screen is let through`() {
        for (h in homes) assertTrue(h, AppSwitcher.allows(false, h, recents, homes))
    }

    @Test fun `with the switch on it is not`() {
        for (h in homes) assertFalse(h, AppSwitcher.allows(true, h, recents, homes))
    }

    @Test fun `only the switcher screen of a home-screen app, nothing else`() {
        // the other launcher's own home screen is NOT the switcher
        assertFalse(AppSwitcher.allows(false, homes.first(), "com.android.launcher3.uioverrides.QuickstepLauncher", homes))
        assertFalse(AppSwitcher.allows(false, homes.first(), null, homes))
        assertFalse(AppSwitcher.allows(false, null, recents, homes))
        // an ordinary app cannot pass by naming an activity "Recents"
        assertFalse(AppSwitcher.allows(false, "com.evil.app", "com.evil.RecentsActivity", homes))
        assertFalse(AppSwitcher.allows(false, "com.android.settings", recents, homes))
        assertFalse(AppSwitcher.allows(false, homes.first(), recents, emptySet()))
    }

    @Test fun `the class name is matched on its last part, any letter case`() {
        assertTrue(AppSwitcher.isSwitcher(homes.first(), "com.maker.launcher.recents.RECENTSScreen", homes))
        assertFalse(AppSwitcher.isSwitcher(homes.first(), "com.maker.recents.HomeActivity", homes))
    }
}
