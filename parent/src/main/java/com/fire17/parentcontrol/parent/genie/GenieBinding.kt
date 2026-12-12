package com.fire17.parentcontrol.parent.genie

import android.content.Context
import android.util.Base64
import computer.iroh.SecretKey
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The Genie link's own iroh identity + which Genie it belongs to. Copied from Storage Genie's Binding.kt
 * (an earlier project, proven on a real phone), renamed, with a STRICTER pairing window (lead's review,
 * 2026-12-03; rules in [GenieWindow]): only the parent's action mints a code, a connection attempt never does,
 * and the fifth wrong code closes the window instead of rotating the code. Plus the switch/paused flags.
 *
 * One phone, one Genie: the 6-char code is good for exactly one successful pairing. It is then traded for
 * a long random token that only that Genie holds (stored here only as its sha256), and the code dies.
 * While a binding exists, every other Genie is refused ("bound"); only the parent tapping
 * "שכח את ה-Genie" in the app clears it.
 *
 * The secret key here is NOT the parent's kid-link key (the vault's): it is a separate key, so the node id
 * in the share line is not the id every kid phone pinned. Secrets (key, code, token hash, node id) never
 * reach a log line.
 */
object GenieBinding {
    private const val PREFS = "pc.genie.binding"
    private const val ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
    private val rng = SecureRandom()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun secretKey(ctx: Context): SecretKey {
        val p = prefs(ctx)
        p.getString("sk", null)?.let {
            try { return SecretKey.fromBytes(Base64.decode(it, Base64.NO_WRAP)) } catch (_: Throwable) {}
        }
        val k = SecretKey.generate()
        p.edit().putString("sk", Base64.encodeToString(k.toBytes(), Base64.NO_WRAP)).commit()
        return k
    }

    fun nodeId(ctx: Context): String = secretKey(ctx).public().toString()

    private fun pairing(ctx: Context): GenieWindow.Pairing {
        val p = prefs(ctx)
        return GenieWindow.Pairing(p.getString("code", null), p.getLong("codeAt", 0L), p.getInt("fails", 0))
    }

    private fun save(ctx: Context, w: GenieWindow.Pairing) {
        val e = prefs(ctx).edit().putLong("codeAt", w.codeAt).putInt("fails", w.fails)
        if (w.code == null) e.remove("code") else e.putString("code", w.code)
        e.commit()
    }

    /** The code on screen, or null when no window is open. NEVER mints one (see [freshCodeIfStale]). */
    @Synchronized
    fun liveCode(ctx: Context): String? = pairing(ctx).takeIf { GenieWindow.isOpen(it, System.currentTimeMillis()) }?.code

    /**
     * The ONLY place a code is minted, and only on the PARENT's action ([GenieWindow.Trigger]): entering the Genie
     * page, turning the switch on, the Share tap. A redraw never mints. Mints only while unbound and no code is live
     * ([GenieWindow.shouldMint]); the 30-minute clock starts here.
     */
    @Synchronized
    fun freshCodeIfStale(ctx: Context, trigger: GenieWindow.Trigger) {
        val now = System.currentTimeMillis()
        if (!GenieWindow.shouldMint(trigger, switchOn(ctx), isBound(ctx), pairing(ctx), now)) return
        val c = (1..6).map { ALPHABET[rng.nextInt(ALPHABET.length)] }.joinToString("")
        save(ctx, GenieWindow.Pairing(c, now, 0))
        GenieLog.link(ctx, "code_new")
    }

    /** A code is live and nobody is bound: the service may listen for the pairing. */
    fun isPairingOpen(ctx: Context): Boolean = !isBound(ctx) && liveCode(ctx) != null

    /** The share line, or null when no window is open (the caller mints first, on the parent's tap). */
    fun pairingLine(ctx: Context): String? = liveCode(ctx)?.let { "PARENT-CONTROL ${nodeId(ctx)}:$it" }

    fun genie(ctx: Context): String? = prefs(ctx).getString("genie", null)
    fun isBound(ctx: Context) = prefs(ctx).getString("tokenHash", null) != null
    fun pairedAt(ctx: Context): Long = prefs(ctx).getLong("pairedAt", 0L)

    sealed class Auth {
        data class Ok(val genie: String, val newToken: String?) : Auth()
        /** [closed] = this refusal closed the pairing window (the fifth wrong code). */
        data class Refused(val error: String, val closed: Boolean = false) : Auth()
    }

    /**
     * Decide the first frame of a connection ([GenieWindow.decide]). Constant-time compares; never logs secrets;
     * NEVER mints a code: a closed window stays closed whatever arrives.
     */
    @Synchronized
    fun authenticate(ctx: Context, given: String, genie: String): Auth {
        val p = prefs(ctx)
        val tokenHash = p.getString("tokenHash", null)
        val w = pairing(ctx)
        val step = GenieWindow.decide(
            bound = tokenHash != null,
            tokenMatches = tokenHash != null && eq(hash(given), tokenHash),
            p = w,
            codeMatches = w.code != null && given.isNotEmpty() && eq(given.trim().uppercase(), w.code),
            now = System.currentTimeMillis(),
        )
        return when (step.verdict) {
            GenieWindow.Verdict.TOKEN_OK -> Auth.Ok(p.getString("genie", "") ?: "", null)
            GenieWindow.Verdict.REFUSE_BOUND -> { GenieLog.link(ctx, "refused_bound"); Auth.Refused("bound") }
            GenieWindow.Verdict.REFUSE_CLOSED -> Auth.Refused("auth") // nothing changes, nothing is logged
            GenieWindow.Verdict.PAIR -> {
                val tok = ByteArray(32).also { rng.nextBytes(it) }
                val token = Base64.encodeToString(tok, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
                save(ctx, step.next)
                p.edit().putString("tokenHash", hash(token)).putString("genie", genie.take(80))
                    .putLong("pairedAt", System.currentTimeMillis()).commit()
                GenieLog.link(ctx, "paired")
                Auth.Ok(genie, token)
            }
            GenieWindow.Verdict.REFUSE_WRONG -> { save(ctx, step.next); GenieLog.link(ctx, "wrong_code"); Auth.Refused("auth") }
            GenieWindow.Verdict.REFUSE_AND_CLOSE -> {
                save(ctx, step.next)
                GenieLog.link(ctx, "wrong_code")
                GenieLog.link(ctx, "pairing_closed")
                Auth.Refused("auth", closed = true)
            }
        }
    }

    /**
     * "שכח את ה-Genie": the ONLY way to unbind. The code is dropped too (SG made a new one here): no pairing
     * window opens until the page shows a fresh code ([freshCodeIfStale]), so the link stops at once.
     */
    @Synchronized
    fun forget(ctx: Context) {
        prefs(ctx).edit().remove("tokenHash").remove("genie").remove("pairedAt").commit()
        save(ctx, GenieWindow.Pairing.CLOSED)
        GenieLog.link(ctx, "forgot")
    }

    // ---- the Genie switch (DEFAULT OFF) and the notification's Stop ----
    fun switchOn(ctx: Context): Boolean = prefs(ctx).getBoolean("switch", false)

    fun setSwitch(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("switch", on).putBoolean("paused", false).commit()
        GenieLog.link(ctx, if (on) "switch_on" else "switch_off")
    }

    fun paused(ctx: Context): Boolean = prefs(ctx).getBoolean("paused", false)
    fun setPaused(ctx: Context, p: Boolean) { prefs(ctx).edit().putBoolean("paused", p).commit() }

    private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun eq(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
}
