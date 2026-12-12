package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.LoadSource
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStorage
import com.fire17.parentcontrol.core.PolicyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class StorageTest {
    @Test fun kvRoundTripOverwriteDelete() {
        val kv = FileKv(tempDir())
        assertNull(kv.read("a"))
        kv.write("a", "שלום")
        assertEquals("שלום", kv.read("a"))
        kv.write("a", "2")
        assertEquals("2", kv.read("a"))
        kv.write("a", null)
        assertNull(kv.read("a"))
    }

    @Test fun kvRejectsPathKeys() {
        val kv = FileKv(tempDir())
        for (k in listOf("../x", "A", "", "a/b", "a.b")) {
            try { kv.write(k, "x"); fail(k) } catch (e: IllegalArgumentException) { /* ok */ }
        }
    }

    @Test fun policyStoreSurvivesRestartAndFallsBackToLastGood() {
        val dir = tempDir()
        val s1 = PolicyStore(KvPolicyStorage(FileKv(dir)))
        assertEquals(Mode.FULL, s1.current().mode)
        assertEquals(LoadSource.NONE, s1.source())
        assertTrue(s1.propose(policy(Mode.LIMITED, rev = 1), PARENT_A, 5).applied)

        val s2 = PolicyStore(KvPolicyStorage(FileKv(dir)))
        assertEquals(Mode.LIMITED, s2.current().mode)

        File(dir, "policy_primary").writeText("{garbage")
        val s3 = PolicyStore(KvPolicyStorage(FileKv(dir)))
        assertEquals(Mode.LIMITED, s3.current().mode)
        assertEquals(LoadSource.LAST_GOOD, s3.source())
        assertTrue(KvPolicyStorage(FileKv(dir)).read(PolicyStorage.Slot.PRIMARY)!!.contains("LIMITED")) // repaired
    }

    @Test fun pairingCodeStoreIgnoresMalformed() {
        val kv = FileKv(tempDir())
        val s = KvPairingCodeStore(kv)
        assertNull(s.load())
        s.save("ABC234")
        assertEquals("ABC234", s.load())
        kv.write("pairing_code", "bad!")
        assertNull(s.load())
        s.save(null)
        assertNull(s.load())
    }

    @Test fun parentStorePinsDurablyAndDedupes() {
        val dir = tempDir()
        val s = KvParentStore(FileKv(dir))
        assertFalse(s.isPinned(PARENT_A))
        s.pin(PinnedParent(PARENT_A, "אבא", 1))
        s.pin(PinnedParent(PARENT_A, "אבא 2", 2))
        s.pin(PinnedParent(PARENT_B, "אמא", 3))
        val again = KvParentStore(FileKv(dir))
        assertTrue(again.isPinned(PARENT_A))
        assertTrue(again.isPinned(PARENT_B))
        assertFalse(again.isPinned(STRANGER))
        assertEquals(listOf("אבא 2", "אמא"), again.all().map { it.name })
    }

    @Test fun corruptParentStoreFailsClosedAndRefusesToOverwrite() {
        val dir = tempDir()
        FileKv(dir).write(KvParentStore.KEY, "not json")
        val s = KvParentStore(FileKv(dir))
        assertFalse(s.isPinned(PARENT_A))
        assertTrue(s.isCorrupt())
        try { s.pin(PinnedParent(PARENT_A, "x", 1)); fail() } catch (e: java.io.IOException) { /* ok */ }
        assertEquals("not json", FileKv(dir).read(KvParentStore.KEY))
    }

    @Test fun parentStoreRejectsInvalidNodeIdOnDisk() {
        val dir = tempDir()
        FileKv(dir).write(KvParentStore.KEY, """[{"nodeId":"short","name":"x","pairedAt":1}]""")
        val s = KvParentStore(FileKv(dir))
        assertTrue(s.isCorrupt())
        assertTrue(s.all().isEmpty())
    }
}
