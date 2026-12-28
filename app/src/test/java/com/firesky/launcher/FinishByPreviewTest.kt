package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Drive the chooser, including its actual text layout and thumbnail, with the remote. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class FinishByPreviewTest {
    @get:Rule val rule = createComposeRule()
    private val s = HomeState().apply {
        liveOk = false
        loading = false
        apps = listOf(AppEntry("service", "Orchard", Intent(), null, null, Color.Gray))
    }
    private val logos = mutableListOf<String>()
    private val memory = LogoCache()
    private var loadMs = 0L
    private var active = 0
    private val act = object : Actions {
        override fun open(c: Card) = error("Unexpected launch")
        override fun amazonHome() {}
        override suspend fun art(c: Card): androidx.compose.ui.graphics.ImageBitmap? {
            check(s.detail?.card == c) { "The preview must use the card thumbnail" }
            return null
        }
        override fun cachedLogo(path: String) = memory[path]
        override suspend fun logo(path: String, cachedOnly: Boolean): ImageBitmap? {
            assertTrue("Browsing must not download lettering", cachedOnly || s.detail != null)
            assertEquals("Only one decode at a time", 0, active)
            active++
            try {
                logos += path
                delay(loadMs)
                val color = if (path == "/second") android.graphics.Color.YELLOW else android.graphics.Color.WHITE
                return picture(color).also { memory[path] = it }
            } finally { active-- }
        }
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

    private fun show() {
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        rule.mainClock.advanceTimeBy(700)
        press(Key.Menu)
        press(Key.DirectionCenter)
    }

    private fun text(value: String) = rule.onAllNodesWithText(value, substring = true)
    private fun thumbnail() = rule.onRoot().captureToImage().toPixelMap()[1000, 270]

    @Test fun oneCompactPreviewTracksTheChosenFilmAndClearsOnNoMatch() {
        film(1, "First", "Two sisters return to a lost island.")
        film(2, "Second", "A diver discovers a map.")
        show()
        text("Drama").assertCountEquals(1)
        text("Mystery").assertCountEquals(1)
        text("Comedy").assertCountEquals(0)
        text("Two sisters").assertCountEquals(1)
        text("Actor Name").assertCountEquals(0)
        text("Directed by").assertCountEquals(0)
        assertTrue(thumbnail().green > .9f)
        press(Key.DirectionDown)
        text("Two sisters").assertCountEquals(0)
        text("A diver").assertCountEquals(1)
        assertTrue(thumbnail().red > .9f)
        press(Key.DirectionUp)
        text("Two sisters").assertCountEquals(1)
        text("A diver").assertCountEquals(0)
        assertTrue(thumbnail().green > .9f)
        s.finishBy = FinishBy(emptyList(), System.currentTimeMillis())
        rule.mainClock.advanceTimeBy(200)
        text("No known running times").assertCountEquals(1)
        text("Two sisters").assertCountEquals(0)
        text("↑").assertCountEquals(0)
        text("Drama").assertCountEquals(0)
        assertTrue(thumbnail().green < .9f)
    }

    @Test fun oneMatchHasNoBrowseHintAndCannotMove() {
        film(1, "First", "Only this title fits.")
        show()
        text("↑").assertCountEquals(0)
        text("1 of 1").assertCountEquals(0)
        press(Key.DirectionUp)
        press(Key.DirectionDown)
        text("Only this title fits.").assertCountEquals(1)
    }

    @Test fun longCopyAndTwoLineTitlesStayClearOfTheRemoteAndTimes() {
        val name = "The Unusually Long Story of a Lighthouse Keeper and the Last Boat Home"
        film(1, name, "A lighthouse keeper waits for the last boat home. ".repeat(14))
        film(2, "Second", "")
        show()
        fun bounds(value: String) = text(value).fetchSemanticsNodes().single().boundsInRoot
        val story = bounds("A lighthouse keeper")
        assertTrue(story.height in 50f..90f)
        assertTrue(bounds("The Unusually").right < 800f)
        assertTrue(bounds("Ends around").bottom <= story.top)
        val icon = rule.onAllNodesWithContentDescription("Play/Pause").fetchSemanticsNodes().single().boundsInRoot
        val service = bounds("View on Orchard")
        assertTrue(story.bottom < icon.top)
        assertTrue(icon.right < service.left && icon.center.y in service.top..service.bottom)
        val position = bounds("1 of 2")
        assertTrue(service.right < position.left && position.bottom < bounds("to spare").top)
    }

    private fun frame(key: Key) {
        rule.onRoot().performKeyInput { keyDown(key); keyUp(key) }
        rule.waitForIdle()
        rule.mainClock.advanceTimeByFrame()
    }

    private fun logoOnly(name: String) {
        rule.onAllNodesWithContentDescription(name).assertCountEquals(1)
        rule.onAllNodesWithText(name).assertCountEquals(0)
    }

    private fun textOnly(name: String) {
        rule.onAllNodesWithText(name).assertCountEquals(1)
        rule.onAllNodesWithContentDescription(name).assertCountEquals(0)
    }

    @Test fun warmedLetteringIsThereOnTheFirstFrameAndNeverLeaksIntoTheNextChoice() {
        film(1, "First", "First story.", "/first")
        film(2, "Second", "Second story.", "/second")
        show()
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf("/first", "/second"), logos)
        logoOnly("First")
        for ((key, name) in listOf(Key.DirectionDown to "Second", Key.DirectionUp to "First")) {
            frame(key)
            repeat(5) {
                logoOnly(name)
                val image = rule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().single().boundsInRoot.center
                val pixel = rule.onRoot().captureToImage().toPixelMap()[image.x.toInt(), image.y.toInt()]
                assertEquals("Wrong artwork for $name", if (name == "First") 1f else 0f, pixel.blue, .05f)
                text("$name story").assertCountEquals(1)
                rule.onAllNodesWithContentDescription(if (name == "First") "Second" else "First").assertCountEquals(0)
                rule.mainClock.advanceTimeByFrame()
            }
        }
        assertEquals(2, logos.size)
    }

    /** Few films fit the first times offered, so it often opens on no match. The film a later time
     * brings up is known by then, and its lettering is there with it. */
    @Test fun theFilmALaterTimeBringsUpArrivesInItsLettering() {
        film(1, "First", "Story", "/first", minutes = 100)
        show()
        text("No match by").assertCountEquals(1)
        rule.mainClock.advanceTimeBy(300)
        assertEquals(listOf("/first"), logos)
        frame(Key.DirectionCenter)
        repeat(20) {
            logoOnly("First")
            rule.mainClock.advanceTimeByFrame()
        }
    }

    /** The title was already in its lettering, so opening its page mustn't go back to plain text first. */
    @Test fun infoOpensInTheLetteringFinishByWasShowing() {
        film(1, "First", "Story", "/first")
        show()
        rule.mainClock.advanceTimeBy(300)
        logoOnly("First")
        frame(Key.Enter)
        assertEquals("First", s.detail?.card?.title)
        repeat(30) {
            rule.onAllNodesWithText("First").assertCountEquals(0)
            rule.mainClock.advanceTimeByFrame()
        }
        logoOnly("First")
    }

    @Test fun openingReservesTheSpaceOnlyUntilTheFirstLogoIsReady() {
        film(1, "First", "Story", "/first")
        loadMs = 90
        show()
        rule.onAllNodesWithText("First").assertCountEquals(0)
        val top = text("Ends around").fetchSemanticsNodes().single().boundsInRoot.top
        rule.mainClock.advanceTimeBy(80)
        logoOnly("First")
        assertEquals(top, text("Ends around").fetchSemanticsNodes().single().boundsInRoot.top, .1f)
    }

    @Test fun aLateDecodeIsForTheNextVisitAndNeverReplacesVisibleText() {
        film(1, "First", "Story", "/first")
        film(2, "Second", "Story", "/second")
        loadMs = 450
        show()
        rule.mainClock.advanceTimeBy(96)
        textOnly("First")
        rule.mainClock.advanceTimeBy(400)
        textOnly("First")
        frame(Key.DirectionDown)
        textOnly("Second")
        rule.mainClock.advanceTimeBy(800)
        textOnly("Second")
        frame(Key.DirectionUp)
        logoOnly("First")
        frame(Key.DirectionDown)
        logoOnly("Second")
        assertEquals("Joining a warm-up mustn't restart it", listOf("/first", "/second"), logos)
    }

    @Test fun absentAndDarkLogosAlwaysUseTextEvenOnOpening() {
        film(1, "First", "Story", "/dark")
        film(2, "Second", "Story")
        memory["/dark"] = null
        show()
        textOnly("First")
        rule.mainClock.advanceTimeBy(500)
        textOnly("First")
        frame(Key.DirectionDown)
        textOnly("Second")
        rule.mainClock.advanceTimeBy(500)
        textOnly("Second")
        assertTrue(logos.isEmpty())
    }

    @Test fun fastBrowsingOnlyWarmsNearbyMatchesAndClosingStopsTheWorker() {
        for (id in 1..32) film(id, "Movie $id", "Story", "/$id")
        show()
        rule.mainClock.advanceTimeBy(350)
        assertEquals(3, logos.size)
        loadMs = 400
        repeat(25) { i ->
            frame(if (i < 20) Key.DirectionDown else Key.DirectionUp)
            val name = s.finishBy!!.selected!!.card.title
            if (memory["/" + name.substringAfter(" ")] is Logo.Ready) logoOnly(name) else textOnly(name)
            if (i % 2 == 0) frame(if (i % 4 == 0) Key.DirectionRight else Key.DirectionLeft)
        }
        assertEquals("No queue of skipped titles", 3, logos.size)
        rule.mainClock.advanceTimeBy(200)
        assertEquals(1, active)
        frame(Key.Back)
        rule.mainClock.advanceTimeBy(1500)
        assertEquals(0, active)
        assertEquals(4, logos.size)
    }

    @Test fun heldDirectionsAndChangingTheTimeNeverWarmEveryTitle() {
        for (id in 1..32) film(id, "Movie $id", "Story", "/$id")
        show()
        for (key in listOf(Key.DirectionDown, Key.DirectionUp, Key.DirectionRight, Key.DirectionLeft)) {
            rule.onRoot().performKeyInput { keyDown(key); advanceEventTime(850); keyUp(key) }
            rule.waitForIdle()
            rule.mainClock.advanceTimeByFrame()
            val pick = s.finishBy!!.selected
            if (pick != null) {
                val name = pick.card.title
                val count = rule.onAllNodesWithText(name).fetchSemanticsNodes().size +
                    rule.onAllNodesWithContentDescription(name).fetchSemanticsNodes().size
                assertEquals("Show $name exactly once", 1, count)
            }
        }
        rule.mainClock.advanceTimeBy(600)
        assertTrue("A hold must not read the whole list: $logos", logos.size < 20)
    }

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

    @Test fun seenItFromFinishByReturnsToTheNextTileBeyondTheFeaturedPick() {
        film(1, "First", "First story.")
        film(2, "Second", "Second story.")
        film(3, "Third", "Third story.")
        show()
        press(Key.DirectionDown)
        assertEquals("Second", s.finishBy!!.selected!!.card.title)
        press(Key.Enter)
        repeat(2) { press(Key.DirectionRight) }
        press(Key.Enter)
        press(Key.DirectionRight)
        press(Key.Back)
        assertEquals(DetailAct.SEEN, s.detail!!.acts[s.detail!!.index])
        press(Key.Enter)
        press(Key.DirectionRight)
        press(Key.Enter)
        rule.mainClock.advanceTimeBy(600)
        assertTrue(s.detail == null && s.finishBy == null)
        assertEquals(setOf("title:m2"), s.saidCards)
        assertEquals("t-title:m3", s.focusAt)
    }

    @Test fun ratingADeepMatchRevealsItsNeighbourThenBackRestoresTheShortRow() {
        for (id in 1..16) film(id, "Film $id", "Story")
        show()
        repeat(10) { press(Key.DirectionDown) }
        assertEquals("Film 11", s.finishBy!!.selected!!.card.title)
        press(Key.Enter)
        repeat(2) { press(Key.DirectionRight) }
        press(Key.Enter)
        press(Key.Enter)
        rule.mainClock.advanceTimeBy(600)
        assertEquals(setOf("title:m11"), s.saidCards)
        assertEquals("t-title:m12", s.focusAt)
        press(Key.Back)
        rule.mainClock.advanceTimeBy(600)
        assertEquals("t-title:m1", s.focusAt)
        assertEquals(1, s.rows[1].size)
        assertEquals(HomeState.MAX_CARDS, s.tonight().size)
    }

    @Test fun savedFilmsKeepTheirTimeOfflineAndComeBeforeOtherPicksButAfterContinue() {
        val ctx = RuntimeEnvironment.getApplication()
        s.load(ctx)
        film(1, "First", "Not saved.")
        film(2, "Second", "Save me.")
        show()
        press(Key.DirectionDown)
        press(Key.Enter)
        press(Key.DirectionRight)
        press(Key.Enter)
        press(Key.Back)
        assertEquals("Second", s.finishBy?.selected?.card?.title)
        text("Saved").assertCountEquals(1)
        press(Key.Back)
        val restored = HomeState().apply { load(ctx); apps = s.apps }
        val only = restored.choices().single()
        assertEquals("Second", only.card.title)
        assertTrue(only.fits(0, 23 * 60_000L))
        assertTrue(!only.fits(1, 23 * 60_000L))
        restored.titles = s.titles
        restored.thumbs.putAll(s.thumbs)
        restored.details = s.details
        restored.watching = listOf(Watching.Item("service", "abc", "Harbour", 2, 4, null, "resume",
            Long.MAX_VALUE, "page", 60_000, 600_000, System.currentTimeMillis()))
        assertEquals(listOf("Harbour", "Second", "First"), restored.choices().map { it.card.title })
        restored.notTonight(only.card)
        assertEquals(listOf("Harbour", "First"), restored.choices().map { it.card.title })
        restored.undoTonight()
        assertEquals("Second", restored.choices()[1].card.title)
        restored.hiddenApps = setOf("service")
        assertTrue(restored.choices().isEmpty())
        assertTrue(restored.tonight().none { it.title == "Second" })
    }

    @Test fun aNewEpisodeKeepsItsOwnRuntimeWithoutRevealingPicturesOrPlot() {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        s.watching = listOf(Watching.Item("service", "abc", "Harbour", 2, 4, null, "resume",
            Long.MAX_VALUE, "page", 60_000, 600_000, System.currentTimeMillis()))
        s.shows = mapOf("Harbour" to Shows.Info(42, emptyMap(), null, Shows.Ep(2, 5, today, 27)))
        s.thumbs["t-w-abc"] = picture(android.graphics.Color.GREEN)
        s.details = mapOf("title:t42" to info("title:t42", "Harbour", "A town by the sea."))
        show()
        text("S2 E4").assertCountEquals(1)
        text("A town").assertCountEquals(1)
        press(Key.DirectionDown)
        text("S2 E5").assertCountEquals(1)
        val card = text("S2 E5").fetchSemanticsNodes().single().boundsInRoot
        assertTrue("Episode number belongs on the illustrated card", card.left > 805 && card.right < 1215)
        text("27 min  ·  Ends around").assertCountEquals(1)
        text("A town").assertCountEquals(0)
        text("Drama").assertCountEquals(1)
        assertTrue(thumbnail().green < .9f)
        press(Key.DirectionUp)
        text("A town").assertCountEquals(1)
        assertTrue(thumbnail().green > .9f)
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

    @Test fun missingSeriesInfoKeepsTheEpisodeAndItsTimeWithoutBorrowingOtherTitles() {
        film(1, "Harbour", "A different movie with the same name.", "/movie")
        s.watching = listOf(Watching.Item("service", "abc", "Harbour", 1, 2, null, "resume",
            Long.MAX_VALUE, "page", 60_000, 600_000, System.currentTimeMillis()))
        show()
        rule.mainClock.advanceTimeBy(500)
        text("S1 E2").assertCountEquals(1)
        text("9 min left").assertCountEquals(1)
        text("A different movie").assertCountEquals(0)
        text("Drama").assertCountEquals(0)
        assertTrue(thumbnail().green < .9f)
        // Its neighbour can be warm, but that movie's logo must never appear on this episode.
        assertEquals(listOf("/movie"), logos)
        textOnly("Harbour")
    }
}
