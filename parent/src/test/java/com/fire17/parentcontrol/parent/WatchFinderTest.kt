package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.AdbWire
import com.fire17.parentcontrol.parent.logic.WatchFinder
import com.fire17.parentcontrol.parent.logic.WatchFinder.Seen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which _adb-tls-connect service is the paired watch (after the first real try: "not on the network"). */
class WatchFinderTest {
    private val guid = "adb-TESTSERIAL-AbCdEf"
    private val watchIp = "192.0.2.20"
    private val phoneIp = "192.0.2.5"

    @Test fun theNamedServiceIsAcceptedEvenWithCaseOrAClashSuffix() {
        assertTrue(WatchFinder.nameMatches(guid, guid))
        assertTrue(WatchFinder.nameMatches("ADB-TESTSERIAL-ABCDEF", guid))
        assertTrue(WatchFinder.nameMatches("$guid (2)", guid))
        assertFalse(WatchFinder.nameMatches("adb-OTHER-xyz", guid))
        assertFalse("no id learnt: no name ever matches", WatchFinder.nameMatches("anything", null))
        assertFalse(WatchFinder.nameMatches("-", "-"))
    }

    @Test fun aServiceAtThePairedAddressIsAcceptedWhateverItsName() {
        assertTrue(WatchFinder.accept(Seen("adb-different-name", watchIp, 41000), guid, watchIp))
        assertTrue("no id learnt at pairing: the address decides", WatchFinder.accept(Seen("adb-x", watchIp, 41000), null, watchIp))
    }

    @Test fun thePhonesOwnServiceIsNeverPicked() {
        // e.g. Shizuku: the phone's own wireless debugging advertises the same service type, at the phone's address
        val phone = Seen("adb-PHONESERIAL-qwerty", phoneIp, 37000)
        assertFalse(WatchFinder.accept(phone, guid, watchIp))
        assertFalse(WatchFinder.accept(phone, null, watchIp))
        assertFalse(WatchFinder.accept(phone, null, null))
        assertNull(WatchFinder.pick(listOf(phone), guid, watchIp))
        assertEquals(Seen(guid, watchIp, 41000), WatchFinder.pick(listOf(phone, Seen(guid, watchIp, 41000)), guid, watchIp))
    }

    @Test fun unresolvedOrBadPortsAreNotAccepted() {
        assertFalse(WatchFinder.accept(Seen(guid, null, 41000), guid, watchIp))
        assertFalse(WatchFinder.accept(Seen(guid, watchIp, null), guid, watchIp))
        assertFalse(WatchFinder.accept(Seen(guid, watchIp, 0), guid, watchIp))
    }

    @Test fun aNameMatchWinsOverAnAddressMatch() {
        val byAddr = Seen("adb-other", watchIp, 1111)
        val byName = Seen(guid, "192.0.2.21", 2222)
        assertEquals(byName, WatchFinder.pick(listOf(byAddr, byName), guid, watchIp))
    }

    @Test fun theFailureSaysWhatWasSeenInCountsOnly() {
        val s = WatchFinder.summary(setOf("adb-PHONESERIAL-qwerty", "adb-y"), listOf(Seen("adb-PHONESERIAL-qwerty", phoneIp, 37000)), guid, watchIp)
        assertEquals("connect services seen: 2, resolved: 1, at paired address: no, name match: no", s.detail())
        assertTrue(!s.detail().contains(phoneIp) && !s.detail().contains("PHONESERIAL"))
    }

    @Test fun theGuidIsReadWithAdbsType1AndAlsoType0() {
        val info = ByteArray(8192).also { guid.toByteArray().copyInto(it, 1) }
        info[0] = 1
        assertEquals(guid, AdbWire.guidFrom(info))
        info[0] = 0
        assertEquals(guid, AdbWire.guidFrom(info))
        info[0] = 2
        assertEquals("", AdbWire.guidFrom(info))
    }
}
