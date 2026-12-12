package com.fire17.parentcontrol.kid.logic

import com.fire17.parentcontrol.core.KidOpts
import com.fire17.parentcontrol.core.KidOptsPatch
import com.fire17.parentcontrol.core.KidSession
import com.fire17.parentcontrol.core.OptsRequest
import com.fire17.parentcontrol.core.PinnedParent
import com.fire17.parentcontrol.core.PolicyStore
import com.fire17.parentcontrol.core.Reply
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The kid side of `opts_state` / `set_opts` ([KvKidOpts]). Kid.kt needs an Android Context, so the
 * link between Kid.kt and these keys is checked on its source text (as TimerTest does for the
 * PIN-gated setters); everything else runs for real over [FileKv] and core's [KidSession].
 */
class KidOptsTest {
    private val kv = FileKv(tempDir())
    private var changes = 0
    private val opts = KvKidOpts(kv, "block_switcher", "block_reasons", "timer_warnings") { changes++ }

    /** Exactly what Kid.kt's getters do with the same keys. */
    private fun localBlockSwitcher() = AppSwitcher.decodeBlock(kv.read("block_switcher"))
    private fun localBlockReasons() = RulesDisplay.decode(kv.read("block_reasons"))
    private fun localTimerWarnings() = RulesDisplay.decode(kv.read("timer_warnings"))

    private val kidSrc = File("src/main/java/com/fire17/parentcontrol/kid/Kid.kt").readText()

    @Test fun defaultsAreUnchanged() {
        assertEquals(KidOpts(blockSwitcher = false, blockReasons = true, timerWarnings = true), opts.opts())
        assertFalse(localBlockSwitcher()); assertTrue(localBlockReasons()); assertTrue(localTimerWarnings())
        // nothing stored until someone changes something
        for (k in listOf("block_switcher", "block_reasons", "timer_warnings")) assertNull(kv.read(k))
    }

    @Test fun aRemoteWriteChangesWhatTheLocalGettersReturnWithoutAnyPin() {
        // No PIN anywhere in this path: KvKidOpts has no PIN gate and no ControlAccess.
        assertEquals(KidOpts(true, true, true), opts.setOpts(KidOptsPatch(blockSwitcher = true)))
        assertTrue(localBlockSwitcher())
        assertEquals(AppSwitcher.BLOCK, kv.read("block_switcher"))
        opts.setOpts(KidOptsPatch(blockReasons = false, timerWarnings = false))
        assertFalse(localBlockReasons()); assertFalse(localTimerWarnings())
        assertEquals(RulesDisplay.OFF, kv.read("block_reasons"))
        // back to the defaults: the same "nothing stored" the kid's own setters leave
        opts.setOpts(KidOptsPatch(false, true, true))
        for (k in listOf("block_switcher", "block_reasons", "timer_warnings")) assertNull(kv.read(k))
        assertEquals(KidOpts(), opts.opts())
    }

    @Test fun aLocalWriteIsWhatTheParentReads() {
        // the kid phone's own setters write these encodings (pinned by TimerTest / AppSwitcherTest)
        kv.write("block_switcher", AppSwitcher.BLOCK)
        kv.write("timer_warnings", RulesDisplay.OFF)
        assertEquals(KidOpts(blockSwitcher = true, blockReasons = true, timerWarnings = false), opts.opts())
    }

    @Test fun aChangeTakesEffectAtOnceThroughTheSameChangedCall() {
        opts.setOpts(KidOptsPatch(blockSwitcher = true))
        assertEquals(1, changes)
        opts.opts()
        assertEquals(1, changes) // reading changes nothing
        // Kid.kt passes its own changed() (the same call setBlockSwitcher/setSwitch make).
        val line = kidSrc.lines().first { it.contains("KvKidOpts(") }
        assertTrue(line, line.contains("KEY_BLOCK_SWITCHER, KEY_BLOCK_REASONS, KEY_TIMER_WARNINGS) { changed() }"))
        assertTrue(kidSrc.contains("optsDevice = opts"))
    }

    @Test fun kidKtGettersReadTheSameKeysWithTheSameDecoders() {
        assertTrue(kidSrc.contains("KEY_BLOCK_SWITCHER = \"block_switcher\""))
        assertTrue(kidSrc.contains("KEY_BLOCK_REASONS = \"block_reasons\""))
        assertTrue(kidSrc.contains("KEY_TIMER_WARNINGS = \"timer_warnings\""))
        assertTrue(kidSrc.contains("fun blockSwitcher(): Boolean = AppSwitcher.decodeBlock(readOrNull(KEY_BLOCK_SWITCHER))"))
        assertTrue(kidSrc.contains("fun blockReasons(): Boolean = RulesDisplay.decode(readOrNull(KEY_BLOCK_REASONS))"))
        assertTrue(kidSrc.contains("fun timerWarnings(): Boolean = RulesDisplay.decode(readOrNull(KEY_TIMER_WARNINGS))"))
        // and write them like the kid's own setters do
        // the switcher key now holds the three-way mode (SwitcherMode.kt); "1" still = blocked
        assertTrue(kidSrc.contains("kv.write(KEY_BLOCK_SWITCHER, com.fire17.parentcontrol.kid.logic.SwitcherStore.encode(m))"))
        assertTrue(kidSrc.contains("kv.write(key, if (on) null else RulesDisplay.OFF)"))
    }

    @Test fun theKidPhoneSettersStillNeedThePin() {
        // The local setters are unchanged: refused unless controlDecision() allows (PIN grant after pairing).
        val sw = kidSrc.substringAfter("fun setSwitcherMode(m: com.fire17.parentcontrol.core.SwitcherMode): Boolean {").substringBefore("kv.write(")
        assertTrue(kidSrc.contains("fun setBlockSwitcher(on: Boolean): Boolean = setSwitcherMode("))
        assertTrue(sw, sw.contains("if (controlDecision() != ControlAccess.Decision.ALLOW) return false"))
        val other = kidSrc.substringAfter("private fun setSwitch(").substringBefore("kv.write(")
        assertTrue(other, other.contains("if (controlDecision() != ControlAccess.Decision.ALLOW) return false"))
        assertTrue(kidSrc.contains("fun setBlockReasons(on: Boolean): Boolean = setSwitch(KEY_BLOCK_REASONS, on)"))
        assertTrue(kidSrc.contains("fun setTimerWarnings(on: Boolean): Boolean = setSwitch(KEY_TIMER_WARNINGS, on)"))
        // and a paired phone without a fresh PIN is refused
        assertEquals(ControlAccess.Decision.NEED_PIN, ControlAccess.of(paired = true, pinSet = true, pinGranted = false))
        assertEquals(ControlAccess.Decision.NO_PIN_SET, ControlAccess.of(paired = true, pinSet = false, pinGranted = false))
        // the remote path never calls the PIN gate
        val wiring = File("src/main/java/com/fire17/parentcontrol/kid/logic/KidOptsWiring.kt").readText()
        for (bad in listOf("controlDecision", "ControlAccess", "pinGranted")) assertFalse(bad, wiring.substringAfter("class KvKidOpts").contains(bad))
    }

    @Test fun endToEndThroughTheRealSessionFromAPinnedParent() {
        val parents = KvParentStore(kv).apply { pin(PinnedParent(PARENT_A, "אבא", 0)) }
        val s = KidSession(PolicyStore(KvPolicyStorage(kv)), parents, KvPairingCodeStore(kv), TestCatalogue(), TestDevice(), TestClock(), optsDevice = opts)
        val set = OptsRequest.SetOpts(1, KidOptsPatch(blockSwitcher = true))
        val r = s.handleFrame(PARENT_A, JSONObject(set.toJson().toString()))
        assertEquals(Reply.OptsResult(KidOpts(blockSwitcher = true)), r.reply)
        assertTrue(localBlockSwitcher())
        // a stranger changes nothing
        val off = OptsRequest.SetOpts(1, KidOptsPatch(blockSwitcher = false))
        assertTrue(s.handleFrame(STRANGER, JSONObject(off.toJson().toString())).close)
        assertTrue(localBlockSwitcher())
    }

    @Test fun noNewPermissionOrDependency() {
        // PermissionsBaselineTest pins the manifest; this file only uses FileKv and core.
        val wiring = File("src/main/java/com/fire17/parentcontrol/kid/logic/KidOptsWiring.kt").readText()
        assertTrue(wiring.lines().filter { it.startsWith("import ") }.all { it.startsWith("import com.fire17.parentcontrol.") })
    }
}
