package com.fire17.parentcontrol.parent

import com.fire17.parentcontrol.parent.logic.OnboardingStage
import com.fire17.parentcontrol.parent.logic.OnboardingStage.Start
import com.fire17.parentcontrol.parent.logic.OnboardingStage.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OnboardingStageTest {

    private fun start(stored: String?, name: Boolean = false, children: Boolean = false) = OnboardingStage.start(stored, name, children)

    @Test fun freshInstallStartsWithTheWelcome() {
        assertEquals(Start.Run(Step.WELCOME), start(null))
    }

    @Test fun existingInstallationWithANameAndNoFileShowsNothingAndWritesDone() {
        assertEquals(Start.Over(markDone = true), start(null, name = true))
        assertEquals(Start.Over(markDone = true), start(null, name = true, children = true))
    }

    @Test fun killedMidwayResumesAtTheSameStep() {
        assertEquals(Start.Run(Step.SIGNIN), start("signin"))
        assertEquals(Start.Run(Step.NAME), start("name"))
        // killed after the name was saved but before "perms" was written: the name step again, field filled
        assertEquals(Start.Run(Step.NAME), start("name", name = true))
        assertEquals(Start.Run(Step.PERMS), start("perms", name = true))
        assertEquals(Start.Run(Step.PAIR), start("pair", name = true))
    }

    @Test fun aStepAfterTheNameWithoutANameAsksForTheNameFirst() {
        assertEquals(Start.Run(Step.NAME), start("perms"))
        assertEquals(Start.Run(Step.NAME), start("pair"))
        // before the name it does not matter
        assertEquals(Start.Run(Step.SIGNIN), start("signin"))
    }

    @Test fun laterOnTheConnectStepEndsTheFirstRun() {
        // "later" writes done; the parent has a name and no child
        assertEquals(Start.Over(markDone = false), start(OnboardingStage.DONE, name = true))
    }

    @Test fun aConnectedChildEndsTheFirstRunWhateverTheFileSays() {
        // killed between a successful pairing and writing "done"
        assertEquals(Start.Over(markDone = true), start("pair", name = true, children = true))
        assertEquals(Start.Over(markDone = false), start("done", name = true, children = true))
    }

    @Test fun doneWithNoNameShowsTheNameStepAlone() {
        // after "start over" on the unreadable-data screen the vault is empty but the file says done
        assertEquals(Start.NameOnly, start("done"))
    }

    @Test fun nothingOfTheFirstRunShowsOnceAChildExists() {
        // a child with no name cannot normally happen; if it does, the lock screen and today's name screen handle it
        assertEquals(Start.Over(markDone = false), start("done", children = true))
        assertEquals(Start.Over(markDone = true), start(null, children = true))
        for (w in listOf("signin", "name", "perms", "pair")) assertEquals(Start.Over(markDone = true), start(w, children = true))
    }

    @Test fun theFileIsReadLeniently() {
        assertEquals(Start.Run(Step.PERMS), start(" PERMS\n", name = true))
        assertEquals(Start.Over(markDone = false), start("done\n", name = true))
        // unreadable text = no file
        assertEquals(Start.Run(Step.WELCOME), start("garbage"))
        assertEquals(Start.Run(Step.WELCOME), start(""))
        assertEquals(Start.Over(markDone = true), start("garbage", name = true))
    }

    @Test fun wordsAndOrder() {
        assertNull(OnboardingStage.wordFor(Step.WELCOME))
        assertEquals(listOf("signin", "name", "perms", "pair"), listOf(Step.SIGNIN, Step.NAME, Step.PERMS, Step.PAIR).map { OnboardingStage.wordFor(it) })
        assertEquals(Step.SIGNIN, OnboardingStage.next(Step.WELCOME))
        assertEquals(Step.PAIR, OnboardingStage.next(Step.PERMS))
        assertNull(OnboardingStage.next(Step.PAIR))
        assertNull(OnboardingStage.previous(Step.WELCOME))
        assertEquals(Step.NAME, OnboardingStage.previous(Step.PERMS))
        // every stored word reads back as its own step
        for (s in Step.entries) s.word?.let { assertEquals(Start.Run(s), start(it, name = true)) }
    }
}
