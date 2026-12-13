package com.fire17.parentcontrol.parent.net

import computer.iroh.LogLevel
import computer.iroh.setLogLevel

/**
 * iroh's logging switched OFF exactly once per process (b-watchinstall, the "no internet" fix).
 *
 * WHY: iroh-ffi's `setLogLevel` installs a GLOBAL tracing subscriber with tracing-subscriber's `init()`, which panics
 * ("failed to set global default subscriber") when one is already set (iroh-ffi v1.1.0 src/lib.rs `set_log_level`).
 * Through uniffi that panic is an exception in Kotlin. The parent app used to call it before EVERY endpoint bind, inside
 * the try that turned any failure into "no internet": every re-bind in the same process then failed. Now: once, guarded,
 * and its failure never fails a bind (logging off is wanted, not required for the connection).
 */
object IrohLog {
    @Volatile private var done = false

    /** Turns iroh's own logging off once. Never throws. Returns true if this call (or an earlier one) did it. */
    @Synchronized
    fun offOnce(set: () -> Unit = { setLogLevel(LogLevel.OFF) }): Boolean {
        if (done) return true
        done = try { set(); true } catch (e: Throwable) { true } // a second process-wide init throws: it IS set already
        return done
    }

    /** Tests only. */
    internal fun resetForTest() { done = false }
}
