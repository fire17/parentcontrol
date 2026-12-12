package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.Policy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A phone that remembers what was paused, with switches to make it refuse. */
private class FakeOwnerPort(var owner: Boolean = true) : OwnerPort {
    val paused = LinkedHashSet<String>()
    val calls = ArrayList<String>()
    var refuseToPause: Set<String> = emptySet()
    var refuseToUnpause: Set<String> = emptySet()
    var clearWorks = true

    override fun isOwner(): Boolean = owner
    override fun setSuspended(pkgs: Set<String>, suspended: Boolean): Set<String> {
        calls += (if (suspended) "pause" else "unpause") + pkgs.sorted()
        val refused = pkgs intersect (if (suspended) refuseToPause else refuseToUnpause)
        if (suspended) paused += pkgs - refused else paused -= pkgs - refused
        return refused
    }
    override fun isSuspended(pkg: String): Boolean = pkg in paused
    override fun clearOwner() { calls += "clear"; if (clearWorks) owner = false }
}

class OwnerTest {
    private val decider = GuardDecider()
    private val own = "com.fire17.parentcontrol.kid"
    private val always = setOf(own, "com.android.dialer", "com.android.systemui")
    private val protectedPkgs = setOf("com.android.settings", "com.android.vending")
    private val keyboard = "com.example.keyboard"
    private val launchable = listOf(own, "com.android.dialer", "com.android.settings", "com.android.vending", keyboard, "com.example.game", "com.example.video", "com.example.learn")
    private fun policy(mode: Mode, allow: List<String> = emptyList()) = Policy(3, mode, allow, emptyList(), "", 1)
    private fun plan(p: Policy) = OwnerPlan.toPause(decider, p, always, protectedPkgs, own, setOf(keyboard), launchable)

    // ---- which apps are paused ----

    @Test fun `full mode pauses nothing`() = assertEquals(emptySet<String>(), plan(policy(Mode.FULL, listOf("com.example.learn"))))

    @Test fun `partial pauses what is not allowed and leaves what is`() =
        assertEquals(setOf("com.example.game", "com.example.video"), plan(policy(Mode.PARTIAL, listOf("com.example.learn"))))

    @Test fun `limited pauses every ordinary app, allowlisted or not`() =
        assertEquals(setOf("com.example.game", "com.example.video", "com.example.learn"), plan(policy(Mode.LIMITED, listOf("com.example.learn"))))

    @Test fun `this app, the dialer, settings, the store and the keyboard are never paused`() {
        for (m in listOf(Mode.PARTIAL, Mode.LIMITED)) {
            val p = plan(policy(m))
            for (never in listOf(own, "com.android.dialer", "com.android.systemui", "com.android.settings", "com.android.vending", keyboard)) {
                assertFalse("$never paused in $m", never in p)
            }
        }
    }

    @Test fun `a released phone pauses nothing`() {
        val enforced = Released.enforced(policy(Mode.LIMITED), released = true)
        assertEquals(emptySet<String>(), plan(enforced))
    }

    @Test fun `everything paused is something the screen guard would also block`() {
        val p = policy(Mode.PARTIAL, listOf("com.example.learn"))
        for (pkg in plan(p)) assertFalse(decider.isAllowed(p, always, protectedPkgs, pkg))
    }

    // ---- keeping the phone in step ----

    @Test fun `not device owner touches nothing`() {
        val port = FakeOwnerPort(owner = false)
        assertEquals(setOf("old"), OwnerSync.apply(port, setOf("a"), setOf("old")))
        assertTrue(port.calls.isEmpty())
    }

    @Test fun `sync pauses the new and un-pauses what is no longer wanted`() {
        val port = FakeOwnerPort().apply { paused += setOf("a", "b") }
        val record = OwnerSync.apply(port, want = setOf("b", "c"), record = setOf("a", "b"))
        assertEquals(setOf("b", "c"), port.paused)
        assertEquals(setOf("b", "c"), record)
    }

    @Test fun `an app that could not be un-paused stays on record`() {
        val port = FakeOwnerPort().apply { paused += "a"; refuseToUnpause = setOf("a") }
        assertEquals(setOf("a"), OwnerSync.apply(port, want = emptySet(), record = setOf("a")))
    }

    @Test fun `an app Android refuses to pause is not recorded as paused`() {
        val port = FakeOwnerPort().apply { refuseToPause = setOf("x") }
        assertEquals(setOf("y"), OwnerSync.apply(port, want = setOf("x", "y"), record = emptySet()))
    }

    // ---- giving the status back ----

    @Test fun `release un-pauses everything first and then clears the status`() {
        val port = FakeOwnerPort().apply { paused += setOf("a", "b") }
        assertEquals(OwnerRelease.Result.Done, OwnerRelease.run(port, setOf("a", "b", "c")))
        assertTrue(port.paused.isEmpty())
        assertFalse(port.isOwner())
        assertEquals("clear", port.calls.last())
        assertTrue(port.calls.first().startsWith("unpause"))
    }

    @Test fun `release keeps the status when an app would stay paused`() {
        val port = FakeOwnerPort().apply { paused += setOf("a", "b"); refuseToUnpause = setOf("b") }
        assertEquals(OwnerRelease.Result.StillPaused(setOf("b")), OwnerRelease.run(port, setOf("a", "b")))
        assertTrue(port.isOwner())
        assertFalse("clear" in port.calls)
    }

    @Test fun `release reports when Android keeps the status`() {
        val port = FakeOwnerPort().apply { clearWorks = false }
        assertEquals(OwnerRelease.Result.StillOwner, OwnerRelease.run(port, setOf("a")))
    }

    @Test fun `release when not owner does nothing`() {
        val port = FakeOwnerPort(owner = false)
        assertEquals(OwnerRelease.Result.NotOwner, OwnerRelease.run(port, setOf("a")))
        assertTrue(port.calls.isEmpty())
    }

    @Test fun `release with nothing paused still clears`() {
        val port = FakeOwnerPort()
        assertEquals(OwnerRelease.Result.Done, OwnerRelease.run(port, emptySet()))
        assertEquals(listOf("clear"), port.calls)
    }

    // ---- what the code must never contain ----

    @Test fun `no wipe, reset, forced lock or kiosk call anywhere in the kid app`() {
        val banned = listOf("wipeData", "wipeDevice", "factoryReset", "MASTER_CLEAR", "lockNow", "resetPassword", "setLockTaskPackages", "startLockTask", "setApplicationHidden", "reboot(")
        val root = File("src/main/java")
        assertTrue("run from the kid module", root.isDirectory)
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val text = f.readText()
            for (b in banned) assertFalse("${f.name} contains $b", text.contains(b))
        }
    }

    @Test fun `the ordinary build declares nothing about device administration`() {
        val main = File("src/main/AndroidManifest.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        for (word in listOf("DEVICE_ADMIN", "device_admin", "KidAdminReceiver")) assertFalse(word, main.contains(word))
        assertFalse(File("src/main/res/xml/kid_admin.xml").exists())
        val owner = File("src/owner/AndroidManifest.xml").readText()
        assertTrue(owner.contains("android.permission.BIND_DEVICE_ADMIN") && owner.contains(".KidAdminReceiver"))
    }

    @Test fun `the admin declaration requests no policies`() {
        val xml = File("src/owner/res/xml/kid_admin.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        assertTrue(xml.contains("<uses-policies />"))
        for (p in listOf("wipe-data", "force-lock", "reset-password", "limit-password", "disable-camera", "watch-login")) {
            assertFalse(p, xml.contains(p))
        }
    }
}
