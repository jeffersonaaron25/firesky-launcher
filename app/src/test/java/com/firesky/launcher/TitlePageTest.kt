package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A title's own page, with its real text layout, driven with the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class TitlePageTest {
    @get:Rule val rule = createComposeRule()
    private val s = HomeState().apply {
        liveOk = false
        loading = false
        apps = listOf(AppEntry("service", "Orchard", Intent(), null, null, Color.Gray))
    }
    private val memory = LogoCache()
    private val act = object : Actions {
        override fun open(c: Card) = error("Unexpected launch")
        override fun amazonHome() {}
        override fun cachedLogo(path: String) = memory[path]
    }

    private fun picture(color: Int) = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply {
        eraseColor(color)
    }.asImageBitmap()

    private fun info(key: String, title: String, plot: String, logo: String? = null, minutes: Int = 20) =
        Details.Info(key, title, plot, "2026", "PG", "", listOf("Drama", "Mystery", "Comedy"),
            8.5, 420, listOf("Actor Name"), "Directed by Someone", null, minutes = minutes, logo = logo)

    private fun film(id: Int, title: String, plot: String, logo: String? = null, minutes: Int = 20) {
        val item = Tmdb.Item(id, true, title, true, "service", "/$id.jpg", 100.0 - id, "link")
        s.titles += item
        s.details += item.key to info(item.key, title, plot, logo, minutes)
        s.thumbs["t-${item.key}"] = picture(if (id == 1) android.graphics.Color.GREEN else android.graphics.Color.RED)
    }

    private fun press(key: Key) {
        rule.onRoot().performKeyInput { pressKey(key) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(70)
    }

    private fun text(value: String) = rule.onAllNodesWithText(value, substring = true)

    @Test fun theTwelveEntryCacheCountsDarkLogosAndRefreshesRecentLookups() {
        val image = picture(android.graphics.Color.WHITE)
        memory["/0"] = null
        for (i in 1..11) memory["/$i"] = image
        assertEquals(Logo.Text, memory["/0"])
        memory["/12"] = image
        assertEquals(Logo.Unloaded, memory["/1"])
        assertTrue(memory["/2"] is Logo.Ready)
        assertEquals(Logo.Text, memory["/0"])
    }

    @Config(qualifiers = "w1280dp-h720dp-land-xhdpi")
    @Test fun theBookmarkAndAllFourActionsFitAtTvDensity() {
        val title = "The Long Quiet"
        film(1, title, "A signal in the night draws two strangers to a lighthouse.")
        s.apps = listOf(AppEntry("service", "Amazon Prime Video", Intent(), null, null, Color.Gray),
            AppEntry(YOUTUBE, "YouTube", Intent(), null, null, Color.Gray))
        s.details = mapOf("title:m1" to Details.Info("title:m1", title, "An old lighthouse picks up a signal.",
            "2026", "PG", "1 h 45 min", listOf("Drama", "Mystery"), 8.2, 900, emptyList(), "", "clip", 105))
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        rule.mainClock.advanceTimeBy(800)
        press(Key.Enter)
        rule.mainClock.advanceTimeBy(1000)
        val last = text("Seen it").fetchSemanticsNodes().single().boundsInRoot
        val pixels = rule.onRoot().captureToImage()
        val scale = pixels.width / 1280f
        assertTrue("Last action cut off: $last", last.width > 50 * scale && last.right < pixels.width - 28 * scale)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.Enter)
        // Saving changes the label, not the tile's width, so the tiles after it stay where they were.
        assertEquals(last.left, text("Seen it").fetchSemanticsNodes().single().boundsInRoot.left, 1f)
        val label = text("Unsave").fetchSemanticsNodes().single().boundsInRoot
        val saved = rule.onRoot().captureToImage().toPixelMap()
        val x = (label.left - 17 * scale).toInt()
        val y = label.center.y.toInt()
        assertTrue("Ink inside bookmark", saved[x, y].red < .25f)
        assertTrue("White tile above bookmark", saved[x, y - (14 * scale).toInt()].red > .9f)
    }

    @Test fun aNewEpisodeIsTimedByItsOwnLengthOnHomeAndOnItsPage() {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        s.watching = listOf(Watching.Item("service", "abc", "Harbour", 2, 4, null, "resume",
            Long.MAX_VALUE, "page", 60_000, 600_000, System.currentTimeMillis()))
        s.shows = mapOf("Harbour" to Shows.Info(42, emptyMap(), null, Shows.Ep(2, 5, today, 27)))
        // The show's episodes usually run 20 minutes. This one runs 27.
        s.details = mapOf("title:t42" to info("title:t42", "Harbour", "A town by the sea."))
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        rule.mainClock.advanceTimeBy(700)
        press(Key.DirectionRight)
        text("S2 E5 · out today · 27 min · ends").assertCountEquals(1)
        text("per episode").assertCountEquals(0)
        press(Key.DirectionCenter)
        rule.mainClock.advanceTimeBy(700)
        text("S2 E5 · 27 min · ends").assertCountEquals(1)
        text("if you start now").assertCountEquals(1)
        text("Episodes about").assertCountEquals(0)
    }
}
