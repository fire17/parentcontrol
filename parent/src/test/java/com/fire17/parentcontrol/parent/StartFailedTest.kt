package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.Diag
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.PairFailure
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.net.IrohLog
import com.fire17.parentcontrol.parent.net.TransportException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The "no internet" fix. A JVM test cannot bind a real iroh endpoint; these pin the parts that decided the bug:
 * the log level is set at most once per process and its failure never fails a bind; a bind failure WITH a network is
 * START_FAILED (its own words), never OFFLINE; the diag ring records the exception class.
 */
class StartFailedTest {

    @Test fun theLogLevelIsSetAtMostOnceAndAThrowDoesNotEscape() {
        IrohLog.resetForTest()
        var calls = 0
        assertTrue(IrohLog.offOnce { calls++ })
        assertTrue(IrohLog.offOnce { calls++ })
        assertEquals("called once per process", 1, calls)
        // tracing-subscriber's init() panics when a global subscriber exists: that never escapes, and counts as set
        IrohLog.resetForTest()
        assertTrue(IrohLog.offOnce { throw RuntimeException("failed to set global default subscriber") })
        var again = 0
        IrohLog.offOnce { again++ }
        assertEquals(0, again)
        IrohLog.resetForTest()
    }

    @Test fun aStartFailureIsNotNoInternet() {
        assertEquals(NetResult.START_FAILED, ParentController.netResultOf(TransportException.Kind.START_FAILED))
        assertEquals(NetResult.OFFLINE, ParentController.netResultOf(TransportException.Kind.OFFLINE))
        assertEquals(PairFailure.START_FAILED, ParentController.pairFailure(TransportException.Kind.START_FAILED))
    }

    private val dir: File = listOf(File("."), File("parent")).first { File(it, "src/next").isDirectory && File(it, "build.gradle.kts").isFile }

    @Test fun theTransportCallsTheLogLevelOnlyThroughTheGuardAndPicksTheKindFromTheNetwork() {
        val t = File(dir, "src/main/java/com/fire17/parentcontrol/parent/net/IrohTransport.kt").readText()
        assertTrue("no direct setLogLevel in the transport", !t.contains("setLogLevel("))
        assertTrue(t.contains("IrohLog.offOnce()"))
        assertTrue(t.contains("if (net == false) TransportException.Kind.OFFLINE else TransportException.Kind.START_FAILED"))
        val genie = File(dir, "src/main/java/com/fire17/parentcontrol/parent/genie/GenieLink.kt").readText()
        assertTrue(!genie.contains("setLogLevel("))
        // nowhere else in the parent app calls it directly
        val all = listOf("src/main/java", "src/next/java").map { File(dir, it) }.flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        assertEquals(listOf("IrohLog.kt"), all.filter { it.readText().contains("setLogLevel(LogLevel") }.map { it.name })
    }

    @Test fun theWordsDifferFromNoInternet() {
        val he = File(dir, "src/main/res/values/strings.xml").readText()
        val start = Regex("<string name=\"result_START_FAILED\">([^<]*)</string>").find(he)!!.groupValues[1]
        val off = Regex("<string name=\"result_OFFLINE\">([^<]*)</string>").find(he)!!.groupValues[1]
        assertTrue(start != off && !start.contains("אין חיבור לאינטרנט"))
    }

    @Test fun theDiagLineCarriesTheClassOnly() {
        assertEquals("+0s transport_start ok=no class=InternalException network=yes api=34",
            Diag.line(Diag.Event.TransportStart(false, "InternalException", true, 34), 0))
        assertEquals("+0s transport_start ok=yes class=- network=- api=34", Diag.line(Diag.Event.TransportStart(true, null, null, 34), 0))
    }
}
