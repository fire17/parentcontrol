package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchCommands.Cmd
import com.fire17.parentcontrol.parent.logic.WatchCommands.InstallOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class WatchCommandsTest {

    @Test fun exactlyTwoCommandsExist() {
        assertEquals("exec:cmd package list packages --show-versioncode com.fire17.parentcontrol.parent.next", WatchCommands.service(Cmd.AskVersion))
        assertEquals("exec:cmd package install -S 4200000", WatchCommands.service(Cmd.Install(4_200_000)))
        // The command kinds are a closed set: this `when` stops compiling if a third kind is ever added.
        fun kind(c: Cmd): String = when (c) { Cmd.AskVersion -> "ask"; is Cmd.Install -> "install" }
        assertEquals(listOf("ask", "install"), listOf(kind(Cmd.AskVersion), kind(Cmd.Install(1))))
    }

    @Test fun anInstallOfANonsenseSizeCannotBeBuilt() {
        for (bad in listOf(0L, -1L, WatchCommands.MAX_APK_BYTES + 1)) {
            try { Cmd.Install(bad); fail("size $bad accepted") } catch (e: IllegalArgumentException) { }
        }
    }

    @Test fun theVersionIsReadOnlyForOurOwnPackage() {
        val p = WatchCommands.PACKAGE
        assertEquals(3L, WatchCommands.installedVersion("package:$p versionCode:3\n"))
        // list packages filters by substring: a longer name that contains ours never counts
        assertNull(WatchCommands.installedVersion("package:$p.evil versionCode:9\n"))
        assertEquals(2L, WatchCommands.installedVersion("package:$p.other versionCode:9\npackage:$p versionCode:2\n"))
        assertNull(WatchCommands.installedVersion(""))
        assertNull(WatchCommands.installedVersion("Error: something"))
    }

    @Test fun installOutputsAreSorted() {
        assertEquals(InstallOutcome.OK, WatchCommands.installOutcome("Success\n"))
        assertEquals(InstallOutcome.NEWER_ON_WATCH, WatchCommands.installOutcome("Failure [INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected]"))
        assertEquals(InstallOutcome.SIGNED_DIFFERENTLY, WatchCommands.installOutcome("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]"))
        assertEquals(InstallOutcome.NO_SPACE, WatchCommands.installOutcome("Failure [INSTALL_FAILED_INSUFFICIENT_STORAGE]"))
        assertEquals(InstallOutcome.WATCH_TOO_OLD, WatchCommands.installOutcome("Failure [INSTALL_FAILED_OLDER_SDK]"))
        assertEquals(InstallOutcome.OTHER, WatchCommands.installOutcome("Failure [INSTALL_PARSE_FAILED_NOT_APK]"))
        assertEquals(InstallOutcome.OTHER, WatchCommands.installOutcome("No Success here"))
    }

    // ---- the restriction, enforced on the source tree: no other command string anywhere in the app.

    private val moduleDir: File = listOf(File("."), File("parent")).first { File(it, "src/next").isDirectory && File(it, "build.gradle.kts").isFile }

    @Test fun noOtherWatchCommandIsBuiltAnywhere() {
        val sources = listOf("src/main/java", "src/next/java", "src/classic/java").map { File(moduleDir, it) }.filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList() }
        assertTrue("sources found", sources.size > 20)
        // ADB service prefixes and shell words that must never be sent: only WatchCommands.kt may name "exec:" at all.
        val forbidden = listOf("\"shell:", "\"shell,", "\"sync:", "\"tcpip:", "\"reboot", "\"root:", "\"remount", "\"jdwp", "\"framebuffer",
            "\"reverse:", "\"tcp:", "\"localabstract:", "\"localfilesystem:", "uninstall", " pm ", "\"pm ", "rm -", "/data/local/tmp", "\"dev:")
        val adbStreamOpeners = Regex("\"exec:|\\bA_OPEN\\b|openStream\\(\\s*\"")
        fun code(t: String) = t.replace(Regex("/\\*[\\s\\S]*?\\*/"), "").lines().joinToString("\n") { it.substringBefore("//") }
        for (f in sources) {
            val text = code(f.readText())
            val rel = f.relativeTo(moduleDir).path
            val installerFile = f.name.startsWith("Watch") || f.name.startsWith("Adb")
            if (installerFile) for (w in forbidden) if (text.contains(w)) fail("$rel contains forbidden '$w'")
            if (f.name != "WatchCommands.kt" && text.contains("\"exec:")) fail("$rel builds an exec: command; only WatchCommands.service may")
            if (f.name != "WatchCommands.kt" && text.contains("cmd package")) fail("$rel names 'cmd package'; only WatchCommands may")
            if (f.name != "WatchCommands.kt" && f.name != "AdbLink.kt" && adbStreamOpeners.containsMatchIn(text)) fail("$rel opens an ADB stream; only AdbLink may, and only for a WatchCommands.Cmd")
        }
        // and AdbLink (the only stream opener) takes a Cmd, never a String
        val link = sources.firstOrNull { it.name == "AdbLink.kt" }
        if (File(moduleDir, "src/next/java").walkTopDown().any { it.name == "AdbLink.kt" }) assertTrue(link != null)
        if (link != null) {
            val t = link.readText()
            assertTrue("AdbLink opens streams only via WatchCommands.service", t.contains("WatchCommands.service(cmd)"))
            assertTrue("no public String-taking open", !Regex("fun\\s+\\w*[oO]pen\\w*\\(\\s*\\w+\\s*:\\s*String").containsMatchIn(t))
        }
    }
}
