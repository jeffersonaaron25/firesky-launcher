package com.firesky.launcher

import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/**
 * Presses made on the picture of the home screen are handed to the real one as key events through
 * the activity, the way MainActivity plays them. This checks they act as the same presses would
 * from the remote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class PlayedKeysTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()
    private val s = HomeState()
    private val act = object : Actions {
        override fun open(c: Card) { s.tryLaunch(c) { opened += c.key; true } }
        override fun amazonHome() {}
    }

    @Before fun setUp() {
        s.load(rule.activity)
        s.apps = listOf("com.netflix.ninja" to "Netflix", "com.amazon.firebat" to "Prime Video", "com.hulu.plus" to "Hulu")
            .map { (pkg, label) -> AppEntry(pkg, label, Intent(), null, null, Color.Gray) }
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        rule.mainClock.advanceTimeBy(700)
    }

    private fun play(keys: List<Pair<Int, Int>>) = rule.runOnUiThread {
        val t = SystemClock.uptimeMillis()
        for ((code, action) in keys) rule.activity.dispatchKeyEvent(KeyEvent(t, t, action, code, 0))
    }

    private fun rightTwiceThenOk() {
        val typed = TypeAhead()
        for (k in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER)) {
            typed.keep(k, KeyEvent.ACTION_DOWN, 0); typed.keep(k, KeyEvent.ACTION_UP, 0)
        }
        play(typed.take())
        rule.mainClock.advanceTimeBy(120)
    }

    /** A whole sequence can arrive in one frame, before the rest of the row has been laid out. */
    @Test fun playedPressesCanCrossMoreAndOpenTheRightTitle() {
        s.titles = (1..4).map { Tmdb.Item(it, false, "Show $it", true, s.apps.first().pkg, "/b$it.jpg", 10.0 - it, null) }
        val art = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        s.titles.forEach { s.thumbs["t-${it.key}"] = art }
        rule.mainClock.advanceTimeBy(700)
        assertEquals("t-title:t1", s.focusAt)
        rightTwiceThenOk()
        assertEquals(emptyList<String>(), opened)
        assertEquals("t-title:t3", s.detail?.card?.key)
        play(listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to KeyEvent.ACTION_UP))
        assertEquals(listOf("t-title:t3"), opened)
    }

    /**
     * If the screen stops drawing between Right and the next pick appearing (another app comes up,
     * the TV sleeps), an OK kept from back then must not open a title by itself later.
     */
    @Test fun pressesKeptThroughAStallAreNotPlayedLate() {
        s.titles = (1..4).map { Tmdb.Item(it, false, "Show $it", true, s.apps.first().pkg, "/b$it.jpg", 10.0 - it, null) }
        val art = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        s.titles.forEach { s.thumbs["t-${it.key}"] = art }
        rule.mainClock.advanceTimeBy(700)
        assertEquals("t-title:t1", s.focusAt)
        play(listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER).flatMap { listOf(it to KeyEvent.ACTION_DOWN, it to KeyEvent.ACTION_UP) })
        ShadowSystemClock.advanceBy(Duration.ofMillis(HomeState.REVEAL_HOLD_MS + 100))
        rule.mainClock.advanceTimeBy(120)
        // The row still opens on the pick that was asked for; the old OK is dropped, and the remote is free.
        assertEquals("t-title:t2", s.focusAt)
        assertEquals(emptyList<String>(), opened)
        assertNull(s.reveal)
        assertNull(s.detail)
    }

    /**
     * Just after FireSky starts, laying out the opened row can hold up the main thread for half a
     * second. The release of the Right that opened it is then handled late, though it was pressed in time.
     */
    @Test fun aReleaseHandledLateStillOpensOnThePick() {
        s.titles = (1..4).map { Tmdb.Item(it, false, "Show $it", true, s.apps.first().pkg, "/b$it.jpg", 10.0 - it, null) }
        val art = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        s.titles.forEach { s.thumbs["t-${it.key}"] = art }
        rule.mainClock.advanceTimeBy(700)
        assertEquals("t-title:t1", s.focusAt)
        val pressed = SystemClock.uptimeMillis()
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(pressed, pressed, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0))
        }
        ShadowSystemClock.advanceBy(Duration.ofMillis(HomeState.REVEAL_HOLD_MS + 100))
        rule.runOnUiThread {
            rule.activity.dispatchKeyEvent(KeyEvent(pressed, pressed + 40, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 0))
        }
        rule.mainClock.advanceTimeBy(120)
        assertEquals("t-title:t2", s.focusAt)
        assertNull(s.reveal)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun aBurstAcrossTheDockTargetsItsNeighboursDirectly() {
        val dock = s.dock().map { it.key }
        // Record direct requests while still moving real Compose focus.
        val move = s.focusNow
        val requested = mutableListOf<String>()
        s.focusNow = { key -> requested += key; move(key) }
        val arrows = List(dock.size) { KeyEvent.KEYCODE_DPAD_RIGHT } +
            List(dock.size) { KeyEvent.KEYCODE_DPAD_LEFT }
        play(arrows.flatMap { listOf(it to KeyEvent.ACTION_DOWN, it to KeyEvent.ACTION_UP) })
        assertEquals(dock.drop(1) + dock.dropLast(1).reversed(), requested)
        assertEquals(dock.first(), s.focusAt)
        assertEquals(emptyList<String>(), opened)
    }

    @Test fun playedPressesMoveAndOpenLikeTheRemote() {
        val dock = s.dock().map { it.key }
        assertEquals(dock[0], s.focusAt)
        rightTwiceThenOk()
        assertEquals(dock[2], s.focusAt)
        assertEquals(listOf(dock[2]), opened)
    }

    @Test fun fastOkAfterSkipTonightOpensOnlyTheReplacement() {
        s.titles = (1..3).map { Tmdb.Item(it, true, "Film $it", true, s.apps.first().pkg, "/$it.jpg", 10.0 - it, null) }
        val art = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        s.titles.forEach { s.thumbs["t-${it.key}"] = art }
        rule.mainClock.advanceTimeBy(700)
        assertEquals("t-title:m1", s.focusAt)
        play(listOf(KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_DPAD_CENTER).flatMap { listOf(it to KeyEvent.ACTION_DOWN, it to KeyEvent.ACTION_UP) })
        rule.mainClock.advanceTimeBy(500)
        assertEquals(emptyList<String>(), opened)
        assertEquals("t-title:m2", s.detail?.card?.key)
        play(listOf(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE to KeyEvent.ACTION_UP))
        assertEquals(listOf("t-title:m2"), opened)
    }
}
