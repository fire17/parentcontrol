package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchAppSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class WatchAppSourceTest {

    private fun source(version: String?, apk: Boolean = true, size: Long? = 4_200_000L) = WatchAppSource(
        open = { name ->
            when (name) {
                WatchAppSource.VERSION_ASSET -> version?.let { ByteArrayInputStream(it.encodeToByteArray()) }
                WatchAppSource.APK_ASSET -> if (apk) ByteArrayInputStream(ByteArray(4)) else null
                else -> null
            }
        },
        length = { if (it == WatchAppSource.APK_ASSET) size else null },
    )

    @Test fun aCarriedWatchAppIsRead() {
        assertEquals(WatchApp("0.2.0-next", 2, 4_200_000L), source("0.2.0-next\n2\n").carried())
        assertEquals(WatchApp("0.3.0-next", 17, 4_200_000L), source("0.3.0-next\r\n17").carried())
    }

    @Test fun nothingCarriedMeansNothingOffered() {
        assertNull(source(null).carried())
        assertNull(source("0.2.0-next\n2\n", apk = false).carried())
        assertNull(source("").carried())
        assertNull(source("0.2.0-next\n").carried()) // no version code line
    }

    @Test fun aStrangeVersionFileIsRefused() {
        assertNull(WatchAppSource.check("0.2 ; rm\n2", 1L))
        assertNull(WatchAppSource.check("x".repeat(41) + "\n2", 1L))
        assertNull(WatchAppSource.check("0.2.0\n-2", 1L))
        assertNull(WatchAppSource.check("0.2.0\n0", 1L))
        assertNull(WatchAppSource.check("0.2.0\n2x", 1L))
        assertNull(WatchAppSource.check("0.2.0\n99999999999", 1L))
        assertNull(WatchAppSource.check("\n2", 1L))
    }

    @Test fun onlyAStrictlyHigherCarriedVersionInstalls() {
        val carried = WatchApp("0.3.0-next", 3, null)
        assertTrue("not on the watch yet", WatchAppSource.needsInstall(carried, null))
        assertTrue("older on the watch", WatchAppSource.needsInstall(carried, 2))
        assertFalse("same version: nothing to do", WatchAppSource.needsInstall(carried, 3))
        assertFalse("newer on the watch: never a downgrade", WatchAppSource.needsInstall(carried, 4))
    }

    @Test fun anUnknownSizeIsShownWithoutASize() {
        assertEquals(WatchApp("0.2.0-next", 2, null), source("0.2.0-next\n2", size = null).carried())
        assertEquals(WatchApp("0.2.0-next", 2, null), source("0.2.0-next\n2", size = 0L).carried())
    }

    // ---- the build's guard, read from the source tree (the test job runs it with -PbundleWatch for real)

    private val moduleDir: File = listOf(File("."), File("parent")).first { File(it, "build.gradle.kts").isFile && File(it, "src/next").isDirectory }

    @Test fun theBuildRefusesAnythingButOurOwnWatchApp() {
        val gradle = File(moduleDir, "build.gradle.kts").readText()
        assertTrue(gradle.contains("-PbundleWatch needs -Pnext"))
        assertTrue("package must be exactly the .next id", gradle.contains("val expected = \"\${android.defaultConfig.applicationId}.next\""))
        assertTrue(gradle.contains("if (m.pkg != expectedPackage.get()) throw GradleException"))
        assertTrue("must be a watch app", gradle.contains("if (\"android.hardware.type.watch\" !in m.features) throw GradleException"))
        assertTrue("version name and code come from the file", gradle.contains("File(out, \"watch.version\").writeText(\"\$name\\n\$code\\n\")"))
    }
}
