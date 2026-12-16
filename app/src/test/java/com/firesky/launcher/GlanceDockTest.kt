package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class GlanceDockTest {
    @get:Rule val rule = createComposeRule()

    @Test fun aLongDockKeepsTheLastAppOnScreenAndCanComeBack() {
        val g = GlanceState()
        g.apps = (1..24).map { AppEntry("pkg$it", "App $it", Intent(), null, null, Color.Blue) }
        g.index = 23
        rule.setContent { GlanceView(g, 1280) }
        g.mode = GlanceMode.FULL
        rule.waitForIdle()
        // One label over the dock and another in the tile itself.
        fun visible(name: String) {
            val nodes = rule.onAllNodes(androidx.compose.ui.test.hasText(name))
            assertEquals(2, nodes.fetchSemanticsNodes().size)
            nodes[1].assertIsDisplayed()
        }
        visible("App 24")
        g.index = 0
        visible("App 1")
    }

    @Test fun okWithoutAPinnedPlayerIsAlwaysSafe() {
        val app = RuntimeEnvironment.getApplication()
        val glance = Glance(app)
        glance.full()
        try {
            assertEquals(-1, glance.state.index)
            glance.state.apps = listOf(AppEntry("other", "Other", Intent("other"), null, null, Color.Gray))
            glance.key(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
            assertNull(shadowOf(app).nextStartedActivity)
            assertEquals(GlanceMode.NONE, glance.state.mode)
        } finally { glance.end() }
    }

    @Test fun motionOffKeepsTheTileStillWhileTheRemoteTraversesTheDock() {
        val app = RuntimeEnvironment.getApplication()
        val glance = Glance(app)
        Prefs.init(app)
        Prefs.set(Prefs.MOTION, "off")
        try {
            val image = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()
            val g = glance.state
            g.apps = (1..16).map { AppEntry("pkg$it", "App $it", Intent(), image, null, Color.Blue) }
            g.mode = GlanceMode.FULL
            g.index = -1
            g.first = -1
            rule.setContent { GlanceView(g, 1280) }
            rule.onNodeWithText("Return").assertIsDisplayed()
            fun step(k: Int) = rule.runOnUiThread { glance.key(KeyEvent(KeyEvent.ACTION_DOWN, k)) }
            repeat(20) { step(KeyEvent.KEYCODE_DPAD_RIGHT) }
            assertEquals(15, g.index)
            val end = rule.onNodeWithContentDescription("App 16").assertIsDisplayed().fetchSemanticsNode()
            assertEquals(100f, end.boundsInRoot.width, 1f)
            assertEquals(56f, end.boundsInRoot.height, 1f)
            repeat(20) { step(KeyEvent.KEYCODE_DPAD_LEFT) }
            assertEquals(-1, g.index)
            rule.onNodeWithText("Return").assertIsDisplayed()
        } finally {
            glance.end()
            Prefs.forget()
        }
    }
}
