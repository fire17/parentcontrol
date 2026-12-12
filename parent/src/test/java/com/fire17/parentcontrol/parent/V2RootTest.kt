package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.OnboardingStage
import com.fire17.parentcontrol.parent.logic.V2Root
import com.fire17.parentcontrol.parent.logic.V2RootRule
import org.junit.Assert.assertEquals
import org.junit.Test

/** Parent v2's root: the first run never stands in front of the app lock once a child exists. */
class V2RootTest {
    private fun due(stored: String?, hasName: Boolean, children: Int) =
        OnboardingStage.start(stored, hasName, children > 0) !is OnboardingStage.Start.Over

    private fun root(stored: String?, hasName: Boolean, children: Int, locked: Boolean, showing: Boolean = false, unreadable: Boolean = false) =
        V2RootRule.of(unreadable, children, due(stored, hasName, children), showing, locked)

    @Test fun a_child_and_locked_is_always_the_lock_screen_never_the_first_run_or_the_shell() {
        for (stored in listOf(null, "signin", "name", "perms", "pair", "done", "garbage"))
            for (hasName in listOf(true, false))
                for (n in listOf(1, 2, 5)) {
                    assertEquals("stored=$stored name=$hasName children=$n", V2Root.LOCK, root(stored, hasName, n, locked = true))
                    // Even with the first run still on screen (its "connected" page): locked means the lock screen.
                    assertEquals(V2Root.LOCK, root(stored, hasName, n, locked = true, showing = true))
                }
    }

    @Test fun no_child_and_the_first_run_not_done_is_the_first_run_without_a_lock_prompt() {
        for (stored in listOf(null, "signin", "name", "perms", "pair"))
            for (locked in listOf(true, false))
                assertEquals("stored=$stored locked=$locked", V2Root.FIRST_RUN, root(stored, hasName = false, children = 0, locked = locked))
        // A name saved and the run resumed at a later step: still the first run.
        assertEquals(V2Root.FIRST_RUN, root("perms", hasName = true, children = 0, locked = true))
        // "done" but no name (start over on the unreadable screen): the name step alone.
        assertEquals(V2Root.FIRST_RUN, root("done", hasName = false, children = 0, locked = true))
    }

    @Test fun no_child_and_done_is_the_lock_then_the_shells_empty_home() {
        assertEquals(V2Root.LOCK, root("done", hasName = true, children = 0, locked = true))
        assertEquals(V2Root.SHELL, root("done", hasName = true, children = 0, locked = false))
        // An installation from before the first run (a name, no file): the first run is over.
        assertEquals(V2Root.SHELL, root(null, hasName = true, children = 0, locked = false))
    }

    @Test fun a_child_and_unlocked_is_the_shell_unless_the_first_runs_last_page_is_still_showing() {
        assertEquals(V2Root.SHELL, root("pair", hasName = true, children = 1, locked = false))
        assertEquals(V2Root.FIRST_RUN, root("done", hasName = true, children = 1, locked = false, showing = true))
    }

    @Test fun unreadable_data_skips_the_first_run_but_never_the_lock() {
        for (n in listOf(0, 1)) for (stored in listOf(null, "signin", "done")) {
            assertEquals(V2Root.LOCK, root(stored, hasName = false, children = n, locked = true, unreadable = true))
            assertEquals(V2Root.UNREADABLE, root(stored, hasName = false, children = n, locked = false, unreadable = true))
        }
    }
}
