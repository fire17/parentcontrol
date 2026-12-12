package com.fire17.parentcontrol.parent.wear

import android.content.Context
import com.fire17.parentcontrol.parent.logic.WatchApp
import com.fire17.parentcontrol.parent.logic.WatchInstall
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * "Install on the watch", seen from code that is in every build (the watch page, MainActivity). Without -Pnext there
 * is no installer at all: [impl] stays null, [available] is false, the page shows nothing of it and every call does
 * nothing. The -Pnext build sets [impl] from src/next (watchinstall/WatchInstaller.kt) when the app starts; setting it
 * does nothing else (no socket, no search, no key: WatchInstallGate).
 */
object WatchInstallBridge {
    interface Impl {
        val state: StateFlow<WatchInstall.State>
        /** The carried watch app, or null. Reads the assets: off the main thread. */
        fun carried(ctx: Context): WatchApp?
        fun lastSeenCode(ctx: Context): Long?
        fun autoUpdate(ctx: Context): Boolean
        fun setAutoUpdate(ctx: Context, on: Boolean): Boolean
        /** The phone's Android is new enough (12+). */
        fun supported(): Boolean
        fun pageOpened(ctx: Context)
        fun pageClosed(ctx: Context)
        fun setUp(ctx: Context)
        fun pair(ctx: Context, code: String, manualAddress: String?)
        fun install(ctx: Context)
        fun appOpened(ctx: Context)
        fun forget(ctx: Context)
        /** A pairing screen found on the network right now ("address:port"), shown so the parent sees it was found. */
        val pairingSeen: StateFlow<String?>
    }

    @Volatile var impl: Impl? = null

    private val none = MutableStateFlow<WatchInstall.State>(WatchInstall.State.NotStarted)
    private val noneSeen = MutableStateFlow<String?>(null)

    val available: Boolean get() = impl != null
    val state: StateFlow<WatchInstall.State> get() = impl?.state ?: none
    val pairingSeen: StateFlow<String?> get() = impl?.pairingSeen ?: noneSeen

    fun carried(ctx: Context): WatchApp? = try { impl?.carried(ctx.applicationContext) } catch (e: Exception) { null }
    fun lastSeenCode(ctx: Context): Long? = try { impl?.lastSeenCode(ctx.applicationContext) } catch (e: Exception) { null }
    fun autoUpdate(ctx: Context): Boolean = try { impl?.autoUpdate(ctx.applicationContext) ?: false } catch (e: Exception) { false }
    fun setAutoUpdate(ctx: Context, on: Boolean): Boolean = try { impl?.setAutoUpdate(ctx.applicationContext, on) ?: false } catch (e: Exception) { false }
    fun supported(): Boolean = try { impl?.supported() ?: false } catch (e: Exception) { false }
    fun pageOpened(ctx: Context) { try { impl?.pageOpened(ctx.applicationContext) } catch (e: Exception) { } }
    fun pageClosed(ctx: Context) { try { impl?.pageClosed(ctx.applicationContext) } catch (e: Exception) { } }
    fun setUp(ctx: Context) { try { impl?.setUp(ctx.applicationContext) } catch (e: Exception) { } }
    fun pair(ctx: Context, code: String, manualAddress: String?) { try { impl?.pair(ctx.applicationContext, code, manualAddress) } catch (e: Exception) { } }
    fun install(ctx: Context) { try { impl?.install(ctx.applicationContext) } catch (e: Exception) { } }
    fun appOpened(ctx: Context) { try { impl?.appOpened(ctx.applicationContext) } catch (e: Exception) { } }
    fun forget(ctx: Context) { try { impl?.forget(ctx.applicationContext) } catch (e: Exception) { } }
}
