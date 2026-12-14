package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** See the selection on a bright banner even when the tile never lifts. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class FocusRingTest {
    @get:Rule val rule = createComposeRule()

    @Test fun focusHasLightAndDarkEdgesWithoutMotion() {
        Prefs.init(RuntimeEnvironment.getApplication())
        try {
            Prefs.set(Prefs.MOTION, "off")
            val white = Bitmap.createBitmap(16, 9, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
            val s = HomeState().apply {
                liveOk = false // Robolectric can draw the painted sky, but not an OpenGL TextureView.
                loading = false
                apps = Prefs.DEFAULT_DOCK.take(2).map { AppEntry(it, it, Intent(), white.asImageBitmap(), null, Color.White) }
            }
            val act = object : Actions {
                override fun open(c: Card) {}
                override fun amazonHome() {}
            }
            rule.mainClock.autoAdvance = false
            rule.setContent { Home(s, act) }
            rule.mainClock.advanceTimeBy(700)
            rule.onRoot().performKeyInput { pressKey(Key.DirectionRight) }
            rule.mainClock.advanceTimeBy(120)
            val tile = s.rects.getValue(s.dock()[1].key)
            val pixels = rule.onRoot().captureToImage().toPixelMap()
            fun red(dx: Int) = pixels[tile.left.toInt() + dx, tile.center.y.toInt()].red
            assertTrue("white outline", red(1) > .9f)
            assertTrue("dark inset", red(3) < .55f)
            assertTrue("white app banner", red(6) > .9f)
        } finally {
            Prefs.set(Prefs.MOTION, "")
            Prefs.forget()
        }
    }
}
