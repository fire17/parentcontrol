package com.fire17.parentcontrol.kid

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The kid's listen loop sets iroh's log level once per process; a throw from it never stops a bind. */
class IrohLogOnceTest {
    @Test fun calledOnceAndAThrowNeverEscapes() {
        IrohLogOnce.resetForTest()
        var calls = 0
        repeat(3) { IrohLogOnce.off { calls++ } }
        assertEquals(1, calls)
        IrohLogOnce.resetForTest()
        IrohLogOnce.off { throw RuntimeException("failed to set global default subscriber") }
        var again = 0
        IrohLogOnce.off { again++ }
        assertEquals("a failed second init counts as set: never retried", 0, again)
        IrohLogOnce.resetForTest()
    }

    @Test fun theListenLoopUsesTheGuardOnly() {
        val dir = listOf(File("."), File("kid")).first { File(it, "src/main/java/com/fire17/parentcontrol/kid/IrohTransport.kt").isFile }
        val t = File(dir, "src/main/java/com/fire17/parentcontrol/kid/IrohTransport.kt").readText()
        assertTrue(t.contains("IrohLogOnce.off { setLogLevel(LogLevel.OFF) }"))
        assertEquals("setLogLevel is called in exactly one place", 1, Regex("setLogLevel\\(").findAll(t).count())
    }
}
