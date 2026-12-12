package com.fire17.parentcontrol.parent.android

import android.content.Context
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.OneTapApply
import com.fire17.parentcontrol.parent.wear.WearBridge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The ONLY place a one-tap change (watch, home-screen widget) is applied. Reads the switch (OFF = nothing
 * is applied, the answer is OFF), picks the child (the given id, else the stored one, else the only child),
 * and hands over to [OneTapApply], which makes the same controller calls the app makes by hand. Taps are
 * applied one at a time. Afterwards the retry loop is kicked (a waiting change is retried like any other)
 * and the watch is told the mode now in force.
 */
object OneTapRunner {
    private val one = Mutex()

    suspend fun apply(context: Context, action: OneTap.Action?, childId: String? = null): OneTapApply.Result {
        val app = context.applicationContext as? ParentApp ?: return OneTapApply.Result(OneTap.Outcome.FAILED, null)
        val r = one.withLock {
            val on = OneTapPrefs.isOn(app)
            val vault = app.controller.vault.value
            val id = if (childId != null) childId.takeIf { vault.child(it) != null }
            else OneTap.childFor(OneTapPrefs.child(app), vault.children.map { it.id })
            OneTapApply.run(app.controller, on, action, id, app.getString(R.string.rn_name_lock), OneTapPrefs.morningMinute(app))
        }
        if (r.outcome != OneTap.Outcome.OFF) app.kickRetry()
        // OFF answered → WearGate says NOTHING (or the one owed "off"); Play services is not called otherwise.
        WearBridge.on(app, com.fire17.parentcontrol.parent.logic.WearGate.Event.AFTER_TAP)
        return r
    }

    /** The words for a result (the toast; the watch has the same ones). */
    fun words(r: OneTapApply.Result): Int = if (r.kidAppOld) R.string.ot_out_kid_old else words(r.outcome)

    fun words(o: OneTap.Outcome): Int = when (o) {
        OneTap.Outcome.SENT -> R.string.ot_out_sent
        OneTap.Outcome.WAITING -> R.string.ot_out_waiting
        OneTap.Outcome.FAILED -> R.string.ot_out_failed
        OneTap.Outcome.NEEDS_APP -> R.string.ot_out_needs_app
        OneTap.Outcome.OFF -> R.string.ot_out_off
    }
}
