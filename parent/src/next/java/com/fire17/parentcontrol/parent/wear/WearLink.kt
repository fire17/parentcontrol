package com.fire17.parentcontrol.parent.wear

import android.content.Context
import com.fire17.parentcontrol.parent.android.OneTapPrefs
import com.fire17.parentcontrol.parent.android.OneTapRunner
import com.fire17.parentcontrol.parent.android.ParentApp
import com.fire17.parentcontrol.parent.logic.OneTap
import com.fire17.parentcontrol.parent.logic.WatchWire
import com.fire17.parentcontrol.parent.logic.WearGate
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/*
 * -Pnext only (src/next): the phone's end of the watch link, Google Play services Wearable Data Layer.
 *
 * What travels (WatchWire in logic/OneTap.kt, tested):
 *   watch -> phone  MessageClient request on /pc/onetap, payload = ONE action name (e.g. "LOCK_ALL").
 *   phone -> watch  the request's reply "<OUTCOME>|<NOW>" (e.g. "SENT|LIMITED").
 *   phone -> watch  DataClient item /pc/onetap/state, key "s" = "<on>|<buttons>|<NOW>"; off = "0||-".
 * Nothing else: no child name, id, number, app, usage or request; no vault, key or endpoint id. Nothing is
 * logged. The Data Layer only delivers between apps with the SAME application id and the SAME signing key.
 */

/**
 * The phone's watch link. It does ONLY what [WearGate.act] returns for each event (pure, tested):
 * - switch off (and no "off" owed): NOTHING. No Wearable client is created, no data item is written, the
 *   vault is not watched. The v2 app then behaves exactly as today.
 * - switch on: SEND_STATE (buttons, mode, on), and the vault is watched for changes.
 * - after the parent turned it off: SEND_OFF_ONCE, "0||-" written ONCE; the owed flag (a file, so it works
 *   after a restart) is cleared and the vault watcher is cancelled. Then NOTHING for every later event.
 */
object WearLink : WearBridge.Impl {
    private val lock = Any()
    /** The vault watcher: alive only while the switch is on. */
    private var watcher: Job? = null

    fun install(app: ParentApp) {
        val first = synchronized(lock) { (WearBridge.impl == null).also { WearBridge.impl = this } }
        if (first) on(app, WearGate.Event.APP_START)
    }

    override fun on(ctx: Context, event: WearGate.Event) {
        val app = ctx.applicationContext as? ParentApp ?: return
        if (WearBridge.impl == null) WearBridge.impl = this
        when (WearGate.act(event, OneTapPrefs.isOn(app), OneTapPrefs.offOwed(app))) {
            WearGate.Do.NOTHING, WearGate.Do.ASK_CONNECTED -> Unit
            WearGate.Do.SEND_STATE -> { put(app, stateFor(app, app.controller.vault.value)); watch(app) }
            WearGate.Do.SEND_OFF_ONCE -> {
                stopWatching()
                put(app, WatchWire.state(false, emptyList(), null))
                OneTapPrefs.clearOffOwed(app)
            }
        }
    }

    /** Vault changes while on: each one is an event for the gate (it stops sending the moment the switch is off). */
    private fun watch(app: ParentApp) {
        synchronized(lock) {
            if (watcher?.isActive == true) return
            watcher = app.scope.launch {
                app.controller.vault.map { stateFor(app, it) }.distinctUntilChanged().drop(1)
                    .collect { on(app, WearGate.Event.VAULT_CHANGED) }
            }
        }
    }

    private fun stopWatching() {
        synchronized(lock) { watcher?.cancel(); watcher = null }
    }

    private fun stateFor(ctx: Context, vault: com.fire17.parentcontrol.parent.logic.Vault): String {
        val on = OneTapPrefs.isOn(ctx)
        val id = OneTap.childFor(OneTapPrefs.child(ctx), vault.children.map { it.id })
        val now = id?.let { OneTap.now(vault.child(it), System.currentTimeMillis()) }
        return WatchWire.state(on, OneTapPrefs.buttons(ctx), now)
    }

    /** Reached only from SEND_STATE / SEND_OFF_ONCE above. */
    private fun put(ctx: Context, state: String) {
        try {
            val req = PutDataMapRequest.create(WatchWire.PATH_STATE)
            req.dataMap.putString(WatchWire.KEY_STATE, state)
            req.setUrgent()
            Wearable.getDataClient(ctx).putDataItem(req.asPutDataRequest())
        } catch (e: Exception) {
            // No Play services / no watch: nothing to tell.
        }
    }

    /** "Is a watch connected?": only when the gate says ASK_CONNECTED (switch on); else not asked (null). */
    override fun connected(ctx: Context, onResult: (Boolean?) -> Unit) {
        val ask = WearGate.act(WearGate.Event.PAGE_OPENED, OneTapPrefs.isOn(ctx), OneTapPrefs.offOwed(ctx))
        if (ask != WearGate.Do.ASK_CONNECTED) return onResult(null)
        try {
            Wearable.getNodeClient(ctx).connectedNodes
                .addOnSuccessListener { onResult(it.isNotEmpty()) }
                .addOnFailureListener { onResult(null) }
        } catch (e: Exception) {
            onResult(null)
        }
    }
}

/**
 * Started by Play services when the watch sends a request on /pc/onetap (intent filter in src/next's
 * manifest, path-limited). Applies through [OneTapRunner] (the switch is checked there; OFF = nothing is
 * applied and the answer is "OFF|-") and answers with the outcome and the mode now in force.
 */
class OneTapWearService : WearableListenerService() {
    override fun onRequest(nodeId: String, path: String, data: ByteArray): Task<ByteArray>? {
        if (path != WatchWire.PATH_TAP) return null
        val app = applicationContext as? ParentApp ?: return null
        WearLink.install(app)
        val done = TaskCompletionSource<ByteArray>()
        app.scope.launch {
            val r = try { OneTapRunner.apply(app, WatchWire.parseTap(data)) } catch (e: Exception) { null }
            done.setResult(if (r == null) WatchWire.reply(OneTap.Outcome.FAILED, null) else WatchWire.reply(r.outcome, r.now, r.kidAppOld))
        }
        return done.task
    }
}
