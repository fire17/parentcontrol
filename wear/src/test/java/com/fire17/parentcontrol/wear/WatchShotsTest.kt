package com.fire17.parentcontrol.wear

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.wear.compose.material.MaterialTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration

/**
 * PICTURES of the watch's one screen, RENDERED IN A TEST (Robolectric native graphics): not seen on a watch.
 * Robolectric draws the activity as a square; it does NOT apply a round watch's clip. So each picture gets the screen's
 * CIRCLE drawn on top by this test (red outline, the area outside it darkened): anything outside the red circle is what a
 * round watch would cut. Hebrew (RTL), round qualifiers, 192dp and 225dp.
 *
 * Off unless -Pwatchshots (the CI picture step sets it). Output: out/wear/watch-shots/watch-<case>-<size>dp.png
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "iw-rIL-round-watch-xhdpi")
class WatchShotsTest {
    private val outDir = File(System.getProperty("pc.watchshots.dir") ?: "build/watch-shots")

    @Before fun onlyWhenAsked() {
        assumeTrue("watch pictures only with -Pwatchshots", System.getProperty("pc.watchshots") == "true")
        outDir.mkdirs()
    }

    private fun idle(ms: Long = 300) {
        val looper = shadowOf(Looper.getMainLooper())
        var left = ms
        while (left > 0) { looper.idleFor(Duration.ofMillis(50)); left -= 50 }
        looper.idle()
    }

    private fun shot(name: String, buttons: List<String>, now: String = "FULL", last: PhoneLink.Outcome? = null, sending: Boolean = false) {
        for (dp in listOf(192, 225)) {
            RuntimeEnvironment.setQualifiers("+w${dp}dp-h${dp}dp")
            val ctl = Robolectric.buildActivity(ComponentActivity::class.java).setup()
            val act = ctl.get()
            act.setContent {
                MaterialTheme {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colors.background)) {
                        ScreenContent(loaded = true, state = Wire.State(true, buttons, now), now = now, sending = sending, last = last, onTap = {})
                    }
                }
            }
            idle(); act.window.decorView.invalidate(); idle()
            val root = act.window.decorView
            val bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            root.draw(c)
            // The round screen: darken outside the circle, outline it in red.
            val d = minOf(bmp.width, bmp.height).toFloat()
            val cx = bmp.width / 2f; val cy = bmp.height / 2f; val r = d / 2f
            val shade = Paint().apply { color = Color.argb(150, 0, 0, 0) }
            for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
                val dx = x + 0.5f - cx; val dy = y + 0.5f - cy
                if (dx * dx + dy * dy > r * r) bmp.setPixel(x, y, blend(bmp.getPixel(x, y)))
            }
            c.drawCircle(cx, cy, r - 1f, Paint().apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.RED; isAntiAlias = true })
            val f = File(outDir, "watch-$name-${dp}dp.png")
            f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val round = act.resources.configuration.isScreenRound
            val rtl = act.resources.configuration.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL
            println("WATCHSHOT ${f.name} ${bmp.width}x${bmp.height}px round=$round rtl=$rtl font=${act.resources.configuration.fontScale} shade=${shade.color != 0}")
            ctl.pause().stop().destroy()
        }
    }

    private fun blend(px: Int): Int = Color.rgb(Color.red(px) / 3, Color.green(px) / 3, Color.blue(px) / 3)

    @Test fun threeButtons() = shot("3buttons", listOf("FULL", "LIMITED", "LOCK_ALL"), now = "LIMITED")
    @Test fun fourButtons() = shot("4buttons", listOf("FULL", "LIMITED", "LOCK_ALL", "END_LOCK"))
    @Test fun fiveButtons() = shot("5buttons", listOf("FULL", "PARTIAL", "LIMITED", "LOCK_ALL", "LOCK_MORNING"), now = "PARTIAL")
    @Test fun longestTwoLineLabel() = shot("longlabel", listOf("LOCK_MORNING", "END_LOCK", "FULL"), now = "LOCKED")
    @Test fun sentOnTheTopLine() = shot("sent", listOf("FULL", "LIMITED", "LOCK_ALL", "END_LOCK"), last = PhoneLink.Outcome.SENT)
    @Test fun failureMessageWhole() = shot("failure-kidold", listOf("FULL", "LIMITED", "LOCK_ALL", "END_LOCK"), last = PhoneLink.Outcome.KID_OLD)
    @Test fun failureUnreachable() = shot("failure-unreachable", listOf("FULL", "LOCK_ALL"), last = PhoneLink.Outcome.UNREACHABLE)
    @Test fun fiveButtonsLocked() = shot("5buttons-locked", listOf("FULL", "PARTIAL", "LIMITED", "LOCK_ALL", "END_LOCK"), now = "LOCKED")
}
