package com.firesky.launcher

import android.content.Intent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class QuickGuideTest {
    @get:Rule val rule = createComposeRule()

    private val act = object : Actions {
        override fun open(c: Card) { throw AssertionError("Unexpected launch of ${c.key}") }
        override fun amazonHome() {}
    }

    private val invite = "Learn how to use FireSky"
    private fun start() = HomeState().apply {
        load(RuntimeEnvironment.getApplication())
        apps = listOf(AppEntry("com.netflix.ninja", "Netflix", Intent(), null, null, Color.Gray))
        resume = Resume.Info(apps.first().pkg, 60_000, 600_000, System.currentTimeMillis())
    }

    private val state by lazy { mutableStateOf(start()) }
    private val s get() = state.value

    @Before fun setUp() {
        rule.mainClock.autoAdvance = false
        rule.setContent { key(s) { Home(s, act) } }
        settle()
    }

    private fun settle() = rule.mainClock.advanceTimeBy(750)
    private fun press(k: Key) {
        rule.onRoot().performKeyInput { pressKey(k) }
        settle()
    }

    private fun expect(text: String, count: Int = 1) {
        rule.onAllNodesWithText(text).assertCountEquals(count)
    }

    @Test fun theGuideDoesNotMoveHomeAndDoneSurvivesHomeWakeAndRestart() {
        expect(invite)
        expect("Dismiss")
        assertEquals("t-resume", s.focusAt)
        press(Key.DirectionLeft)
        expect("Done")
        assertFalse(s.plain)
        press(Key.MediaPlayPause)
        press(Key.DirectionCenter)
        assertTrue(s.plain)
        assertEquals("t-resume", s.focusAt)
        expect(invite, 0)
        s.woke(); settle()
        expect(invite, 0)
        state.value = start(); settle()
        expect(invite, 0)
        press(Key.DirectionLeft)
        expect("Done", 0)
    }

    @Test fun theGuideShowsTheRemoteSymbolsAndDistinguishesHoldingMenu() {
        press(Key.DirectionLeft)
        expect("Play/Pause", 0)
        expect("Menu", 0)
        expect("Hold Menu", 0)
        expect("Hold")
        // Each line stays a single line, so the page can be taken in at a glance.
        val lines = listOf("Press OK again to watch, or move right to save or rate it.", "Holding OK works too. Try Skip tonight on a suggestion.",
            "Some services open the title page or the app instead.").map { rule.onAllNodesWithText(it).fetchSemanticsNodes().single().size.height }
        assertEquals("A line wraps: $lines", 1, lines.toSet().size)
        rule.onAllNodesWithContentDescription("Play/Pause").assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Menu").assertCountEquals(2)
    }

    @Test fun dismissIsPermanentAndSettingsCanAlwaysOpenTheGuide() {
        expect(invite)
        press(Key.Back)
        expect(invite, 0)
        state.value = start(); settle()
        expect(invite, 0)
        s.openSettings(SettingsPage.ABOUT, act)
        val index = settingRows(s, act).indexOfFirst { it.label == invite }
        assertTrue(index >= 0)
        s.settingsIndex = index; settle()
        press(Key.DirectionCenter)
        expect("Done")
        press(Key.Back)
        assertTrue(s.settings)
        assertEquals(index, s.settingsIndex)
        repeat(2) { press(Key.Back) }
        expect(invite, 0)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aWideWeatherAlertCannotCoverDismiss() {
        val message = "Rain at 10 PM · Northern lights possible · look north tonight"
        s.wx = Weather.Wx(-12, -16, 12, 2, false, message, emptyList(), emptyList(), emptyList(), Sky.DEFAULT_SUN)
        settle()
        val status = rule.onAllNodesWithText(message).fetchSemanticsNodes().single().boundsInRoot
        val dismiss = rule.onAllNodesWithText("Dismiss").fetchSemanticsNodes().single().boundsInRoot
        assertTrue("Dismiss $dismiss overlaps $status", dismiss.right + 56f < status.left || dismiss.top > status.bottom + 12f)
        assertTrue(dismiss.bottom < 176f)
    }

    // TVs draw a design unit as 1.5 or 2 pixels. The remote's body must stay the drawing's own size there.
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w1280dp-h720dp-land-xhdpi")
    @Test fun theRemoteKeepsItsSizeAtTvDensity() {
        // Robolectric can draw the painted sky, but not the OpenGL one.
        state.value = start().apply { liveOk = false }; settle()
        press(Key.DirectionLeft)
        expect("Done")
        val pixels = rule.onRoot().captureToImage().toPixelMap()
        val k = pixels.width / 1280f
        fun red(x: Int, y: Int) = pixels[(x * k).toInt(), (y * k).toInt()].red
        // The foot of the remote, then the lighter page just below it.
        assertTrue("inside ${red(1052, 590)}", red(1052, 590) < .12f)
        assertTrue("below ${red(1052, 660)}", red(1052, 660) > .2f)
    }

    @Test fun leftWorksAsTheFirstTileChangesAfterRestart() {
        state.value = start().apply { resume = null; liveOk = false }
        settle()
        expect(invite)
        s.resume = Resume.Info(s.apps.first().pkg, 60_000, 600_000, System.currentTimeMillis())
        settle()
        expect(invite)
        assertEquals("t-resume", s.focusAt)
        press(Key.DirectionLeft)
        expect("Done")
        press(Key.Back)
        s.resume = null
        settle()
        expect(invite)
        press(Key.DirectionLeft)
        expect("Done")
    }

    @Test fun scrollingLeftStopsAtTheFirstTileWithoutOpeningTheGuide() {
        s.resume = null
        settle()
        val first = s.focusAt
        press(Key.DirectionRight)
        rule.onRoot().performKeyInput {
            keyDown(Key.DirectionLeft)
            advanceEventTime(1200L)
            keyUp(Key.DirectionLeft)
        }
        settle()
        assertEquals(first, s.focusAt)
        expect("Done", 0)
        expect(invite)
    }

    @Test fun backingOutPostponesAndHomeDoesNotTrapTheRemote() {
        press(Key.DirectionLeft)
        press(Key.Back)
        expect(invite)
        press(Key.DirectionLeft)
        s.home(); settle()
        expect("Done", 0)
        expect(invite)
        press(Key.Menu)
        expect(invite, 0)
        press(Key.Back)
        expect(invite)
        press(Key.DirectionDown)
        expect(invite, 0)
        press(Key.DirectionUp)
        expect(invite)
    }
}
