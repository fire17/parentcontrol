package com.fire17.parentcontrol.parent.watchinstall

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.AtomicFile
import android.widget.Toast
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.android.ParentApp
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchAppSource
import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchInstall
import com.fire17.parentcontrol.parent.logic.WatchInstall.Event
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstall.State
import com.fire17.parentcontrol.parent.logic.WatchInstallGate
import com.fire17.parentcontrol.parent.wear.WatchInstallBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/*
 * -Pnext only: "Install on the watch". Installs / updates the carried watch.apk on the paired watch over wireless
 * debugging, from the watch page's button or (opt-in, default OFF) when the app is opened.
 *
 * NOTHING runs until the parent presses "Set up" on the watch page the first time (WatchInstallGate, tested): before
 * that, installing this object only sets WatchInstallBridge.impl; no file is written, no key is made, no network
 * search starts and no socket opens. No background service, no new permission.
 *
 * Network use, exactly: (1) while the watch page is open and the phone is not paired, an mDNS search for the watch's
 * "Pair new device" screen (_adb-tls-pairing._tcp) on the home Wi-Fi; (2) on "Pair": one TLS connection to that screen;
 * (3) on "Install" / "Update" (or the opt-in auto-update when the app is opened): an mDNS search for the paired watch
 * (_adb-tls-connect._tcp, the service named with the watch's id learnt at pairing) and one TLS connection to it, which
 * runs ONLY WatchCommands (read our version, install the carried file). Nothing is logged.
 *
 * Files (app-private, not secret): watchinstall.setup ("1" once "Set up" was pressed), watchinstall.guid (the paired
 * watch's id), watchinstall.seen (version code the watch reported last), watchinstall.auto ("on"/"off", default off).
 * The ADB key lives in the Android Keystore (AdbKey), never in a file.
 */
object WatchInstaller : WatchInstallBridge.Impl {
    private const val SETUP = "watchinstall.setup"
    private const val GUID = "watchinstall.guid"
    private const val SEEN = "watchinstall.seen"
    private const val AUTO = "watchinstall.auto"
    private const val PAIRING_TYPE = "_adb-tls-pairing._tcp"
    private const val CONNECT_TYPE = "_adb-tls-connect._tcp"
    private const val SEARCH_MS = 12_000L
    private const val AUTO_EVERY_MS = 10 * 60_000L

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-install").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)

    private val _state = MutableStateFlow<State>(State.NotStarted)
    override val state: StateFlow<State> get() = _state
    private val _pairingSeen = MutableStateFlow<String?>(null)
    override val pairingSeen: StateFlow<String?> get() = _pairingSeen

    private var pairingSearch: NsdManager.DiscoveryListener? = null
    private var lastAutoAt = 0L
    private var autoFailureShown = false

    /** From NextHooks at app start: only makes the installer reachable and reads which state the files say. */
    fun start(app: ParentApp) {
        WatchInstallBridge.impl = this
        _state.value = restored(app)
    }

    private fun restored(ctx: Context): State = when {
        read(ctx, SETUP) != "1" -> State.NotStarted
        paired(ctx) -> State.Paired(lastSeenCode(ctx))
        else -> State.NotPaired
    }

    private fun paired(ctx: Context) = read(ctx, GUID) != null && AdbKey.exists()

    private fun event(e: Event) { _state.value = WatchInstall.next(_state.value, e) }

    private fun gate(ctx: Context, e: WatchInstallGate.Event) = WatchInstallGate.act(
        e, setUp = read(ctx, SETUP) == "1", paired = paired(ctx), autoUpdate = autoUpdate(ctx),
        carriedCode = carried(ctx)?.versionCode, lastSeenCode = lastSeenCode(ctx),
    )

    // ---- WatchInstallBridge.Impl

    override fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    override fun carried(ctx: Context): WatchApp? = WatchAppSource(
        open = { name -> try { ctx.assets.open(name) } catch (e: java.io.IOException) { null } },
        length = { name -> try { ctx.assets.openFd(name).use { it.length.takeIf { l -> l > 0 } } } catch (e: Exception) { null } },
    ).carried()

    override fun lastSeenCode(ctx: Context): Long? = read(ctx, SEEN)?.toLongOrNull()
    override fun autoUpdate(ctx: Context): Boolean = read(ctx, AUTO) == "on"
    override fun setAutoUpdate(ctx: Context, on: Boolean): Boolean = write(ctx, AUTO, if (on) "on" else "off")

    override fun pageOpened(ctx: Context) {
        if (gate(ctx, WatchInstallGate.Event.PAGE_OPENED) == WatchInstallGate.Do.SEARCH_PAIRING) startPairingSearch(ctx)
    }

    override fun pageClosed(ctx: Context) = stopPairingSearch(ctx)

    override fun setUp(ctx: Context) {
        if (!supported()) return
        if (gate(ctx, WatchInstallGate.Event.SETUP_PRESSED) != WatchInstallGate.Do.START_SETUP) return
        if (!write(ctx, SETUP, "1")) return
        event(Event.SetUp)
        startPairingSearch(ctx)
    }

    override fun pair(ctx: Context, code: String, manualAddress: String?) {
        if (!supported() || WatchInstall.busy(_state.value)) return
        if (gate(ctx, WatchInstallGate.Event.PAIR_PRESSED) != WatchInstallGate.Do.PAIR) return
        val clean = WatchInstall.cleanCode(code)
        val target = manualAddress?.takeIf { it.isNotBlank() }?.let { WatchInstall.parseAddress(it) }
            ?: _pairingSeen.value?.let { WatchInstall.parseAddress(it) }
        event(Event.PairStarted)
        when {
            clean == null -> { event(Event.PairFailed(Reason.BAD_CODE)); return }
            target == null -> { event(Event.PairFailed(Reason.PAIRING_NOT_FOUND)); return }
        }
        scope.launch {
            val key = AdbKey.create()
            if (key == null) { event(Event.PairFailed(Reason.OTHER)); return@launch }
            try {
                val guid = AdbLink.pair(target!!.first, target.second, clean!!, key)
                write(ctx, GUID, guid.ifEmpty { "-" })
                write(ctx, SEEN, null)
                stopPairingSearch(ctx)
                event(Event.PairOk)
            } catch (e: AdbFailure) {
                event(Event.PairFailed(e.reason))
            } catch (e: Exception) {
                event(Event.PairFailed(Reason.OTHER))
            }
        }
    }

    override fun install(ctx: Context) {
        if (!supported() || WatchInstall.busy(_state.value)) return
        if (gate(ctx, WatchInstallGate.Event.INSTALL_PRESSED) != WatchInstallGate.Do.INSTALL) return
        scope.launch { runInstall(ctx, auto = false) }
    }

    override fun appOpened(ctx: Context) {
        val now = System.currentTimeMillis()
        // Cheap checks first, on the caller's thread: before set-up or with the switch off, nothing is started at all.
        if (!supported() || read(ctx, SETUP) != "1" || !autoUpdate(ctx)) return
        if (now - lastAutoAt < AUTO_EVERY_MS || WatchInstall.busy(_state.value)) return
        scope.launch {
            if (gate(ctx, WatchInstallGate.Event.APP_OPENED) != WatchInstallGate.Do.INSTALL) return@launch
            lastAutoAt = now
            runInstall(ctx, auto = true)
        }
    }

    override fun forget(ctx: Context) {
        if (WatchInstall.busy(_state.value)) return
        AdbKey.forget()
        write(ctx, GUID, null)
        write(ctx, SEEN, null)
        event(Event.Forget)
        if (read(ctx, SETUP) == "1") startPairingSearch(ctx)
    }

    // ---- the install run (on the worker thread)

    private suspend fun runInstall(ctx: Context, auto: Boolean) {
        val carried = carried(ctx) ?: return
        val key = AdbKey.load() ?: run { event(Event.InstallStarted); event(Event.Failed(Reason.NOT_PAIRED_ANY_MORE)); return }
        event(Event.InstallStarted)
        val guid = read(ctx, GUID)?.takeIf { it != "-" }
        val target = findService(ctx, CONNECT_TYPE) { name -> guid == null || name == guid }
        if (target == null) { fail(ctx, Reason.WATCH_NOT_FOUND, auto); return }
        event(Event.Found)
        try {
            AdbLink.connect(target.first, target.second, key).use { session ->
                val installed = WatchCommands.installedVersion(session.run(WatchCommands.Cmd.AskVersion))
                installed?.let { write(ctx, SEEN, it.toString()) }
                event(Event.VersionKnown(installed, carried))
                if (_state.value != State.Installing) {
                    if (installed == null) write(ctx, SEEN, null)
                    return
                }
                val size = ctx.assets.openFd(WatchAppSource.APK_ASSET).use { it.length }
                val out = ctx.assets.open(WatchAppSource.APK_ASSET).use { apk -> session.run(WatchCommands.Cmd.Install(size), apk) }
                when (val r = WatchCommands.installOutcome(out)) {
                    WatchCommands.InstallOutcome.OK -> {
                        write(ctx, SEEN, carried.versionCode.toString())
                        event(Event.Installed(carried.versionName))
                        if (auto) toast(ctx, ctx.getString(R.string.wi_auto_done, carried.versionName))
                    }
                    else -> fail(ctx, reasonOf(r), auto)
                }
            }
        } catch (e: AdbFailure) {
            fail(ctx, e.reason, auto)
        } catch (e: Exception) {
            fail(ctx, Reason.CONNECTION_LOST, auto)
        }
    }

    private suspend fun fail(ctx: Context, reason: Reason, auto: Boolean) {
        event(Event.Failed(reason))
        if (reason == Reason.NOT_PAIRED_ANY_MORE) { write(ctx, GUID, null); AdbKey.forget() }
        // Auto-update says so once per app run (e.g. wireless debugging is off), never on every opening.
        if (auto && !autoFailureShown) {
            autoFailureShown = true
            toast(ctx, ctx.getString(if (reason == Reason.WATCH_NOT_FOUND) R.string.wi_auto_not_found else R.string.wi_auto_failed))
        }
    }

    private fun reasonOf(r: WatchCommands.InstallOutcome) = when (r) {
        WatchCommands.InstallOutcome.OK -> Reason.OTHER
        WatchCommands.InstallOutcome.NEWER_ON_WATCH -> Reason.NEWER_ON_WATCH
        WatchCommands.InstallOutcome.SIGNED_DIFFERENTLY -> Reason.SIGNED_DIFFERENTLY
        WatchCommands.InstallOutcome.NO_SPACE -> Reason.NO_SPACE
        WatchCommands.InstallOutcome.WATCH_TOO_OLD -> Reason.WATCH_TOO_OLD
        WatchCommands.InstallOutcome.REFUSED_ON_WATCH -> Reason.REFUSED_ON_WATCH
        WatchCommands.InstallOutcome.OTHER -> Reason.OTHER
    }

    private suspend fun toast(ctx: Context, text: String) = withContext(Dispatchers.Main) {
        Toast.makeText(ctx, text, Toast.LENGTH_LONG).show()
    }

    // ---- mDNS (NsdManager: no permission at targetSdk 35; the search runs in the system service)

    private fun nsd(ctx: Context) = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager

    private fun startPairingSearch(ctx: Context) {
        if (pairingSearch != null || paired(ctx)) return
        val l = listener(ctx) { info -> _pairingSeen.value = info }
        pairingSearch = l
        try { nsd(ctx).discoverServices(PAIRING_TYPE, NsdManager.PROTOCOL_DNS_SD, l) } catch (e: Exception) { pairingSearch = null }
    }

    private fun stopPairingSearch(ctx: Context) {
        val l = pairingSearch ?: return
        pairingSearch = null
        _pairingSeen.value = null
        try { nsd(ctx).stopServiceDiscovery(l) } catch (e: Exception) { }
    }

    /** A discovery listener that resolves every found service and reports "ipv4:port". */
    private fun listener(ctx: Context, accept: (String) -> Unit) = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onServiceLost(service: NsdServiceInfo) {}
        override fun onServiceFound(service: NsdServiceInfo) { resolve(ctx, service) { addr -> accept(addr) } }
    }

    @Suppress("DEPRECATION") // resolveService / host: the replacements need API 34; these still work there.
    private fun resolve(ctx: Context, service: NsdServiceInfo, done: (String) -> Unit) {
        try {
            nsd(ctx).resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(info: NsdServiceInfo) {
                    val host = info.host as? Inet4Address ?: return
                    if (info.port in 1..65535) done("${host.hostAddress}:${info.port}")
                }
            })
        } catch (e: Exception) { }
    }

    /** Searches [type] for up to [SEARCH_MS] and returns the first service whose name [wanted] accepts, resolved. */
    private suspend fun findService(ctx: Context, type: String, wanted: (String) -> Boolean): Pair<String, Int>? {
        val nsd = nsd(ctx)
        return withTimeoutOrNull(SEARCH_MS) {
            suspendCancellableCoroutine<Pair<String, Int>?> { cont ->
                var finished = false
                lateinit var l: NsdManager.DiscoveryListener
                fun finish(r: Pair<String, Int>?) {
                    synchronized(this) { if (finished) return; finished = true }
                    try { nsd.stopServiceDiscovery(l) } catch (e: Exception) { }
                    if (cont.isActive) cont.resume(r)
                }
                l = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) {}
                    override fun onDiscoveryStopped(serviceType: String) {}
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = finish(null)
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                    override fun onServiceLost(service: NsdServiceInfo) {}
                    override fun onServiceFound(service: NsdServiceInfo) {
                        if (!wanted(service.serviceName)) return
                        resolve(ctx, service) { addr -> WatchInstall.parseAddress(addr)?.let { finish(it) } }
                    }
                }
                cont.invokeOnCancellation { try { nsd.stopServiceDiscovery(l) } catch (e: Exception) { } }
                try { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l) } catch (e: Exception) { finish(null) }
            }
        }
    }

    // ---- small files, like OneTapPrefs

    private fun file(ctx: Context, name: String) = AtomicFile(File(ctx.filesDir, name))

    private fun read(ctx: Context, name: String): String? = try {
        val f = file(ctx, name)
        if (f.baseFile.exists()) f.readFully().decodeToString().trim().takeIf { it.isNotEmpty() && it.length <= 80 } else null
    } catch (e: Exception) { null }

    private fun write(ctx: Context, name: String, value: String?): Boolean {
        val f = file(ctx, name)
        if (value == null) { f.delete(); return true }
        val out = try { f.startWrite() } catch (e: Exception) { return false }
        return try { out.write(value.toByteArray()); f.finishWrite(out); true } catch (e: Exception) { f.failWrite(out); false }
    }
}
