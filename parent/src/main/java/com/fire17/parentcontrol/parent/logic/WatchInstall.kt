package com.fire17.parentcontrol.parent.logic

/**
 * "Install on the watch" (parent v2, b-watchinstall): the pure part. The Android side (src/next, WatchInstaller)
 * does ONLY what this file allows, in the order it allows, and shows only [WatchInstall.State].
 *
 * How it works on the watch: wireless debugging (Developer options). The phone pairs ONCE with the 6-digit code the
 * watch shows under "Pair new device", then connects over TLS whenever it installs. ONLY two commands ever run on the
 * watch, both built in [WatchCommands]: read our own package's version, install the carried watch.apk.
 */
object WatchInstall {

    /**
     * Why something did not work, one per STEP, so a screenshot tells which step failed. Never the raw error text (it
     * may carry an address); only [State.Failed.detail], which is a fixed word or the watch's own INSTALL_FAILED_... code.
     */
    enum class Reason {
        /** The phone's Android is older than 12: the TLS key export the pairing needs is missing. */
        PHONE_TOO_OLD,
        /** This build carries no watch app (or the carried file is not our watch app). */
        NOTHING_CARRIED,
        /** The code the parent typed is not 6 digits. */
        BAD_CODE,
        /** Network: the pairing screen was not found / did not answer (closed, other Wi-Fi, phone not on Wi-Fi). */
        PAIRING_NOT_FOUND,
        /** Pairing: the watch refused the code (mistyped or expired). */
        WRONG_CODE,
        /** Pairing: the exchange itself broke (unexpected packet); [State.Failed.detail] says where. */
        PAIRING_PROTOCOL,
        /** Network: the paired watch is not on the network (wireless debugging off, other Wi-Fi). */
        WATCH_NOT_FOUND,
        /** TLS: the encrypted connection could not be set up (not about our key). */
        TLS_FAILED,
        /** TLS: THIS PHONE could not sign with its own key at the client-certificate step (Keystore problem). */
        CLIENT_KEY_FAILED,
        /** TLS: the watch refused our key (it no longer knows this phone, e.g. removed under "Paired devices"). */
        KEY_REFUSED,
        /** The device that answered is not a watch: nothing is installed on a phone or tablet. */
        NOT_A_WATCH,
        /** The watch refused one of our requests (the stream was closed at once); detail = which. */
        COMMAND_REFUSED,
        /** The watch has a NEWER version than the carried one: nothing is installed over it. */
        NEWER_ON_WATCH,
        /** The watch's package installer refused the file; detail = its own one-line code (INSTALL_FAILED_...). */
        INSTALL_REFUSED,
        /** The connection broke or timed out half way. */
        CONNECTION_LOST,
        OTHER,
    }

    sealed interface State {
        /** The parent has never pressed "Set up": nothing has run, nothing is stored, no key exists. */
        data object NotStarted : State
        /** Set up, not paired: the numbered instructions, the code field, the pairing screen searched for. */
        data object NotPaired : State
        data object Pairing : State
        /** Paired; [installedCode] = what the watch last reported (null = not asked yet / not installed there). */
        data class Paired(val installedCode: Long?) : State
        data object Searching : State
        data object Connecting : State
        data object Installing : State
        /** Installed or already current: [versionName] is what is on the watch now. */
        data class Done(val versionName: String, val installedNow: Boolean) : State
        data class Failed(val reason: Reason, val paired: Boolean, val detail: String? = null) : State
    }

    sealed interface Event {
        /** The parent pressed "Set up" on the page (the first time anything at all may run). */
        data object SetUp : Event
        data object PairStarted : Event
        data object PairOk : Event
        data class PairFailed(val reason: Reason, val detail: String? = null) : Event
        /** Install / update (the button): look for the paired watch. */
        data object InstallStarted : Event
        /** The watch's connect service was found (or the typed address is used): connecting now. */
        data object Found : Event
        /** The watch answered the version question: [installedCode] null = not installed there. */
        data class VersionKnown(val installedCode: Long?, val carried: WatchApp) : Event
        data class Installed(val versionName: String) : Event
        data class Failed(val reason: Reason, val detail: String? = null) : Event
        /** The connected run ended ([WatchInstallFlow]): installed, already current, or stopped for a reason. */
        data class Finished(val result: WatchInstallFlow.Result) : Event
        /** The parent pressed "Forget the watch": back to NotPaired (the phone's key is deleted too). */
        data object Forget : Event
    }

    /** The one transition table. An event that does not fit the state leaves it as it is. */
    fun next(s: State, e: Event): State = when (e) {
        Event.SetUp -> if (s == State.NotStarted) State.NotPaired else s
        // Pairing (again) is allowed from "not paired", from a failed pairing, and when the watch refused our key.
        Event.PairStarted -> if (s == State.NotPaired || s is State.Failed && (!s.paired || s.reason == Reason.KEY_REFUSED)) State.Pairing else s
        Event.PairOk -> if (s == State.Pairing) State.Paired(null) else s
        is Event.PairFailed -> if (s == State.Pairing) State.Failed(e.reason, paired = false, detail = e.detail) else s
        Event.InstallStarted -> if (s is State.Paired || s is State.Done || s is State.Failed && s.paired) State.Searching else s
        Event.Found -> if (s == State.Searching) State.Connecting else s
        is Event.VersionKnown -> if (s != State.Connecting) s else when {
            WatchAppSource.needsInstall(e.carried, e.installedCode) -> State.Installing
            e.installedCode == e.carried.versionCode -> State.Done(e.carried.versionName, installedNow = false)
            else -> State.Failed(Reason.NEWER_ON_WATCH, paired = true)
        }
        is Event.Installed -> if (s == State.Installing) State.Done(e.versionName, installedNow = true) else s
        is Event.Failed -> when (s) {
            // A failure after pairing never forgets the pairing: the next press only retries the connection.
            State.Searching, State.Connecting, State.Installing -> State.Failed(e.reason, paired = true, detail = e.detail)
            State.Pairing -> State.Failed(e.reason, paired = false, detail = e.detail)
            else -> s
        }
        is Event.Finished -> if (s != State.Connecting && s != State.Installing) s else when (val r = e.result) {
            is WatchInstallFlow.Result.Installed -> State.Done(r.versionName, installedNow = true)
            is WatchInstallFlow.Result.AlreadyCurrent -> State.Done(r.versionName, installedNow = false)
            is WatchInstallFlow.Result.Failed -> State.Failed(r.reason, paired = true, detail = r.detail)
        }
        Event.Forget -> if (s == State.NotStarted) s else State.NotPaired
    }

    /** What the page says while a run is busy, so a screenshot shows the step it was on. */
    enum class Step { SEARCHING_PAIRING, PAIRING, SEARCHING_WATCH, CONNECTING, CHECKING_DEVICE, SENDING, WAITING_FOR_WATCH }

    /** Whole percent of [sent] of [total] bytes, 0..100 (100 only when all was sent). */
    fun percent(sent: Long, total: Long): Int = when {
        total <= 0 -> 0
        sent >= total -> 100
        else -> ((sent * 100) / total).toInt().coerceIn(0, 99)
    }

    /** Busy states: the buttons are disabled and a second run never starts beside the first. */
    fun busy(s: State): Boolean = s == State.Pairing || s == State.Searching || s == State.Connecting || s == State.Installing

    /** Exactly six digits (what Galaxy Watch shows under "Pair new device"). Spaces the parent typed are ignored. */
    fun cleanCode(typed: String): String? = typed.filterNot { it == ' ' }.takeIf { it.length == 6 && it.all { c -> c in '0'..'9' } }

    /** A typed "address:port" for the manual fallback: an IPv4 address and a port 1..65535. No names (no DNS lookup). */
    fun parseAddress(typed: String): Pair<String, Int>? {
        val m = Regex("(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3}):(\\d{1,5})").matchEntire(typed.trim()) ?: return null
        val parts = (1..4).map { m.groupValues[it].toInt() }
        if (parts.any { it > 255 }) return null
        val port = m.groupValues[5].toInt()
        if (port !in 1..65535) return null
        return parts.joinToString(".") to port
    }

    /** What the install / update button says: install when the watch has none (or unknown), update when it is older. */
    enum class Button { INSTALL, UPDATE, NONE }

    fun button(s: State, carried: WatchApp?, lastSeenCode: Long?): Button {
        if (carried == null || busy(s)) return Button.NONE
        val paired = when (s) {
            is State.Paired, is State.Done -> true
            is State.Failed -> s.paired
            else -> false
        }
        if (!paired) return Button.NONE
        val known = (s as? State.Paired)?.installedCode ?: lastSeenCode
        return if (known != null) Button.UPDATE else Button.INSTALL
    }
}

/**
 * WHEN the watch installer may do anything at all (like [WearGate] for Play services). Pure, tested; the page does ONLY
 * what [act] returns.
 *
 * RULE: on a phone older than Android 12 ([supported] false) NOTHING, ever (the page only says so). Until the parent
 * presses "Set up" on the watch page the first time ([setUp] false), NOTHING, for every
 * event: no socket, no network search, no key. Nothing ever runs in the background or when the app is opened: only these
 * buttons on the watch page (the first delivery has no auto-update at all).
 */
object WatchInstallGate {
    enum class Event {
        /** The watch page was opened. */
        PAGE_OPENED,
        /** The parent pressed "Set up" (first time) on the watch page. */
        SETUP_PRESSED,
        /** The parent pressed "Pair" with a code. */
        PAIR_PRESSED,
        /** The parent pressed "Install" / "Update". */
        INSTALL_PRESSED,
    }

    enum class Do {
        NOTHING,
        /** Remember that set-up was pressed; start looking for the watch's pairing screen on the network. */
        START_SETUP,
        /** Look for the pairing screen (only while not paired and the page is open). */
        SEARCH_PAIRING,
        /** Pair with the typed code (creates the phone's ADB key the first time; pairing again replaces the watch id). */
        PAIR,
        /** Connect to the paired watch and install / update if the carried version is newer. */
        INSTALL,
    }

    /**
     * [supported] = Android 12 or later; [setUp] = the parent pressed "Set up" once (a file); [paired] = the phone holds a
     * pairing; [carriedCode] = the carried version code (null = nothing carried).
     */
    fun act(event: Event, setUp: Boolean, paired: Boolean, carriedCode: Long?, supported: Boolean = true): Do {
        if (!supported) return Do.NOTHING
        // The ONE thing that may happen before set-up is the set-up button itself.
        if (event == Event.SETUP_PRESSED) return if (paired || setUp) Do.NOTHING else Do.START_SETUP
        if (!setUp) return Do.NOTHING
        return when (event) {
            Event.PAGE_OPENED -> if (!paired) Do.SEARCH_PAIRING else Do.NOTHING
            Event.PAIR_PRESSED -> Do.PAIR
            Event.INSTALL_PRESSED -> if (paired && carriedCode != null) Do.INSTALL else Do.NOTHING
            Event.SETUP_PRESSED -> Do.NOTHING
        }
    }
}
