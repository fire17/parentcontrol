package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.AlwaysAllowed
import com.fire17.parentcontrol.core.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class NotifRuleTest {
    private val always = AlwaysAllowed.of(OWN, DIALER)
    private val prot = ProtectedPackages.build(emptySet(), OWN, DIALER)

    private fun hide(mode: Mode, pkg: String?, allow: List<String> = emptyList(), clearable: Boolean = true) =
        NotifRule.shouldHide(policy(mode, allow = allow), always, prot, OWN, pkg, clearable)

    @Test fun fullHidesNothing() {
        for (p in listOf("com.random.game", "com.android.settings", "com.android.vending", "com.whatsapp"))
            assertFalse(p, hide(Mode.FULL, p))
    }

    @Test fun releasedPhoneHidesNothing() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            val enforced = Released.enforced(policy(m), released = true)
            assertFalse(NotifRule.shouldHide(enforced, always, prot, OWN, "com.random.game", true))
        }
    }

    @Test fun partialHidesUnlistedKeepsListed() {
        assertTrue(hide(Mode.PARTIAL, "com.random.game"))
        assertFalse(hide(Mode.PARTIAL, "com.whatsapp", allow = listOf("com.whatsapp")))
    }

    @Test fun limitedHidesEverythingNotAlwaysAllowed() {
        assertTrue(hide(Mode.LIMITED, "com.random.game"))
        assertTrue(hide(Mode.LIMITED, "com.whatsapp", allow = listOf("com.whatsapp"))) // LIMITED ignores the allowlist
    }

    @Test fun protectedFollowTheGuardRule() {
        assertTrue(hide(Mode.PARTIAL, "com.android.settings"))
        assertFalse(hide(Mode.PARTIAL, "com.android.settings", allow = listOf("com.android.settings")))
        assertTrue(hide(Mode.LIMITED, "com.android.vending", allow = listOf("com.android.vending")))
    }

    @Test fun neverOwnDialerSystemOrEmergency() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED))
            for (p in listOf(OWN, DIALER) + AlwaysAllowed.SYSTEM_PACKAGES)
                assertFalse("$m $p", hide(m, p))
    }

    @Test fun neverAnythingInTheAlwaysAllowedSet() {
        val withExtra = AlwaysAllowed.of(OWN, DIALER, setOf("com.oem.cellbroadcast"))
        assertFalse(NotifRule.shouldHide(policy(Mode.LIMITED), withExtra, prot, OWN, "com.oem.cellbroadcast", true))
    }

    @Test fun neverOngoingOrNotClearable() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) assertFalse(hide(m, "com.random.game", clearable = false))
    }

    @Test fun blankOrMissingPackageIsLeftAlone() {
        assertFalse(hide(Mode.LIMITED, null))
        assertFalse(hide(Mode.LIMITED, ""))
        assertFalse(hide(Mode.LIMITED, "  "))
    }

    @Test fun sameAnswerAsTheBlockScreenRule() {
        val d = GuardDecider()
        val pkgs = listOf("com.random.game", "com.whatsapp", "com.android.settings", "com.android.vending", "com.android.chrome")
        for (m in Mode.values()) for (p in pkgs) {
            val pol = policy(m, allow = listOf("com.whatsapp", "com.android.settings"))
            assertEquals("$m $p", !d.isAllowed(pol, always, prot, p), NotifRule.shouldHide(pol, always, prot, OWN, p, true))
        }
    }

    // ---- privacy, enforced on the SOURCE TEXT of the listener --------------------------------

    private val guardSource = File("src/main/java/com/fire17/parentcontrol/kid/KidNotificationGuard.kt")

    @Test fun listenerNeverReadsContentLogsOrStores() {
        val lines = guardSource.readLines()
        val imports = lines.filter { it.trimStart().startsWith("import ") }
        // The only imports allowed from the notification packages: the service base and the item type.
        val notifImports = imports.filter { it.contains(".notification") || Regex("\\bNotification\\b").containsMatchIn(it) }.map { it.trim() }.toSet()
        assertEquals(
            setOf(
                "import android.service.notification.NotificationListenerService",
                "import android.service.notification.StatusBarNotification",
            ),
            notifImports,
        )
        // Everything except import/package lines, comments INCLUDED (no escape through a comment).
        val body = lines.filterNot { it.trimStart().startsWith("import ") || it.trimStart().startsWith("package ") }.joinToString("\n")
        val banned = listOf(
            ".notification", "getNotification", "extras", "EXTRA_", "RemoteInput", "tickerText",
            "actions", "contentIntent", "Ranking", "Log.", "println", "SharedPreferences", "java.io", "transport",
        )
        for (b in banned) assertFalse("KidNotificationGuard.kt must not contain '$b'", body.contains(b))
        assertFalse("android.app.Notification class must not be used", Regex("\\bNotification\\b").containsMatchIn(body))
    }

    @Test fun listenerDeclaredBoundOnlyBySystemAndNoNewPermission() {
        val xml = File("src/main/AndroidManifest.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        val block = Regex("<service[^>]*android:name=\"\\.KidNotificationGuard\"[\\s\\S]*?</service>").find(xml)?.value
        assertTrue("listener service missing", block != null)
        assertTrue(block!!.contains("android:permission=\"android.permission.BIND_NOTIFICATION_LISTENER_SERVICE\""))
        assertTrue(block.contains("android.service.notification.NotificationListenerService"))
        assertFalse(block.contains("ongoing"))
        assertFalse(Regex("<uses-permission[^>]*NOTIFICATION_LISTENER").containsMatchIn(xml))
    }
}
