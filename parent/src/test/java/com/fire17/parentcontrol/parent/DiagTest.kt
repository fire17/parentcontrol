package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.Diag
import com.fire17.parentcontrol.parent.logic.Diag.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The diagnostics record: typed fields only, bounded, and nothing hostile or secret gets through. */
class DiagTest {

    @Test fun linesAreBuiltFromTypedFields() {
        assertEquals("+0s start api=34 carried=0.2.0-next/2 watch_last=-", Diag.line(Event.Start(34, "0.2.0-next", 2, null), 0))
        assertEquals("+3s search _adb-tls-connect._tcp by_id=yes by_address=yes manual=no",
            Diag.line(Event.SearchStart("_adb-tls-connect._tcp", true, true, false), 3))
        assertEquals("+4s resolved #2 ip=192.0.2.20 port=41000 at_paired_ip=yes accepted=yes",
            Diag.line(Event.ServiceResolved(2, "192.0.2.20", 41000, true, true), 4))
        assertEquals("+5s resolve_failed #3 nsd_error=3", Diag.line(Event.ServiceResolveFailed(3, 3), 5))
        assertEquals("+9s state Failed reason=WATCH_NOT_FOUND detail=connect_services_seen:_2__resolved:_1",
            Diag.line(Event.State("Failed", "WATCH_NOT_FOUND", "connect services seen: 2, resolved: 1"), 9))
        // the whole WATCH_NOT_FOUND summary survives (its end holds the yes/no answers)
        val full = "connect services seen: 3, resolved: 2, at paired address: no, name match: yes"
        assertTrue(Diag.line(Event.State("Failed", "WATCH_NOT_FOUND", full), 1).endsWith("name_match:_yes"))
    }

    @Test fun hostileTextNeverGetsThrough() {
        val hostile = listOf(
            "line1\nline2", "\u0000nul", "<script>alert(1)</script>", "\"quoted\" & 'q'", "נועה", "a".repeat(5000),
            "t0k3n looks like this", "{\"json\":true}", "\u202Ertl-override", "C:\\path\\x", "tab\there",
        )
        for (h in hostile) {
            val l = Diag.line(Event.Failure(h, h), 1)
            assertTrue(h, l.length <= Diag.MAX_CHARS)
            assertTrue(h, l.all { it.code in 32..126 })
            assertTrue(h, !l.contains('\n') && !l.contains('"') && !l.contains('<') && !l.contains('{') && !l.contains('\\'))
            val w = Diag.word(h)
            assertTrue(h, w.length <= 60 && w.all { it.isLetterOrDigit() || it in "_.:-/" })
        }
        // a child's name in Hebrew does not survive as text (letters outside ASCII become _)
        assertTrue(!Diag.word("נועה").any { it.code > 127 })
        // only a real dotted IPv4 passes as an address
        for (bad in listOf("fe80::1", "192.168.1.300", "host.local", "1.2.3.4; rm", "")) assertEquals(bad, "-", Diag.ipv4(bad))
        assertEquals("192.0.2.7", Diag.ipv4("192.0.2.7"))
    }

    @Test fun theRingIsBoundedAndCountsSecondsFromTheRunStart() {
        val r = Diag.Ring(max = 5)
        r.add(Event.Step("A", 0), 10_000, newRun = true)
        r.add(Event.Step("B", 0), 13_500)
        assertEquals(listOf("+0s step A ms=0", "+3s step B ms=0"), r.all())
        repeat(10) { r.add(Event.Step("C$it", 0), 20_000) }
        assertEquals(5, r.all().size)
        assertEquals("+10s step C9 ms=0", r.all().last())
        r.add(Event.Step("N", 0), 50_000, newRun = true)
        assertEquals("+0s step N ms=0", r.all().last())
    }

    @Test fun restoreKeepsOnlyWellFormedLines() {
        val r = Diag.Ring()
        r.restore(listOf("+0s ok", "garbage", "+1s " + "x".repeat(400), "+2s ünicode", "+3s fine"))
        assertEquals(listOf("+0s ok", "+3s fine"), r.all())
    }

    @Test fun onlyDiagBuildsDiagnosticLines() {
        val dir = listOf(File("."), File("parent")).first { File(it, "src/next").isDirectory && File(it, "build.gradle.kts").isFile }
        val src = listOf("src/main/java", "src/next/java").map { File(dir, it) }.flatMap { d -> d.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList() }
        // DiagLog.add takes a Diag.Event (typed) only; no file passes a String to it
        for (f in src) {
            val t = f.readText()
            for (m in Regex("DiagLog\\.add\\(([^\\n]*)").findAll(t)) assertTrue("${f.name}: ${m.value}", m.groupValues[1].trimStart().startsWith("Diag.Event.") || m.groupValues[1].trimStart().startsWith("e,"))
        }
        val store = src.single { it.name == "DiagLog.kt" }.readText()
        assertTrue("never to logcat", !store.contains("Log.") && !store.contains("println"))
    }
}
