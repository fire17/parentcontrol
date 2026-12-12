package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.WearGate
import com.fire17.parentcontrol.parent.logic.WearGate.Do
import com.fire17.parentcontrol.parent.logic.WearGate.Event
import org.junit.Assert.assertEquals
import org.junit.Test

/** WearGate: with the switch off, Play services is never called, except "off" ONCE after the switch was turned off. */
class WearGateTest {
    /**
     * A tiny model of the stored settings + WearLink: the switch file and the "off owed" file, the switch
     * flipped only through [switch] (like OneTapPrefs.setOn), and SEND_OFF_ONCE clearing the owed flag
     * (like WearLink after its one write). Returns what each event does.
     */
    private class Phone(var on: Boolean = false, var owed: Boolean = false) {
        fun switch(to: Boolean) { owed = WearGate.offOwedAfterSwitch(on, to, owed); on = to }
        fun event(e: Event): Do = WearGate.act(e, on, owed).also { if (it == Do.SEND_OFF_ONCE) owed = false }
        /** A fresh process: memory is gone, the two files stay. */
        fun restart() = Phone(on, owed)
    }

    private val every = Event.entries

    @Test fun never_turned_on_does_nothing_for_every_event() {
        val p = Phone()
        repeat(3) { for (e in every) assertEquals("$e", Do.NOTHING, p.event(e)) }
        // A fresh process, still never on.
        val q = p.restart()
        for (e in every) assertEquals("$e", Do.NOTHING, q.event(e))
    }

    @Test fun turned_on_sends_the_state_and_the_page_asks_about_the_watch() {
        val p = Phone()
        p.switch(true)
        for (e in every - Event.PAGE_OPENED) assertEquals("$e", Do.SEND_STATE, p.event(e))
        assertEquals(Do.ASK_CONNECTED, p.event(Event.PAGE_OPENED))
    }

    @Test fun turned_off_sends_off_exactly_once_then_nothing_for_every_later_event() {
        val p = Phone()
        p.switch(true)
        p.event(Event.SETTINGS_CHANGED)
        p.switch(false)
        assertEquals(Do.SEND_OFF_ONCE, p.event(Event.SETTINGS_CHANGED))
        repeat(3) { for (e in every) assertEquals("$e", Do.NOTHING, p.event(e)) }
    }

    @Test fun page_opened_while_off_does_nothing_even_while_off_is_owed() {
        val p = Phone()
        p.switch(true); p.switch(false)
        assertEquals(Do.NOTHING, p.event(Event.PAGE_OPENED))
        // The owed write still goes out with the next real event, once.
        assertEquals(Do.SEND_OFF_ONCE, p.event(Event.AFTER_TAP))
        assertEquals(Do.NOTHING, p.event(Event.AFTER_TAP))
    }

    @Test fun off_owed_survives_a_process_death() {
        // On in an earlier process; the process died; the parent turns it off in a fresh one.
        val p = Phone(on = true).restart()
        p.switch(false)
        val fresh = p.restart() // even if the process dies again before the write
        assertEquals(Do.SEND_OFF_ONCE, fresh.event(Event.APP_START))
        for (e in every) assertEquals("$e", Do.NOTHING, fresh.event(e))
        for (e in every) assertEquals("$e", Do.NOTHING, fresh.restart().event(e))
    }

    @Test fun on_again_cancels_the_owed_off() {
        val p = Phone()
        p.switch(true); p.switch(false); p.switch(true)
        assertEquals(Do.SEND_STATE, p.event(Event.SETTINGS_CHANGED))
        p.switch(false)
        assertEquals(Do.SEND_OFF_ONCE, p.event(Event.VAULT_CHANGED))
        assertEquals(Do.NOTHING, p.event(Event.SETTINGS_CHANGED))
    }

    @Test fun off_to_off_owes_nothing() {
        val p = Phone()
        p.switch(false)
        for (e in every) assertEquals("$e", Do.NOTHING, p.event(e))
    }
}
