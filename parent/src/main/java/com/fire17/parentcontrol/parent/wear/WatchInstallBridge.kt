package com.fire17.parentcontrol.parent.wear

import android.content.Context
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchInstall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Install on the watch", seen from code that is in every build (the watch page). Without -Pnext there is no installer
 * at all: [impl] stays null, [available] is false, the page shows nothing of it and every call does nothing. The -Pnext
 * build sets [impl] from src/next (watchinstall/WatchInstaller.kt) when the app starts; setting it does nothing else
 * (no socket, no search, no key: WatchInstallGate). Nothing here runs in the background or when the app is opened.
 */
object WatchInstallBridge {
    /** What the page shows while busy: the step, and for SENDING the percent sent. */
    data class Progress(val step: WatchInstall.Step, val percent: Int = 0)

    interface Impl {
        val state: StateFlow<WatchInstall.State>
        val progress: StateFlow<Progress?>
        /** A pairing screen found on the network right now ("address:port"), shown so the parent sees it was found. */
        val pairingSeen: StateFlow<String?>
        /** The carried watch app, or null. Reads the assets: off the main thread. */
        fun carried(ctx: Context): WatchApp?
        fun lastSeenCode(ctx: Context): Long?
        /** The phone's Android is new enough (12+). */
        fun supported(): Boolean
        fun pageOpened(ctx: Context)
        fun pageClosed(ctx: Context)
        fun setUp(ctx: Context)
        fun pair(ctx: Context, code: String, manualAddress: String?)
        /** [manualAddress] = the watch's CONNECT "address:port" typed by the parent, or null to search for the paired watch. */
        fun install(ctx: Context, manualAddress: String?)
        fun forget(ctx: Context)
        /** The diagnostics ring (logic/Diag lines), oldest first. Read-only: starts nothing. */
        fun diagLines(): List<String>
        /** The kid transport's endpoint start: ok, exception class (never a message), has a network. Recorded only. */
        fun transportStart(ok: Boolean, exceptionClass: String?, hasNetwork: Boolean?)
    }

    @Volatile var impl: Impl? = null

    private val none = MutableStateFlow<WatchInstall.State>(WatchInstall.State.NotStarted)
    private val noProgress = MutableStateFlow<Progress?>(null)
    private val noneSeen = MutableStateFlow<String?>(null)

    val available: Boolean get() = impl != null
    val state: StateFlow<WatchInstall.State> get() = impl?.state ?: none
    val progress: StateFlow<Progress?> get() = impl?.progress ?: noProgress
    val pairingSeen: StateFlow<String?> get() = impl?.pairingSeen ?: noneSeen

    fun carried(ctx: Context): WatchApp? = try { impl?.carried(ctx.applicationContext) } catch (e: Exception) { null }
    fun lastSeenCode(ctx: Context): Long? = try { impl?.lastSeenCode(ctx.applicationContext) } catch (e: Exception) { null }
    fun supported(): Boolean = try { impl?.supported() ?: false } catch (e: Exception) { false }
    fun pageOpened(ctx: Context) { try { impl?.pageOpened(ctx.applicationContext) } catch (e: Exception) { } }
    fun pageClosed(ctx: Context) { try { impl?.pageClosed(ctx.applicationContext) } catch (e: Exception) { } }
    fun setUp(ctx: Context) { try { impl?.setUp(ctx.applicationContext) } catch (e: Exception) { } }
    fun pair(ctx: Context, code: String, manualAddress: String?) { try { impl?.pair(ctx.applicationContext, code, manualAddress) } catch (e: Exception) { } }
    fun install(ctx: Context, manualAddress: String? = null) { try { impl?.install(ctx.applicationContext, manualAddress) } catch (e: Exception) { } }
    fun forget(ctx: Context) { try { impl?.forget(ctx.applicationContext) } catch (e: Exception) { } }
    /** The diagnostics ring for the Genie link's `diag` (empty without -Pnext). Read-only. */
    fun diagLines(): List<String> = try { impl?.diagLines() ?: emptyList() } catch (e: Exception) { emptyList() }
    fun transportStart(ok: Boolean, exceptionClass: String?, hasNetwork: Boolean?) {
        try { impl?.transportStart(ok, exceptionClass, hasNetwork) } catch (e: Exception) { }
    }
}
