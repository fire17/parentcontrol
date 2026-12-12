package com.fire17.parentcontrol.kid.logic

/**
 * First setup on the child's phone (KID-V2-DESIGN §4, slice 1: hello → the connection code → connected).
 *
 * THE RULE (lead, 3 Dec): a phone that already has a connected parent when the app starts NEVER sees any
 * setup screen, whatever any file says. After a parent connects, setup continues ONLY in the same SETUP
 * SESSION that watched `isPaired` go from false to true ([PairWatch], memory only, never a file). The kid
 * app is a launcher whose process can live for weeks, so "this run" is the setup session, not the process:
 * the watch is fed only while a setup page is open and is reset whenever none is ([watchActive]).
 */
object FirstSetup {
    /** PERMS / READY (slice 2): the permission pages and "the phone is ready", only after CONNECTED. */
    enum class Step { HELLO, CODE, CONNECTED, PERMS, READY }

    /** The steps that exist only after a parent connected in this setup session. */
    private val AFTER_CONNECT = setOf(Step.CONNECTED, Step.PERMS, Step.READY)

    /**
     * Opened by itself when the app starts? Only on a phone with no connected parent whose flag file says
     * setup was never finished or dismissed. [done] null = the flag could not be read: no setup.
     */
    fun autoStart(paired: Boolean, done: Boolean?): Step? = if (!paired && done == false) Step.HELLO else null

    /**
     * What `Root` shows: a setup page, or null = exactly today's screens. [active] is the page the person was
     * on (saved across a recreation, e.g. after Android's role dialog); [pairedThisRun] is [PairWatch.pairedHere].
     */
    fun screen(paired: Boolean, pairedThisRun: Boolean, active: Step?): Step? = when {
        active == null -> null
        paired && !pairedThisRun -> null // connected at start (or by another run): never setup
        paired -> if (active == Step.PERMS || active == Step.READY) active else Step.CONNECTED // connected while this session watched
        active in AFTER_CONNECT -> null // no parent any more: nothing to confirm, no permission pages
        else -> active
    }

    /**
     * A saved page that no longer applies ([shown] null while [active] is set, e.g. the phone was already
     * connected) is dropped at once, with the watch reset: it must never wake up later by itself.
     */
    fun dropSaved(active: Step?, shown: Step?): Boolean = active != null && shown == null

    /** Feed (and keep) the watch only while a setup page is open; with none open it is reset. */
    fun watchActive(active: Step?): Boolean = active != null

    /** The saved page back from its name (rememberSaveable keeps a String); anything unknown = none. */
    fun restore(saved: String?): Step? = Step.entries.firstOrNull { it.name == saved }
}

/**
 * Watches `isPaired` within ONE setup session (fed through [step]; reset when no setup page is open or setup
 * is left). [pairedHere] becomes true only after this session has seen the phone NOT paired and then paired.
 * A phone paired from the first look never sets it. Memory only.
 */
class PairWatch {
    private var sawUnpaired = false

    @Volatile var pairedHere: Boolean = false
        private set

    /** Feed every fresh `isPaired()` reading; returns [pairedHere]. */
    @Synchronized fun observe(paired: Boolean): Boolean {
        if (!paired) sawUnpaired = true else if (sawUnpaired) pairedHere = true
        return pairedHere
    }

    /** A setup session ended (or none is open): forget everything seen. */
    @Synchronized fun reset() {
        sawUnpaired = false
        pairedHere = false
    }

    /**
     * One reading inside the setup session [active] (null = no setup page open): with none open the watch
     * is reset and says false, so a pairing outside setup can never count for a later setup page.
     */
    @Synchronized fun step(paired: Boolean, active: FirstSetup.Step?): Boolean {
        if (!FirstSetup.watchActive(active)) { reset(); return false }
        return observe(paired)
    }
}
