package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchCommands.Cmd
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class WatchCommandsTest {

    @Test fun exactlyThreeCommandsExist() {
        assertEquals("exec:getprop ro.build.characteristics", WatchCommands.service(Cmd.AskKind))
        assertEquals("exec:cmd package list packages --show-versioncode com.fire17.parentcontrol.parent.next", WatchCommands.service(Cmd.AskVersion))
        assertEquals("exec:cmd package install -S 4200000", WatchCommands.service(Cmd.Install(4_200_000)))
        // The command kinds are a closed set: this `when` stops compiling if a third kind is ever added.
        fun kind(c: Cmd): String = when (c) { Cmd.AskKind -> "kind"; Cmd.AskVersion -> "ask"; is Cmd.Install -> "install" }
        assertEquals(listOf("kind", "ask", "install"), listOf(kind(Cmd.AskKind), kind(Cmd.AskVersion), kind(Cmd.Install(1))))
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

    @Test fun theWatchsOwnRefusalCodeIsKept() {
        assertNull(WatchCommands.installFailure("Success\n"))
        assertEquals("INSTALL_FAILED_VERSION_DOWNGRADE", WatchCommands.installFailure("Failure [INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected]"))
        assertEquals("INSTALL_FAILED_UPDATE_INCOMPATIBLE", WatchCommands.installFailure("Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: signatures do not match]"))
        assertEquals("INSTALL_PARSE_FAILED_NOT_APK", WatchCommands.installFailure("Failure [INSTALL_PARSE_FAILED_NOT_APK]"))
        assertEquals("No Success here", WatchCommands.installFailure("No Success here"))
        assertEquals("no answer", WatchCommands.installFailure(""))
        // never more than one short cleaned line, whatever the watch prints
        assertTrue(WatchCommands.installFailure("x".repeat(500) + "\nsecond")!!.length <= 80)
    }

    @Test fun onlyAWatchCountsAsAWatch() {
        assertTrue(WatchCommands.isWatch("nosdcard,watch\n"))
        assertTrue(WatchCommands.isWatch("watch"))
        for (k in listOf("", "nosdcard", "tablet", "default", "phone", "watchful", "smartwatch")) assertTrue(k, !WatchCommands.isWatch(k))
        assertTrue(WatchCommands.carriedIsOurs(WatchCommands.PACKAGE, listOf("android.hardware.type.watch")))
        assertTrue(!WatchCommands.carriedIsOurs("com.example", listOf("android.hardware.type.watch")))
        assertTrue(!WatchCommands.carriedIsOurs(WatchCommands.PACKAGE, emptyList()))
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
            if (f.name != "WatchCommands.kt" && (text.contains("cmd package") || text.contains("getprop"))) fail("$rel names a command; only WatchCommands may")
            if (f.name != "WatchCommands.kt" && f.name != "AdbTransport.kt" && adbStreamOpeners.containsMatchIn(text)) fail("$rel opens an ADB stream; only AdbTransport may, and only for a WatchCommands.Cmd")
        }
        // and AdbTransport (the only stream opener) opens streams only for a Cmd, never for a string
        val transport = sources.single { it.name == "AdbTransport.kt" }.readText()
        assertTrue(transport.contains("send(out, A_OPEN, local, 0, (WatchCommands.service(cmd) + \"\\u0000\")"))
        assertEquals("exactly one A_OPEN is sent", 1, Regex("send\\(out, A_OPEN").findAll(transport).count())
        assertTrue("no String-taking run/open", !Regex("fun\\s+(run|open\\w*)\\(\\s*\\w+\\s*:\\s*String").containsMatchIn(transport))
    }
}
