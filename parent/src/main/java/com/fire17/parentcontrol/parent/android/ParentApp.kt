package com.fire17.parentcontrol.parent.android

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.net.IrohTransport
import computer.iroh.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Process-wide objects: one encrypted vault, one iroh endpoint, one controller, one retry loop.
 *
 * Background retry: while the app process is alive, pending changes are retried when they are due
 * ([ParentController.nextRetryAt], backoff in the logic) and right away when the network comes back.
 * NOT done: retry after Android kills the process (would need WorkManager, not cached under the
 * hold). The pending change is saved, so it is retried the next time the app is opened.
 */
class ParentApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var controller: ParentController
        private set
    /** Shared by every activity: locked on start and whenever the app leaves the screen. */
    val lockPolicy = com.fire17.parentcontrol.parent.logic.LockPolicy()
    private var retryJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        lateinit var c: ParentController
        val transport = IrohTransport(
            secretKey = { c.secretKey { SecretKey.generate().toBytes() } },
            hasNetwork = { hasValidatedInternet() },
            // The diag ring (v2 only; the old app has no installer, so this does nothing there): class names, never messages.
            onStart = { ok, cls, net -> com.fire17.parentcontrol.parent.wear.WatchInstallBridge.transportStart(ok, cls, net) },
        )
        c = ParentController(store = KeystoreVaultStore(this), transport = transport)
        controller = c
        // -Pnext only (src/next/java): the watch link (and the Genie link). The old build's twin is empty.
        com.fire17.parentcontrol.parent.next.NextHooks.start(this)
        watchNetwork()
        kickRetry()
        RequestCheck.sync(this) // the optional background check for requests: off unless the parent turned it on
    }

    /** (Re)starts the retry loop; it ends by itself when nothing is waiting. */
    fun kickRetry() {
        if (retryJob?.isActive == true) return
        retryJob = scope.launch {
            while (controller.hasRetryablePending()) {
                val due = controller.nextRetryAt() ?: break
                val wait = due - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                try { controller.retryDue() } catch (e: Exception) { delay(5_000) }
                controller.retrySave()
            }
        }
    }

    /** true = a validated internet connection, false = none, null = cannot tell. ACCESS_NETWORK_STATE is in the baseline. */
    private fun hasValidatedInternet(): Boolean? = try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (e: Exception) { null }

    private fun watchNetwork() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    retryJob?.cancel()
                    retryJob = null
                    scope.launch { try { controller.retryNow() } catch (e: Exception) { } ; kickRetry() }
                }
            })
        } catch (e: Exception) {
            // Without the callback the timed retries still run.
        }
    }
}

val Context.parentApp: ParentApp get() = applicationContext as ParentApp
