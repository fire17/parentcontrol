package com.fire17.parentcontrol.parent.watchinstall

import android.content.Context
import android.content.pm.PackageManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.AtomicFile
import com.fire17.parentcontrol.parent.android.ParentApp
import com.fire17.parentcontrol.parent.logic.AdbFailure
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchAppSource
import com.fire17.parentcontrol.parent.logic.WatchCommands
import com.fire17.parentcontrol.parent.logic.WatchInstall
import com.fire17.parentcontrol.parent.logic.WatchInstall.Event
import com.fire17.parentcontrol.parent.logic.WatchInstall.Reason
import com.fire17.parentcontrol.parent.logic.WatchInstall.State
import com.fire17.parentcontrol.parent.logic.WatchInstall.Step
import com.fire17.parentcontrol.parent.logic.WatchInstallFlow
import com.fire17.parentcontrol.parent.logic.WatchInstallGate
import com.fire17.parentcontrol.parent.wear.WatchInstallBridge
import com.fire17.parentcontrol.parent.wear.WatchInstallBridge.Progress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/*
 * -Pnext only: "Install on the watch". Installs / updates the carried watch.apk on the paired watch over wireless
 * debugging, ONLY when the parent presses the button on the watch page. Nothing runs in the background, nothing runs
 * when the app is opened (the first delivery has no auto-update).
 *
 * NOTHING runs until the parent presses "Set up" on the watch page the first time (WatchInstallGate, tested): before
 * that, starting this object only sets WatchInstallBridge.impl; no file is written, no key is made, no network search
 * starts and no socket opens. No background service, no new permission.
 *
 * Network use, exactly: (1) while the watch page is open and the phone is not paired, an mDNS search for the watch's
 * "Pair new device" screen (_adb-tls-pairing._tcp) on the home Wi-Fi; (2) on "Pair": one TLS connection to that screen;
 * (3) on "Install" / "Update": an mDNS search for THE PAIRED WATCH ONLY (_adb-tls-connect._tcp, the service named with
 * the watch's id learnt at pairing) and one TLS connection to it, which runs ONLY WatchCommands, in WatchInstallFlow's
 * order (is it a watch, our version, install the carried file). Nothing is logged.
 *
 * Files (app-private, not secret): watchinstall.setup ("1" once "Set up" was pressed), watchinstall.guid (the paired
 * watch's id), watchinstall.seen (version code the watch reported last). The ADB key lives in the Android Keystore
 * (AdbKey), never in a file. A failure AFTER pairing never drops the pairing: the next press retries the connection only.
 */
object WatchInstaller : WatchInstallBridge.Impl {
    private const val SETUP = "watchinstall.setup"
    private const val GUID = "watchinstall.guid"
    private const val SEEN = "watchinstall.seen"
    private const val PAIRING_TYPE = "_adb-tls-pairing._tcp"
    private const val CONNECT_TYPE = "_adb-tls-connect._tcp"
    private const val SEARCH_MS = 12_000L

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-install").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)

    private val _state = MutableStateFlow<State>(State.NotStarted)
    override val state: StateFlow<State> get() = _state
    private val _progress = MutableStateFlow<Progress?>(null)
    override val progress: StateFlow<Progress?> get() = _progress
    private val _pairingSeen = MutableStateFlow<String?>(null)
    override val pairingSeen: StateFlow<String?> get() = _pairingSeen

    private var pairingSearch: NsdManager.DiscoveryListener? = null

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

    private fun event(e: Event) {
        _state.value = WatchInstall.next(_state.value, e)
        if (!WatchInstall.busy(_state.value)) _progress.value = null
    }

    private fun step(s: Step, percent: Int = 0) { _progress.value = Progress(s, percent) }

    private fun gate(ctx: Context, e: WatchInstallGate.Event) = WatchInstallGate.act(
        e, supported = supported(), setUp = read(ctx, SETUP) == "1", paired = paired(ctx), carriedCode = carried(ctx)?.versionCode,
    )

    // ---- WatchInstallBridge.Impl

    override fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    override fun carried(ctx: Context): WatchApp? = WatchAppSource(
        open = { name -> try { ctx.assets.open(name) } catch (e: java.io.IOException) { null } },
        length = { name -> try { ctx.assets.openFd(name).use { it.length.takeIf { l -> l > 0 } } } catch (e: Exception) { null } },
    ).carried()

    override fun lastSeenCode(ctx: Context): Long? = read(ctx, SEEN)?.toLongOrNull()

    override fun pageOpened(ctx: Context) {
        val s = _state.value
        // Not paired, or the watch refused our key (pair again): look for its pairing screen while the page is open.
        if (gate(ctx, WatchInstallGate.Event.PAGE_OPENED) == WatchInstallGate.Do.SEARCH_PAIRING ||
            s is State.Failed && s.reason == Reason.KEY_REFUSED && read(ctx, SETUP) == "1") startPairingSearch(ctx)
    }

    override fun pageClosed(ctx: Context) = stopPairingSearch(ctx)

    override fun setUp(ctx: Context) {
        if (gate(ctx, WatchInstallGate.Event.SETUP_PRESSED) != WatchInstallGate.Do.START_SETUP) return
        if (!write(ctx, SETUP, "1")) return
        event(Event.SetUp)
        startPairingSearch(ctx)
    }

    override fun pair(ctx: Context, code: String, manualAddress: String?) {
        if (WatchInstall.busy(_state.value)) return
        if (gate(ctx, WatchInstallGate.Event.PAIR_PRESSED) != WatchInstallGate.Do.PAIR) return
        val clean = WatchInstall.cleanCode(code)
        val target = manualAddress?.takeIf { it.isNotBlank() }?.let { WatchInstall.parseAddress(it) }
            ?: _pairingSeen.value?.let { WatchInstall.parseAddress(it) }
        event(Event.PairStarted)
        if (_state.value != State.Pairing) return
        when {
            clean == null -> { event(Event.PairFailed(Reason.BAD_CODE)); return }
            target == null -> { event(Event.PairFailed(Reason.PAIRING_NOT_FOUND)); return }
        }
        step(Step.PAIRING)
        scope.launch {
            val key = AdbKey.create()
            if (key == null) { event(Event.PairFailed(Reason.CLIENT_KEY_FAILED, "key not created")); return@launch }
            try {
                val guid = AdbLink.pair(target!!.first, target.second, clean!!, key)
                write(ctx, GUID, guid)
                write(ctx, SEEN, null)
                stopPairingSearch(ctx)
                event(Event.PairOk)
            } catch (e: AdbFailure) {
                event(Event.PairFailed(e.reason, e.detail))
            } catch (e: Exception) {
                event(Event.PairFailed(Reason.OTHER, e.javaClass.simpleName))
            }
        }
    }

    override fun install(ctx: Context) {
        if (WatchInstall.busy(_state.value)) return
        if (gate(ctx, WatchInstallGate.Event.INSTALL_PRESSED) != WatchInstallGate.Do.INSTALL) return
        event(Event.InstallStarted)
        if (_state.value != State.Searching) return
        step(Step.SEARCHING_WATCH)
        scope.launch { runInstall(ctx) }
    }

    override fun forget(ctx: Context) {
        if (WatchInstall.busy(_state.value)) return
        AdbKey.forget()
        write(ctx, GUID, null)
        write(ctx, SEEN, null)
        event(Event.Forget)
        if (read(ctx, SETUP) == "1") startPairingSearch(ctx)
    }

    // ---- the install run (on the worker thread; state is already Searching)

    private suspend fun runInstall(ctx: Context) {
        val carried = carried(ctx) ?: run { fail(ctx, Reason.NOTHING_CARRIED, null); return }
        val key = AdbKey.load() ?: run { fail(ctx, Reason.KEY_REFUSED, "no key on this phone"); return }
        // ONLY the paired watch: the connect service whose name is the id learnt at pairing.
        val guid = read(ctx, GUID) ?: run { fail(ctx, Reason.KEY_REFUSED, "no watch id"); return }
        val target = findService(ctx, CONNECT_TYPE) { name -> name == guid }
        if (target == null) { fail(ctx, Reason.WATCH_NOT_FOUND, null); return }
        event(Event.Found)
        step(Step.CONNECTING)
        // The carried file, read by the phone's own package parser: its package and features (the flow refuses others).
        val apkFile = try { copyCarried(ctx) } catch (e: Exception) { null } ?: run { fail(ctx, Reason.NOTHING_CARRIED, "copy"); return }
        try {
            val info = ctx.packageManager.getPackageArchiveInfo(apkFile.path, PackageManager.GET_CONFIGURATIONS)
            val features = info?.reqFeatures?.mapNotNull { it.name }.orEmpty()
            AdbLink.connect(target.first, target.second, key).use { conn ->
                conn.session.onSent = { sent, total ->
                    val p = WatchInstall.percent(sent, total)
                    step(if (p >= 100) Step.WAITING_FOR_WATCH else Step.SENDING, p)
                }
                val runner = WatchInstallFlow.Runner { cmd, apk ->
                    when (cmd) {
                        WatchCommands.Cmd.AskKind, WatchCommands.Cmd.AskVersion -> step(Step.CHECKING_DEVICE)
                        is WatchCommands.Cmd.Install -> { event(Event.VersionKnown(null, carried)); step(Step.SENDING, 0); conn.longWait() }
                    }
                    conn.session.run(cmd, apk)
                }
                val result = WatchInstallFlow.run(runner, carried, info?.packageName, features, apkFile.length(), { apkFile.inputStream() },
                    onVersion = { v -> write(ctx, SEEN, v?.toString()) })
                if (result is WatchInstallFlow.Result.Installed) write(ctx, SEEN, carried.versionCode.toString())
                event(Event.Finished(result))
            }
        } catch (e: AdbFailure) {
            fail(ctx, e.reason, e.detail)
        } catch (e: java.net.SocketTimeoutException) {
            fail(ctx, Reason.CONNECTION_LOST, "timeout")
        } catch (e: java.io.IOException) {
            fail(ctx, Reason.CONNECTION_LOST, null)
        } catch (e: Exception) {
            fail(ctx, Reason.OTHER, e.javaClass.simpleName)
        } finally {
            apkFile.delete()
        }
    }

    /** The carried watch.apk copied to the app's private cache (PackageManager parses files, not assets). */
    private fun copyCarried(ctx: Context): File {
        val dir = File(ctx.cacheDir, "watchinstall").apply { mkdirs() }
        val out = File(dir, "watch.apk")
        ctx.assets.open(WatchAppSource.APK_ASSET).use { input -> out.outputStream().use { input.copyTo(it) } }
        return out
    }

    /** A failed run: the step and the detail go to the page. The pairing is kept (the next press retries the connect). */
    private fun fail(ctx: Context, reason: Reason, detail: String?) {
        if (reason == Reason.KEY_REFUSED) startPairingSearch(ctx) // the page offers pairing again next to the retry
        val s = _state.value
        if (s == State.Connecting || s == State.Installing) event(Event.Finished(WatchInstallFlow.Result.Failed(reason, detail)))
        else event(Event.Failed(reason, detail))
    }

    // ---- mDNS (NsdManager: no permission at targetSdk 35; the search runs in the system service)

    private fun nsd(ctx: Context) = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager

    private fun startPairingSearch(ctx: Context) {
        if (pairingSearch != null) return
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
