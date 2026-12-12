package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source-level twin of the Gradle `kidPermissionsCheck` (which checks the MERGED manifest):
 * the baseline file equals DESIGN's allowed list, and the source manifest declares exactly it.
 * Unit tests run with the module dir as the working directory.
 */
class PermissionsBaselineTest {
    private val design = setOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_SPECIAL_USE",
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.PACKAGE_USAGE_STATS",
        "android.permission.SYSTEM_ALERT_WINDOW",
        "android.permission.CALL_PHONE",
        "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        "android.permission.QUERY_ALL_PACKAGES",
    )

    private fun baseline() = File("permissions-baseline.txt").readLines()
        .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSet()

    @Test fun baselineIsDesignList() {
        assertEquals(design, baseline())
    }

    @Test fun sourceManifestDeclaresExactlyTheBaseline() {
        val xml = File("src/main/AndroidManifest.xml").readText()
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
        val declared = Regex("<uses-permission\\s+android:name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toSet()
        assertEquals(baseline(), declared)
        for (bad in listOf("BIND_ACCESSIBILITY_SERVICE", "LOCATION", "READ_SMS", "READ_CONTACTS", "READ_CALL_LOG", "RECORD_AUDIO", "MEDIA_PROJECTION"))
            assertTrue(bad, declared.none { it.contains(bad) })
    }
}
