package com.fire17.parentcontrol.kid

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * The instant cover (owner, 2026-12-02 16:27: "I see a glimpse into the app before the block
 * screen"). The moment the guard decides to block, this draws a plain dark screen straight over
 * the app, without waiting for one of our screens to open. Our real block card then opens under
 * it and the cover goes away.
 *
 * Only with "display over other apps" granted (the permission the app already has in its list).
 * It shows no content of the app underneath and reads nothing from it. It is short-lived by
 * construction: removed when our own screen is up, and in any case after [MAX_MS], so it can never
 * stay stuck over the phone. The guard never blocks during a call, so it never covers one.
 *
 * NOT verified on a device: whether every vendor lets it reach under the status and navigation bars.
 */
object BlockCover {
    private const val MAX_MS = 2_500L
    private const val HIDE_DELAY_MS = 220L // let the block card draw its first frames under the cover
    private const val NIGHT = 0xFF070B1E.toInt() // = KidColors.Night, the block card's background

    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null
    private val remove = Runnable { removeNow() }

    fun show(ctx: Context) {
        val app = ctx.applicationContext
        if (!canDraw(app)) return
        main.post {
            main.removeCallbacks(remove)
            if (view == null) {
                try {
                    val v = build(app)
                    app.getSystemService(WindowManager::class.java).addView(v, params())
                    view = v
                } catch (t: Throwable) {
                    view = null // refused: the normal block screen still opens
                }
            }
            main.postDelayed(remove, MAX_MS)
        }
    }

    /** Our own screen is on top now. */
    fun hideSoon() {
        main.removeCallbacks(remove)
        main.postDelayed(remove, HIDE_DELAY_MS)
    }

    private fun removeNow() {
        val v = view ?: return
        view = null
        try {
            v.context.getSystemService(WindowManager::class.java).removeView(v)
        } catch (t: Throwable) { /* already gone */ }
    }

    /** The block card's page colour in the look the parent chose ([NIGHT] in "default", and on any doubt). */
    private fun night(ctx: Context): Int = try {
        com.fire17.parentcontrol.kid.ui.KidStyles.of(lookInForce(ctx)).coverArgb // the child's own look only while he may choose
    } catch (t: Throwable) {
        NIGHT
    }

    private fun canDraw(ctx: Context): Boolean = try { Settings.canDrawOverlays(ctx) } catch (t: Throwable) { false }

    /** A plain sheet in the block card's own night colour: no words, so nothing is shown twice. */
    private fun build(ctx: Context): View = FrameLayout(ctx).apply {
        setBackgroundColor(night(ctx))
        isClickable = true // swallow taps meant for the app underneath
    }

    private fun params(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Not focusable: the home and back keys keep working, so the child can always leave.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.OPAQUE,
    ).apply {
        windowAnimations = 0 // appear and vanish at once: no fade that reads as a second screen
        if (Build.VERSION.SDK_INT >= 30) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }
}
