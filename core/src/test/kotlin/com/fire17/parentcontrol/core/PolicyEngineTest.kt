package com.fire17.parentcontrol.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyEngineTest {
    private val engine = PolicyEngine()
    private val own = "com.fire17.parentcontrol.kid"
    private val dialer = "com.google.android.dialer"
    private val always = AlwaysAllowed.of(own, dialer)
    private val wa = "com.whatsapp"
    private val yt = "com.google.android.youtube"
    private val dad = Contact("אבא", "+972501234567")
    private val mom = Contact("אמא", "052-765-4321")

    // ---- isAllowed: every mode x allowed / blocked / always-allowed ----

    @Test fun fullAllowsEverything() {
        val p = policy(Mode.FULL)
        assertTrue(engine.isAllowed(p, always, wa))
        assertTrue(engine.isAllowed(p, always, yt))
        assertTrue(engine.isAllowed(p, always, own))
    }

    @Test fun partialAllowsOnlyAllowlistAndAlwaysAllowed() {
        val p = policy(Mode.PARTIAL, allow = listOf(wa))
        assertTrue("allowlisted", engine.isAllowed(p, always, wa))
        assertFalse("not allowlisted", engine.isAllowed(p, always, yt))
        assertTrue("own package", engine.isAllowed(p, always, own))
        assertTrue("dialer", engine.isAllowed(p, always, dialer))
        assertTrue("system ui", engine.isAllowed(p, always, "com.android.systemui"))
        assertTrue("in-call ui", engine.isAllowed(p, always, "com.android.server.telecom"))
    }

    @Test fun partialWithEmptyAllowlistStillAllowsAlwaysAllowed() {
        val p = policy(Mode.PARTIAL)
        assertFalse(engine.isAllowed(p, always, wa))
        assertTrue(engine.isAllowed(p, always, dialer))
    }

    @Test fun limitedBlocksAllAppsEvenAllowlistedOnes() {
        val p = policy(Mode.LIMITED, allow = listOf(wa), contacts = listOf(dad))
        assertFalse("allowlist is ignored in LIMITED", engine.isAllowed(p, always, wa))
        assertFalse(engine.isAllowed(p, always, yt))
        assertTrue(engine.isAllowed(p, always, own))
        assertTrue(engine.isAllowed(p, always, dialer))
        assertTrue(engine.isAllowed(p, always, "com.android.phone"))
        assertTrue(engine.isAllowed(p, always, "com.android.emergency"))
    }

    @Test fun alwaysAllowedSetContents() {
        assertTrue(own in always); assertTrue(dialer in always)
        assertTrue(AlwaysAllowed.SYSTEM_PACKAGES.all { it in always })
        val noDialer = AlwaysAllowed.of(own, null, setOf("com.oem.incall"))
        assertTrue("com.oem.incall" in noDialer)
        assertEquals(1 + AlwaysAllowed.SYSTEM_PACKAGES.size + 1, noDialer.size)
        assertTrue(engine.isAllowed(policy(Mode.LIMITED), noDialer, "com.oem.incall"))
    }

    // ---- launcher ----

    @Test fun launcherPerMode() {
        val installed = listOf(own, wa, yt, dialer, "com.android.chrome")
        assertEquals(installed, engine.launcherPackages(policy(Mode.FULL), always, installed))
        assertEquals(listOf(own, wa, dialer), engine.launcherPackages(policy(Mode.PARTIAL, allow = listOf(wa)), always, installed))
        assertEquals(listOf(own, dialer), engine.launcherPackages(policy(Mode.LIMITED, allow = listOf(wa)), always, installed))
    }

    @Test fun launcherNeverInventsUninstalledApps() {
        val p = policy(Mode.PARTIAL, allow = listOf(wa, "com.not.installed"))
        assertEquals(listOf(wa), engine.launcherPackages(p, always, listOf(wa, yt)))
    }

    @Test fun launcherKeepsObjectsAndOrder() {
        val apps = listOf(AppInfo(yt, "YouTube"), AppInfo(wa, "WhatsApp"), AppInfo(dialer, "Phone"))
        val shown = engine.launcherApps(policy(Mode.PARTIAL, allow = listOf(wa)), always, apps) { it.pkg }
        assertEquals(listOf(apps[1], apps[2]), shown)
    }

    // ---- calls ----

    @Test fun fullAndPartialMayCallAnyNumber() {
        assertTrue(engine.mayCall(policy(Mode.FULL), "+15551234567"))
        assertTrue(engine.mayCall(policy(Mode.PARTIAL), "050-000-0000"))
    }

    @Test fun limitedMayCallOnlyContactsAfterNormalization() {
        val p = policy(Mode.LIMITED, contacts = listOf(dad, mom))
        assertTrue(engine.mayCall(p, "+972501234567"))
        assertTrue("national format", engine.mayCall(p, "050-123-4567"))
        assertTrue("spaces", engine.mayCall(p, "050 123 4567"))
        assertTrue("00 prefix", engine.mayCall(p, "00972501234567"))
        assertTrue("parens/dots", engine.mayCall(p, "+972 (50) 123.4567"))
        assertTrue("contact stored in national form", engine.mayCall(p, "+972527654321"))
        assertFalse("stranger", engine.mayCall(p, "+972509999999"))
        assertFalse("other country same digits", engine.mayCall(p, "+1501234567"))
        assertFalse("USSD", engine.mayCall(p, "*123#"))
        assertFalse("letters", engine.mayCall(p, "1-800-FLOWERS"))
        assertFalse("empty", engine.mayCall(p, ""))
    }

    @Test fun limitedWithNoContactsStillAllowsEmergency() {
        val p = policy(Mode.LIMITED)
        assertFalse(engine.mayCall(p, "+972501234567"))
        assertTrue(engine.mayCall(p, "101"))
        assertTrue(engine.mayCall(p, "112"))
        assertTrue(engine.mayCall(p, "911"))
        assertTrue(engine.mayCall(p, "100"))
        assertTrue("formatted short code", engine.mayCall(p, " 1-0-1 "))
    }

    @Test fun emergencyNumbersAlwaysCallableInEveryMode() {
        for (m in Mode.entries) for (n in PolicyEngine.EMERGENCY_NUMBERS)
            assertTrue("$m $n", engine.mayCall(policy(m), n))
    }

    @Test fun extraEmergencyFromPlatform() {
        val p = policy(Mode.LIMITED)
        assertFalse(engine.mayCall(p, "1201"))
        assertTrue(engine.mayCall(p, "1201", extraEmergency = setOf("1201")))
    }

    @Test fun normalization() {
        assertEquals("+972501234567", PhoneNumbers.normalize("050-1234567"))
        assertEquals("+972501234567", PhoneNumbers.normalize("+972-50-123-4567"))
        assertEquals("+972501234567", PhoneNumbers.normalize("00972501234567"))
        assertEquals("+15551234567", PhoneNumbers.normalize("+1 (555) 123-4567"))
        assertEquals("+15551234567", PhoneNumbers.normalize("0555-1234567", countryCode = "1"))
        assertEquals("101", PhoneNumbers.normalize("101"))
        assertEquals("000", PhoneNumbers.normalize("000"))
        assertEquals("+4420", PhoneNumbers.normalize("+4420"))
        assertNull(PhoneNumbers.normalize("+"))
        assertNull(PhoneNumbers.normalize("0"))
        assertNull(PhoneNumbers.normalize("*31#0501234567"))
        assertNull(PhoneNumbers.normalize("0501234567,1"))
        assertNull(PhoneNumbers.normalize("+1234567890123456"))
        assertNull(PhoneNumbers.normalize("1".repeat(Limits.MAX_NUMBER_LEN + 1)))
    }

    @Test fun engineCountryCodeIsConfigurable() {
        val us = PolicyEngine(countryCode = "1")
        val p = policy(Mode.LIMITED, contacts = listOf(Contact("Dad", "+15551234567")))
        assertTrue(us.mayCall(p, "05551234567"))
        assertFalse(engine.mayCall(p, "05551234567"))
    }
}
