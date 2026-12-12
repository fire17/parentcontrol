package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.KidApp
import com.fire17.parentcontrol.parent.logic.KidAppSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class KidAppSourceTest {

    private fun source(version: String?, apk: Boolean = true, size: Long? = 27_565_093L) = KidAppSource(
        open = { name ->
            when (name) {
                KidAppSource.VERSION_ASSET -> version?.let { ByteArrayInputStream(it.encodeToByteArray()) }
                KidAppSource.APK_ASSET -> if (apk) ByteArrayInputStream(ByteArray(4)) else null
                else -> null
            }
        },
        length = { if (it == KidAppSource.APK_ASSET) size else null },
    )

    @Test fun aCarriedOrdinaryBuildIsOffered() {
        assertEquals(KidApp("0.9.3", 27_565_093L), source("0.9.3\n").carried())
        assertEquals("parentcontrol-kid-0.9.3.apk", KidAppSource.shareName(KidApp("0.9.3", null)))
    }

    @Test fun nothingCarriedMeansNothingOffered() {
        assertNull(source(null).carried())
        assertNull(source("0.9.3", apk = false).carried())
        assertNull(source("").carried())
        assertNull(source("\n").carried())
    }

    @Test fun theOwnerBuildIsNeverOffered() {
        for (v in listOf("0.9.3-owner", "0.9.3-OWNER", "owner", "0.9.3.owner.1", "0.9.3-Owner-small")) {
            assertNull(v, source(v).carried())
            assertNull(v, KidAppSource.check(v, 1L))
        }
        // "small" and other suffixes are fine
        assertEquals("0.9.3-small", source("0.9.3-small").carried()?.version)
    }

    @Test fun aStrangeVersionFileIsRefused() {
        assertNull(KidAppSource.check("0.9.3 ; rm", 1L))
        assertNull(KidAppSource.check("x".repeat(41), 1L))
        assertNull(KidAppSource.check("../../etc", 1L))
        // only the first line counts
        assertEquals("1.0", KidAppSource.check("1.0\nowner", 1L)?.version)
    }

    @Test fun anUnknownSizeIsShownWithoutASize() {
        assertEquals(KidApp("0.9.3", null), source("0.9.3", size = null).carried())
        assertEquals(KidApp("0.9.3", null), source("0.9.3", size = 0L).carried())
    }

    // ---- the -Pnext manifest overlay and the provider's paths file, read from the source tree

    private val moduleDir: File = listOf(File("."), File("parent")).first { File(it, "src/next/AndroidManifest.xml").isFile }

    @Test fun theProviderExposesOnlyTheShareFolder() {
        val xml = File(moduleDir, "src/next/res/xml/v2_share_paths.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        val entries = Regex("<([a-z-]+-path|root-path)\\b([^>]*)/>").findAll(xml).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertEquals(1, entries.size)
        val (kind, attrs) = entries.single()
        assertEquals("cache-path", kind)
        assertTrue(attrs, Regex("path=\"share/\"").containsMatchIn(attrs))
        // and nothing broader slipped in under another tag
        for (bad in listOf("root-path", "files-path", "external", "path=\".\"", "path=\"/\"", "path=\"\"")) assertTrue(bad, !xml.contains(bad))
    }

    @Test fun theOverlayAddsNoPermissionAndAClosedProvider() {
        val xml = File(moduleDir, "src/next/AndroidManifest.xml").readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        // Genie link (lead's OK 2026-12-03): the overlay's uses-permissions are EXACTLY permissions-next-extra.txt.
        val inOverlay = Regex("<uses-permission\\b[^>]*?android:name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toSortedSet()
        val allowed = File(moduleDir, "permissions-next-extra.txt").readLines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toSortedSet()
        assertEquals("the -Pnext overlay adds exactly permissions-next-extra.txt", allowed, inOverlay)
        assertTrue("no permission definitions either", !Regex("<permission\\b").containsMatchIn(xml))
        val provider = Regex("<provider\\b[\\s\\S]*?</provider>").find(xml)!!.value
        assertTrue(provider.contains("android:exported=\"false\""))
        assertTrue(provider.contains("android:grantUriPermissions=\"true\""))
        assertTrue(provider.contains("android:authorities=\"\${applicationId}.share\""))
        assertTrue(provider.contains("@xml/v2_share_paths"))
    }
}
