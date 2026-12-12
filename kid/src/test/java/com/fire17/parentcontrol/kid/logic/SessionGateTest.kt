package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SessionGateTest {
    @Test fun strangersCappedSeparatelyFromParents() {
        val g = SessionGate(maxTotal = 4, maxUnpinned = 2)
        val s1 = g.tryEnter(false)!!
        assertNotNull(g.tryEnter(false))
        assertNull(g.tryEnter(false)) // third stranger refused
        assertNotNull(g.tryEnter(true)) // a parent still gets in
        assertNotNull(g.tryEnter(true))
        assertNull(g.tryEnter(true)) // total cap
        g.release(s1)
        g.release(s1) // double release is harmless
        assertEquals(3 to 1, g.counts())
        assertNotNull(g.tryEnter(false))
    }
}
