package com.fire17.parentcontrol.kid.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The block card may already be on screen when another app gets blocked. It then has to show the NEW app's
 * reason and the NEW app's note from the parent, and "ask permission" has to ask for the NEW app (review,
 * 2026-12-03: it kept the previous app's). That works only if every block goes through `Kid.setBlock`,
 * which bumps the counter the card observes. So: nobody else may write the two fields, and the card must
 * read them through the counter. (The behaviour itself is checked on the real screen by KidShotsTest 1e.)
 */
class BlockSetTest {
    private val root = File("src/main/java")

    private fun sources() = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()

    @Test fun `only Kid setBlock writes what the block card is about`() {
        assertTrue("run from the kid module", root.isDirectory)
        val writers = sources().filter { f ->
            f.readLines().any { l -> Regex("""(?<!val )(?<!var )\b(lastBlock|blockedPkg)\s*=[^=]""").containsMatchIn(l.substringBefore("//")) }
        }.map { it.name }
        assertEquals(listOf("Kid.kt"), writers)
    }

    @Test fun `the block card reads the reason, the note and the ask target through the block counter`() {
        val home = sources().single { it.name == "HomeActivity.kt" }.readText()
        assertTrue(home.contains("kid.blockSeq.collectAsState()"))
        assertTrue(home.contains("remember(blockSeq) { kid.lastBlock }"))
        assertTrue(home.contains("remember(blockSeq) { kid.blockedPkg }"))
        // and nowhere on the card directly, where a second block would not be seen
        assertEquals(1, Regex("""kid\.lastBlock""").findAll(home).count())
        assertEquals(1, Regex("""kid\.blockedPkg""").findAll(home).count())
    }

    @Test fun `a dismissed card does not come back when the screen is recreated`() {
        val home = sources().single { it.name == "HomeActivity.kt" }.readText()
        assertTrue(home.contains("intent?.removeExtra(EXTRA_BLOCKED)"))
    }
}
