package com.fire17.parentcontrol.parent.wear

import android.content.Context
import com.fire17.parentcontrol.parent.logic.WearGate

/**
 * The phone's side of the watch link, seen from code that is in every build. Without -Pnext there is no
 * watch link at all (src/main carries no Play services and no listener): [impl] stays null and every call
 * here does nothing. The -Pnext build sets [impl] from src/next (WearLink.kt) when the app starts.
 */
object WearBridge {
    interface Impl {
        fun on(ctx: Context, event: WearGate.Event)
        fun connected(ctx: Context, onResult: (Boolean?) -> Unit)
    }

    @Volatile var impl: Impl? = null

    /**
     * Something one-tap cares about happened. What (if anything) reaches Play services is decided by
     * [WearGate.act]: with the switch off, nothing (except the one owed "off"). Nothing without -Pnext.
     */
    fun on(ctx: Context, event: WearGate.Event) { try { impl?.on(ctx.applicationContext, event) } catch (e: Exception) { } }

    /** true = a watch is connected, false = none, null = not known / not asked (switch off, no -Pnext, no Play services). */
    fun connected(ctx: Context, onResult: (Boolean?) -> Unit) {
        val i = impl ?: return onResult(null)
        try { i.connected(ctx.applicationContext, onResult) } catch (e: Exception) { onResult(null) }
    }
}
