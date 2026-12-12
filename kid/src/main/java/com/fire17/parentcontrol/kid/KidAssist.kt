package com.fire17.parentcontrol.kid

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * 0.2.0 — the kid app as the phone's default digital assistant (owner's request, 2026-12-02).
 *
 * Why: the active assistant may bring its own screen over any app, so the guard can show the block
 * screen WITHOUT the "display over other apps" permission, and the system keeps this service bound.
 * Shapes copied from a sibling app's Interaction.kt, which is selectable as the assistant on the owner's
 * phones. NOT yet verified on a device for this app.
 *
 * Privacy (DESIGN D7), enforced here and not only promised:
 *  - the assistant never receives screen content: both show contexts are disabled, the session is
 *    always shown with flags 0, and onHandleAssist / onHandleScreenshot are not overridden;
 *  - no microphone: the app has no audio permission at all, and the recognition service below
 *    answers "busy" to everyone;
 *  - the assistant gesture only opens the kid's own home screen (mode, call a parent, emergency).
 *
 * Becoming the assistant is a choice a person makes in Android's settings. Nothing here requests it.
 */
class KidAssistService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        me = this
        try {
            setDisabledShowContext(VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT)
        } catch (t: Throwable) { /* not active yet: the session disables them again */ }
        GuardService.start(this)
        try { Kid.get(this).changed() } catch (t: Throwable) { /* UI refresh only */ }
    }

    override fun onShutdown() {
        if (me === this) me = null
        try { Kid.get(this).changed() } catch (t: Throwable) { /* UI refresh only */ }
        super.onShutdown()
    }

    companion object {
        const val ARG_FROM = "from"
        const val FROM_BLOCK = "block"
        private const val BLOCK_VALID_MS = 5_000L

        @Volatile private var me: KidAssistService? = null
        @Volatile private var blockAt = 0L

        /** The system has this service bound as the active assistant right now. */
        fun isLive(): Boolean = me != null

        /** A parent switched the assistant off (KidControl): stop counting on the old binding. */
        internal fun dropped() { me = null }

        /** Guard: ask the system to bring the block screen up through the assistant session. */
        fun showBlock(): Boolean {
            val s = me ?: return false
            return try {
                s.showSession(Bundle().apply { putString(ARG_FROM, FROM_BLOCK) }, 0) // flags 0: no screen content, ever
                true
            } catch (t: Throwable) {
                false
            }
        }

        /** Set by our own session only; an outside app starting [KidAssistActivity] cannot set it. */
        internal fun markBlock() { blockAt = SystemClock.elapsedRealtime() }

        internal fun takeBlock(): Boolean {
            val at = blockAt
            blockAt = 0L
            return at != 0L && SystemClock.elapsedRealtime() - at < BLOCK_VALID_MS
        }
    }
}

class KidAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = KidAssistSession(this)
}

/** One assistant session: open the kid's screen through the assistant path, then get out of the way. */
class KidAssistSession(ctx: Context) : VoiceInteractionSession(ctx) {
    override fun onCreate() {
        super.onCreate()
        try { setDisabledShowContext(SHOW_WITH_ASSIST or SHOW_WITH_SCREENSHOT) } catch (t: Throwable) { /* older builds */ }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        if (args?.getString(KidAssistService.ARG_FROM) == KidAssistService.FROM_BLOCK) KidAssistService.markBlock()
        val i = Intent(context, KidAssistActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        try {
            startAssistantActivity(i)
        } catch (t: Throwable) {
            try { context.startActivity(i) } catch (t2: Throwable) { /* nothing more to try */ }
        }
        hide()
    }
}

/**
 * Required by Android's assistant rules. This app offers no speech recognition and has no
 * microphone permission: anyone asking gets a clean "busy", never a hang.
 */
class KidRecognitionService : RecognitionService() {
    override fun onStartListening(intent: Intent?, listener: Callback?) {
        try { listener?.error(SpeechRecognizer.ERROR_RECOGNIZER_BUSY) } catch (t: Throwable) { /* caller gone */ }
    }

    override fun onCancel(listener: Callback?) {}
    override fun onStopListening(listener: Callback?) {}
}

/**
 * Where the assistant path lands (also the ACTION_ASSIST target Android requires). It only forwards
 * to the kid's home screen and closes. Whether the block card shows is decided by a flag only our
 * own session can set, never by anything in the incoming intent.
 */
class KidAssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        forward()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        forward()
    }

    private fun forward() {
        val blocked = KidAssistService.takeBlock()
        try {
            startActivity(
                Intent(this, HomeActivity::class.java)
                    .putExtra(HomeActivity.EXTRA_BLOCKED, blocked)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            )
        } catch (t: Throwable) { /* home could not be started: nothing to show */ }
        finish()
    }
}
