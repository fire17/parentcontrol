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
import com.fire17.parentcontrol.parent.logic.WatchAutoUpdate
import com.fire17.parentcontrol.parent.logic.WatchFinder
import com.fire17.parentcontrol.parent.logic.Diag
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
 * debugging, when the parent presses the button on the watch page, or AUTOMATICALLY when the parent app comes to the
 * foreground (WatchAutoUpdate: switch on by default, one try per app start and per 6 hours per carried version, quiet).
 * Nothing ever runs in the background: no service, no job.
 *
 * NOTHING runs until the parent presses "Set up" on the watch page the first time (WatchInstallGate, tested): before
 * that, starting this object only sets WatchInstallBridge.impl; no file is written, no key is made, no network search
 * starts and no socket opens. No background service, no new permission.
 *
 * Network use, exactly: (1) while the watch page is open and the phone is not paired, an mDNS search for the watch's
 * "Pair new device" screen (_adb-tls-pairing._tcp) on the home Wi-Fi; (2) on "Pair": one TLS connection to that screen;
 * (3) on "Install" / "Update": an mDNS search for THE PAIRED WATCH ONLY (_adb-tls-connect._tcp: the service named with
 * the watch's id learnt at pairing, or one at the address it paired at; WatchFinder), or the connect address the parent
 * typed, and one TLS connection to it, which runs ONLY WatchCommands, in WatchInstallFlow's
 * order (is it a watch, our version, install the carried file). Nothing is logged.
 *
 * Files (app-private, not secret): watchinstall.setup ("1" once "Set up" was pressed), watchinstall.guid (the paired
 * watch's id), watchinstall.host (the IPv4 address it paired at), watchinstall.seen (version code it reported last). The ADB key lives in the Android Keystore
 * (AdbKey), never in a file. A failure AFTER pairing never drops the pairing: the next press retries the connection only.
 * Automatic update adds watchinstall.auto (the switch), watchinstall.autotry ("<ms>|<code>") and watchinstall.autolast.
 *
 * Threads: the page's buttons (setUp, pair, install, forget, pageOpened/Closed) are called on the MAIN thread and hand
 * the network work to the single "watch-install" worker thread; appForeground (onResume) only posts to that worker,
 * where autoCheck and every run (manual or automatic) execute. A run starts only through claim() under stateLock, so a
 * manual press and an automatic attempt in the same instant cannot both start one.
 */
object WatchInstaller : WatchInstallBridge.Impl {
    private const val SETUP = "watchinstall.setup"
    private const val GUID = "watchinstall.guid"
    private const val SEEN = "watchinstall.seen"
    /** The IPv4 address the pairing connected to: the paired watch is accepted at that address even if names differ. */
    private const val HOST = "watchinstall.host"
    /** Automatic update: the switch ("off" = off; nothing stored = ON), the last attempt "<ms>|<carried code>", its result. */
    private const val AUTO = "watchinstall.auto"
    private const val AUTO_TRY = "watchinstall.autotry"
    private const val AUTO_LAST = "watchinstall.autolast"
    private const val PAIRING_TYPE = "_adb-tls-pairing._tcp"
    private const val CONNECT_TYPE = "_adb-tls-connect._tcp"
    private const val SEARCH_MS = 20_000L

    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "watch-install").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + worker)

    private val _state = MutableStateFlow<State>(State.NotStarted)
    override val state: StateFlow<State> get() = _state
    private val _progress = MutableStateFlow<Progress?>(null)
    override val progress: StateFlow<Progress?> get() = _progress
    private val _pairingSeen = MutableStateFlow<String?>(null)
    override val pairingSeen: StateFlow<String?> get() = _pairingSeen

    private var pairingSearch: NsdManager.DiscoveryListener? = null
    /** An automatic attempt already ran in this process (one per app start). */
    @Volatile private var autoTriedThisStart = false
    private val autoSkipsLogged: MutableSet<WatchAutoUpdate.Skip> = java.util.Collections.synchronizedSet(mutableSetOf())

    /** From NextHooks at app start: only makes the installer reachable and reads which state the files say. */
    fun start(app: ParentApp) {
        DiagLog.init(app) // only reads the app-private diag file if it exists; writes nothing
        WatchInstallBridge.impl = this
        _state.value = restored(app)
    }

    private fun restored(ctx: Context): State = when {
        read(ctx, SETUP) != "1" -> State.NotStarted
        paired(ctx) -> State.Paired(lastSeenCode(ctx))
        else -> State.NotPaired
    }

    private fun paired(ctx: Context) = (read(ctx, GUID) != null || read(ctx, HOST) != null) && AdbKey.exists()

    /** Guards every state change: the main thread (buttons) and the worker (automatic run, run results) both change it. */
    private val stateLock = Any()

    private fun event(e: Event) { synchronized(stateLock) {
        val before = _state.value
        _state.value = WatchInstall.next(_state.value, e)
        val now = _state.value
        if (now != before) {
            val f = now as? State.Failed
            DiagLog.add(Diag.Event.State(now.javaClass.simpleName, f?.reason?.name, f?.detail))
        }
        if (!WatchInstall.busy(_state.value)) _progress.value = null
    } }

    /**
     * Claims THE run: not busy, then [e] moves the state to [busyState], all under one lock. A manual press (main thread)
     * and an automatic attempt (worker) in the same instant: exactly one gets true, the other sees busy and does nothing.
     */
    private fun claim(e: Event, busyState: State): Boolean = synchronized(stateLock) {
        if (WatchInstall.busy(_state.value)) return false
        event(e)
        _state.value == busyState
    }

    private var runStart = 0L
    private var lastStep: Step? = null

    private fun step(s: Step, percent: Int = 0) {
        _progress.value = Progress(s, percent)
        if (s != lastStep) { lastStep = s; DiagLog.add(Diag.Event.Step(s.name, System.currentTimeMillis() - runStart)) }
    }

    /** The first line of a run: the phone's API level and the versions (newRun resets the run's clock). */
    private fun runStarted(ctx: Context) {
        runStart = System.currentTimeMillis(); lastStep = null
        val c = carried(ctx)
        DiagLog.add(Diag.Event.Start(Build.VERSION.SDK_INT, c?.versionName, c?.versionCode, lastSeenCode(ctx)), newRun = true)
    }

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

    override fun diagLines(): List<String> = DiagLog.lines()

    override fun transportStart(ok: Boolean, exceptionClass: String?, hasNetwork: Boolean?) =
        DiagLog.add(Diag.Event.TransportStart(ok, exceptionClass, hasNetwork, Build.VERSION.SDK_INT))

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
        val typed = manualAddress?.takeIf { it.isNotBlank() }?.let { WatchInstall.parseAddress(it) }
        val seen = _pairingSeen.value?.let { WatchInstall.parseAddress(it) }
        val target = typed ?: seen
        if (!claim(Event.PairStarted, State.Pairing)) return
        when {
            clean == null -> { event(Event.PairFailed(Reason.BAD_CODE)); return }
            target == null -> { event(Event.PairFailed(Reason.PAIRING_NOT_FOUND)); return }
        }
        runStarted(ctx)
        // Where the pairing goes: the typed address or the one found on the network (address and port of the WATCH).
        DiagLog.add(Diag.Event.PairTarget(typed != null, seen != null, target?.first, target?.second, pairingSearch != null))
        step(Step.PAIRING)
        scope.launch {
            val key = AdbKey.create()
            if (key == null) { event(Event.PairFailed(Reason.CLIENT_KEY_FAILED, "key not created")); return@launch }
            try {
                val guid = AdbLink.pair(target!!.first, target.second, clean!!, key)
                write(ctx, GUID, guid.ifEmpty { null })
                write(ctx, HOST, target.first)
                write(ctx, SEEN, null)
                stopPairingSearch(ctx)
                event(Event.PairOk)
            } catch (e: AdbFailure) {
                event(Event.PairFailed(e.reason, e.detail))
            } catch (e: Exception) {
                DiagLog.add(Diag.Event.Failure("pair", e.javaClass.simpleName))
                event(Event.PairFailed(Reason.OTHER, e.javaClass.simpleName))
            }
        }
    }

    override fun install(ctx: Context, manualAddress: String?) {
        if (WatchInstall.busy(_state.value)) return
        if (gate(ctx, WatchInstallGate.Event.INSTALL_PRESSED) != WatchInstallGate.Do.INSTALL) return
        if (!claim(Event.InstallStarted, State.Searching)) return
        step(Step.SEARCHING_WATCH)
        val manual = manualAddress?.takeIf { it.isNotBlank() }?.let { WatchInstall.parseAddress(it) }
        runStarted(ctx)
        DiagLog.add(Diag.Event.Step(Step.SEARCHING_WATCH.name, 0))
        scope.launch { runInstall(ctx, manual, auto = null) }
    }

    override fun autoUpdate(ctx: Context): Boolean = WatchAutoUpdate.switchFrom(read(ctx, AUTO))
    override fun setAutoUpdate(ctx: Context, on: Boolean): Boolean = write(ctx, AUTO, if (on) "on" else "off")
    override fun autoLast(ctx: Context): WatchAutoUpdate.Last? = WatchAutoUpdate.decode(read(ctx, AUTO_LAST))

    /**
     * Main thread (MainActivity.onResume, every return to the app): ONLY posts to the single worker thread. Everything
     * else (assets, Keystore, files, the rule) runs there; the run itself is claimed under [stateLock] (see [claim]).
     */
    override fun appForeground(ctx: Context) {
        scope.launch { autoCheck(ctx) }
    }

    /** Worker thread only (single thread: no two auto checks overlap; [autoTriedThisStart] needs no lock). */
    private fun autoCheck(ctx: Context) {
        // Cheap first: the gate (set-up, pairing, a carried file) before anything else; nothing at all otherwise.
        if (gate(ctx, WatchInstallGate.Event.APP_FOREGROUND) != WatchInstallGate.Do.AUTO_CHECK) return
        val carried = carried(ctx)
        val seen = lastSeenCode(ctx)
        val tried = read(ctx, AUTO_TRY)?.split('|')
        val d = WatchAutoUpdate.decide(
            supported = supported(), setUp = read(ctx, SETUP) == "1", paired = paired(ctx), switchOn = autoUpdate(ctx),
            busy = WatchInstall.busy(_state.value), carried = carried?.versionCode, lastSeen = seen,
            lastAttemptAt = tried?.getOrNull(0)?.toLongOrNull(), lastAttemptCode = tried?.getOrNull(1)?.toLongOrNull(),
            triedThisStart = autoTriedThisStart, now = System.currentTimeMillis(),
        )
        if (d is WatchAutoUpdate.Decision.No) {
            // Recorded once per reason per app start, so returning to the app many times does not push the useful lines
            // out of the 100-line ring; "already current" and "already tried this start" are not worth a line at all.
            if (d.why !in setOf(WatchAutoUpdate.Skip.SAME_VERSION, WatchAutoUpdate.Skip.ALREADY_THIS_START) && autoSkipsLogged.add(d.why))
                DiagLog.add(Diag.Event.AutoUpdate("skipped", d.why.name, carried?.versionCode, seen))
            return
        }
        val before = _state.value
        // A manual press may have started a run since decide(): claim() then fails and nothing happens (busy).
        if (!claim(Event.InstallStarted, State.Searching)) {
            DiagLog.add(Diag.Event.AutoUpdate("skipped", WatchAutoUpdate.Skip.BUSY.name, carried?.versionCode, seen))
            return
        }
        autoTriedThisStart = true
        write(ctx, AUTO_TRY, "${System.currentTimeMillis()}|${carried?.versionCode}")
        runStarted(ctx)
        DiagLog.add(Diag.Event.AutoUpdate("started", null, carried?.versionCode, seen))
        step(Step.SEARCHING_WATCH)
        // Already on the worker: the run continues here (the same single thread a manual run uses).
        scope.launch { runInstall(ctx, null, auto = before) }
    }

    override fun forget(ctx: Context) {
        if (WatchInstall.busy(_state.value)) return
        AdbKey.forget()
        write(ctx, GUID, null)
        write(ctx, HOST, null)
        write(ctx, SEEN, null)
        write(ctx, AUTO_TRY, null)
        write(ctx, AUTO_LAST, null)
        event(Event.Forget)
        if (read(ctx, SETUP) == "1") startPairingSearch(ctx)
    }

    // ---- the install run (on the worker thread; state is already Searching)

    /** [auto] = the state before an AUTOMATIC attempt (null = the parent pressed the button). */
    private var autoBefore: State? = null

    private suspend fun runInstall(ctx: Context, manual: Pair<String, Int>?, auto: State? = null) {
        autoBefore = auto
        val carried = carried(ctx) ?: run { fail(ctx, Reason.NOTHING_CARRIED, null); return }
        val key = AdbKey.load() ?: run { fail(ctx, Reason.KEY_REFUSED, "no key on this phone"); return }
        val guid = read(ctx, GUID)
        val pairedHost = read(ctx, HOST)
        // The watch's CONNECT address typed by the parent (from the watch's main Wireless debugging screen): used as is.
        // Otherwise ONLY the paired watch: the service named with its id, or one at the address it paired at.
        val target: Pair<String, Int>
        if (manual != null) {
            DiagLog.add(Diag.Event.SearchStart(CONNECT_TYPE, byId = false, byAddress = false, manual = true))
            target = manual
        } else {
            stopPairingSearch(ctx) // one discovery at a time
            val found = findConnect(ctx, guid, pairedHost)
            val pick = found.pick
            val host = pick?.host
            val port = pick?.port
            if (host == null || port == null) { fail(ctx, Reason.WATCH_NOT_FOUND, found.summary.detail()); return }
            target = host to port
        }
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
                    val out = conn.session.run(cmd, apk)
                    when (cmd) {
                        WatchCommands.Cmd.AskKind -> DiagLog.add(Diag.Event.WatchReported(null, WatchCommands.isWatch(out)))
                        WatchCommands.Cmd.AskVersion -> DiagLog.add(Diag.Event.WatchReported(WatchCommands.installedVersion(out), null))
                        is WatchCommands.Cmd.Install -> Unit
                    }
                    out
                }
                val result = WatchInstallFlow.run(runner, carried, info?.packageName, features, apkFile.length(), { apkFile.inputStream() },
                    onVersion = { v -> write(ctx, SEEN, v?.toString()) })
                if (result is WatchInstallFlow.Result.Installed) write(ctx, SEEN, carried.versionCode.toString())
                event(Event.Finished(result))
                if (autoBefore != null) autoFinished(ctx, result, carried)
            }
        } catch (e: AdbFailure) {
            fail(ctx, e.reason, e.detail)
        } catch (e: java.net.SocketTimeoutException) {
            fail(ctx, Reason.CONNECTION_LOST, "timeout")
        } catch (e: java.io.IOException) {
            fail(ctx, Reason.CONNECTION_LOST, null)
        } catch (e: Exception) {
            DiagLog.add(Diag.Event.Failure("install", e.javaClass.simpleName))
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

    /** An automatic attempt ended: the page's line, the diag record, and (on a failure) the page back as it was, quietly. */
    private fun autoFinished(ctx: Context, result: WatchInstallFlow.Result, carried: WatchApp?) {
        val now = System.currentTimeMillis()
        val last = when (result) {
            is WatchInstallFlow.Result.Installed -> WatchAutoUpdate.Last.Updated(result.versionName)
            is WatchInstallFlow.Result.AlreadyCurrent -> WatchAutoUpdate.Last.AlreadyCurrent(result.versionName)
            is WatchInstallFlow.Result.Failed ->
                if (result.reason == Reason.WATCH_NOT_FOUND) WatchAutoUpdate.Last.NotFound(now) else WatchAutoUpdate.Last.Failed(now, result.reason.name)
        }
        write(ctx, AUTO_LAST, WatchAutoUpdate.encode(last))
        val word = when (result) {
            is WatchInstallFlow.Result.Installed -> "INSTALLED"
            is WatchInstallFlow.Result.AlreadyCurrent -> "ALREADY_CURRENT"
            is WatchInstallFlow.Result.Failed -> result.reason.name
        }
        DiagLog.add(Diag.Event.AutoUpdate("result", word, carried?.versionCode, lastSeenCode(ctx)))
        val before = autoBefore
        autoBefore = null
        // Quiet: an automatic run never leaves its own page state (no error page, no "installed" banner): the page goes
        // back to the paired view and shows the one "automatic update" line instead.
        if (before != null) { val back = restored(ctx); synchronized(stateLock) { _state.value = back; _progress.value = null } }
    }

    /** A failed run: the step and the detail go to the page. The pairing is kept (the next press retries the connect). */
    private fun fail(ctx: Context, reason: Reason, detail: String?) {
        if (autoBefore != null) {
            // An automatic attempt: record and go back quietly (no error page, no pairing search, no notification).
            val c = carried(ctx)
            val s = _state.value
            if (s == State.Connecting || s == State.Installing) event(Event.Finished(WatchInstallFlow.Result.Failed(reason, detail)))
            else event(Event.Failed(reason, detail))
            autoFinished(ctx, WatchInstallFlow.Result.Failed(reason, detail), c)
            return
        }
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

    private class Found(val pick: WatchFinder.Seen?, val summary: WatchFinder.Summary)

    /**
     * Searches `_adb-tls-connect._tcp` for up to [SEARCH_MS]: every found service is resolved, ONE AT A TIME (older
     * NsdManager fails a second resolve while one runs), IPv4 only. Stops at the first service [WatchFinder.accept]s.
     */
    private suspend fun findConnect(ctx: Context, guid: String?, pairedHost: String?): Found {
        val nsd = nsd(ctx)
        val t0 = System.currentTimeMillis()
        DiagLog.add(Diag.Event.SearchStart(CONNECT_TYPE, byId = !guid.isNullOrEmpty(), byAddress = pairedHost != null, manual = false))
        val index = java.util.concurrent.ConcurrentHashMap<String, Int>()
        var discoveryError: Int? = null
        val names = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        val resolved = java.util.Collections.synchronizedList(ArrayList<WatchFinder.Seen>())
        val queue = java.util.concurrent.LinkedBlockingQueue<NsdServiceInfo>()
        var listener: NsdManager.DiscoveryListener? = null
        val pick = withTimeoutOrNull(SEARCH_MS) {
            suspendCancellableCoroutine<WatchFinder.Seen?> { cont ->
                val done = java.util.concurrent.atomic.AtomicBoolean(false)
                val resolving = java.util.concurrent.atomic.AtomicBoolean(false)
                fun finish(r: WatchFinder.Seen?) { if (done.compareAndSet(false, true) && cont.isActive) cont.resume(r) }
                fun next() {
                    if (done.get() || !resolving.compareAndSet(false, true)) return
                    val info = queue.poll() ?: run { resolving.set(false); return }
                    val i = index[info.serviceName ?: ""] ?: 0
                    resolveOne(nsd, info, { err -> DiagLog.add(Diag.Event.ServiceResolveFailed(i, err)) }) { seen ->
                        if (seen != null) {
                            DiagLog.add(Diag.Event.ServiceResolved(i, seen.host, seen.port, pairedHost != null && seen.host == pairedHost,
                                WatchFinder.accept(seen, guid, pairedHost)))
                            resolved += seen
                            if (WatchFinder.accept(seen, guid, pairedHost)) { finish(seen); return@resolveOne }
                        }
                        resolving.set(false)
                        next()
                    }
                }
                val l = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(serviceType: String) {}
                    override fun onDiscoveryStopped(serviceType: String) {}
                    override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { discoveryError = errorCode; finish(null) }
                    override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                    override fun onServiceLost(service: NsdServiceInfo) {}
                    override fun onServiceFound(service: NsdServiceInfo) {
                        if (!names.add(service.serviceName ?: "")) return
                        val i = names.size
                        index[service.serviceName ?: ""] = i
                        DiagLog.add(Diag.Event.ServiceFound(i, WatchFinder.nameMatches(service.serviceName ?: "", guid)))
                        // the paired one (by name) goes first
                        if (WatchFinder.nameMatches(service.serviceName ?: "", guid)) {
                            val rest = ArrayList<NsdServiceInfo>(); queue.drainTo(rest); queue.add(service); queue.addAll(rest)
                        } else queue.add(service)
                        next()
                    }
                }
                listener = l
                try { nsd.discoverServices(CONNECT_TYPE, NsdManager.PROTOCOL_DNS_SD, l) } catch (e: Exception) { finish(null) }
            }
        }
        listener?.let { try { nsd.stopServiceDiscovery(it) } catch (e: Exception) { } }
        val list = synchronized(resolved) { resolved.toList() }
        val chosen = pick ?: WatchFinder.pick(list, guid, pairedHost)
        DiagLog.add(Diag.Event.SearchEnd(names.size, list.size, chosen != null, System.currentTimeMillis() - t0, discoveryError))
        return Found(chosen, WatchFinder.summary(synchronized(names) { names.toSet() }, list, guid, pairedHost))
    }

    @Suppress("DEPRECATION") // resolveService / host: the replacements need API 34; these still work there.
    private fun resolveOne(nsd: NsdManager, info: NsdServiceInfo, failed: (Int) -> Unit, done: (WatchFinder.Seen?) -> Unit) {
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { failed(errorCode); done(null) }
                override fun onServiceResolved(r: NsdServiceInfo) {
                    val host = (r.host as? Inet4Address)?.hostAddress
                    done(WatchFinder.Seen(r.serviceName ?: info.serviceName ?: "", host, r.port.takeIf { it in 1..65535 }))
                }
            })
        } catch (e: Exception) { failed(-1); done(null) }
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
