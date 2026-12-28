package com.firesky.launcher

import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Play/Pause on the home screen, and a title's own page, driven with remote presses. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class DetailKeysTest {
    @get:Rule val rule = createComposeRule()

    private val opened = mutableListOf<String>()
    private val trailers = mutableListOf<String>()
    private var canLaunch = true
    private val s = HomeState()
    private val act = object : Actions {
        override fun open(c: Card) {
            s.tryLaunch(c) {
                val launched = s.playback(c).open({ canLaunch }, { canLaunch })
                if (launched) opened += c.key
                launched
            }
        }
        override fun amazonHome() {}
        override fun trailer(c: Card, link: String) {
            s.tryLaunch(c, trailer = true) { trailers += link; true }
        }
        override suspend fun logo(path: String, cachedOnly: Boolean) = if (path == "/l1.png") android.graphics.Bitmap.createBitmap(500, 100, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() else null
    }

    private fun app(pkg: String, label: String) = AppEntry(pkg, label, Intent(), null, null, Color(0xFF808080))

    private fun info(id: Int, trailer: String?, logo: String? = null) = Details.Info(
        Details.key(false, id), "Show $id", "What Show $id is about.", "2025", "TV-14", "2 seasons", listOf("Drama"), 8.2, 900, listOf("Ada Reyes"), "Created by Jo Lind", trailer,
        keywords = listOf("ocean", "storm"), logo = logo,
    )

    @Before fun setUp() {
        s.load(RuntimeEnvironment.getApplication())
        s.apps = listOf(app("com.netflix.ninja", "Netflix"), app(YOUTUBE, "YouTube"))
        s.resume = Resume.Info("com.netflix.ninja", 60_000, 600_000, System.currentTimeMillis())
        s.titles = (1..3).map { Tmdb.Item(it, false, "Show $it", true, "com.netflix.ninja", "/b$it.jpg", 100.0 - it, "https://www.netflix.com/title/$it") }
        s.titles.forEach { s.thumbs["t-${it.key}"] = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
        // The first title has a trailer, the second doesn't, and nothing is known about the third.
        s.details = listOf(info(1, "abc123"), info(2, null)).associateBy { it.key }
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        settle()
    }

    private fun settle(ms: Long = 700) = rule.mainClock.advanceTimeBy(ms)

    private fun press(k: Key) {
        rule.onRoot().performKeyInput { pressKey(k) }
        settle(120)
    }

    /** The row is the paused Netflix, then the three titles. */
    private fun toTitle(n: Int) = repeat(n) { press(Key.DirectionRight) }

    /** With the page up, only its button should describe OK. Home is still drawn behind it. */
    private fun expectPageAction(label: String) {
        val action = rule.onAllNodesWithText(label).fetchSemanticsNodes().single().boundsInRoot
        val screen = rule.onRoot().fetchSemanticsNode().size
        assertTrue("$label isn't on the bottom bar: $action", action.top > screen.height * .75f && action.bottom < screen.height)
    }

    @Test fun saveFromInfoSurvivesRotationAndCanBeUndoneFromMore() {
        toTitle(2)
        press(Key.Enter); settle()
        expectPageAction("Save for later")
        press(Key.DirectionRight)
        press(Key.Enter); settle()
        expectPageAction("Unsave")
        assertTrue(opened.isEmpty())
        press(Key.Back); settle()
        assertEquals("t-title:t2", s.focusAt)

        // Neither the catalogue nor the art cache has the saved title any more.
        s.titles = s.titles.take(1)
        s.thumbs.remove("t-title:t2")
        s.home(); settle()
        assertEquals(listOf("t-resume", "t-title:t1"), s.rows[1].map { it.key })
        toTitle(2); settle()
        assertEquals("t-title:t2", s.focusAt)
        assertEquals("Saved", s.rows[1].last().label)
        press(Key.Enter); settle()
        expectPageAction("Unsave")
        press(Key.DirectionRight)
        press(Key.Enter); settle()
        expectPageAction("Save for later")
        press(Key.Back); settle()
        assertTrue(s.tonight().none { it.title == "Show 2" })
        assertTrue(s.hiddenCards.isEmpty() && s.saidCards.isEmpty() && opened.isEmpty())
    }

    @Test fun saveDoesNotPlayOrLoseThePageWhenATrailerArrives() {
        toTitle(3)
        press(Key.Enter); settle()
        press(Key.DirectionRight)
        s.details += "title:t3" to info(3, "third")
        settle()
        press(Key.Enter); settle()
        expectPageAction("Unsave")
        assertTrue(trailers.isEmpty() && opened.isEmpty())
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t3"), opened)
        val restored = HomeState().apply {
            load(RuntimeEnvironment.getApplication())
            apps = s.apps
        }
        val saved = restored.tonight().single()
        assertEquals("Show 3", saved.title)
        assertEquals("https://www.netflix.com/title/3", restored.playback(saved).link)
        restored.hide(saved, null)
        assertTrue(restored.tonight().isEmpty())
    }

    @Test fun okOnATitleOpensItsPage() {
        toTitle(1)
        assertEquals("t-title:t1", s.current)
        press(Key.DirectionCenter); settle()
        assertEquals("Show 1", s.detail!!.info.title)
        assertEquals(listOf(DetailAct.PLAY, DetailAct.TRAILER, DetailAct.SAVE, DetailAct.SEEN), s.detail!!.acts)
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("What Show 1 is about.").assertCountEquals(1)
        // This link is to the title, so we can say where it opens but can't promise playback.
        expectPageAction("View on Netflix")
        assertFalse(s.plain)
        // All four buttons fit across the screen, the last included.
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        val last = rule.onAllNodesWithText("Seen it").fetchSemanticsNodes().single().boundsInRoot
        assertTrue("Seen it ends at ${last.right} of $screen", last.right <= screen)
    }

    /** The title's own lettering takes the place of its name on the page, where TMDB has one that reads. */
    @Test fun aTitleWithLetteringShowsItInPlaceOfItsName() {
        s.details = listOf(info(1, "abc123", "/l1.png"), info(2, null, "/dark.png")).associateBy { it.key }
        settle()
        toTitle(1)
        press(Key.DirectionCenter); settle(1200)
        // The lettering, where the name was: as tall as the name in type. The card's picture is the other.
        val logo = rule.onAllNodesWithContentDescription("Show 1").fetchSemanticsNodes().map { it.boundsInRoot }.single { it.top < 400f }
        assertEquals(116f, logo.height, 1f)
        assertEquals(72f, logo.left, 1f)
        // Up there, only the home screen behind still has the name in type.
        fun named(t: String) = rule.onAllNodesWithText(t).fetchSemanticsNodes().count { it.boundsInRoot.top < 400f }
        assertEquals(1, named("Show 1"))
        press(Key.Back); settle()
        // Lettering that can't be read keeps the name.
        press(Key.DirectionRight)
        press(Key.DirectionCenter); settle(1200)
        assertTrue(rule.onAllNodesWithContentDescription("Show 2").fetchSemanticsNodes().none { it.boundsInRoot.top < 400f })
        assertEquals(2, named("Show 2"))
    }

    @Test fun backClosesThePageAndLeavesYouOnTheCard() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.Back); settle()
        assertNull(s.detail)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t1"), opened)
    }

    @Test fun playAnywhereElseCarriesOnWithWhatYouWereWatching() {
        press(Key.DirectionDown)
        press(Key.MediaPlayPause)
        assertNull(s.detail)
        assertEquals(listOf("t-resume"), opened)
    }

    @Test fun theSelectedTitleAndItsPageFollowTheCurrentNetflixLink() {
        val pkg = "com.netflix.ninja"
        fun episode(link: String?, until: Long, page: String?) = Watching.Item(
            pkg, "ep", "Show 2", 1, 4, null, link, until, page, 600_000, 1_800_000, System.currentTimeMillis(),
        )
        val page = "https://www.netflix.com/title/2"
        val link = "https://www.netflix.com/deeplink?episode=4"
        s.shows = mapOf("Show 2" to Shows.Info(2, emptyMap(), null, null))
        s.watching = listOf(episode(link, Long.MAX_VALUE, page))
        settle()
        assertEquals("t-w-ep", s.focusAt)
        rule.onAllNodesWithText("Resume on Netflix").assertCountEquals(1)
        press(Key.DirectionCenter); settle()
        assertEquals("Show 2", s.detail?.info?.title)
        expectPageAction("Resume on Netflix")
        s.watching = listOf(episode(link, 1L, page))
        settle()
        expectPageAction("View on Netflix")
        s.watching = listOf(episode(null, 0L, null))
        settle()
        expectPageAction("Open Netflix")
        press(Key.Back); settle()
        assertEquals("t-w-ep", s.focusAt)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-ep"), opened)
    }

    @Test fun theAppAloneNeverPromisesPlayback() {
        rule.onAllNodesWithText("Open Netflix").assertCountEquals(1)
        s.titles = listOf(Tmdb.Item(1, false, "Show 1", true, "com.netflix.ninja", "/b1.jpg", 99.0, null))
        settle()
        toTitle(1)
        press(Key.DirectionCenter); settle()
        expectPageAction("Open Netflix")
    }

    @Test fun theLinkCanExpireWhileTheTitlePageStaysOpen() {
        s.shows = mapOf("Show 2" to Shows.Info(2, emptyMap(), null, null))
        val now = System.currentTimeMillis()
        s.watching = listOf(Watching.Item("com.netflix.ninja", "ep", "Show 2", 1, 4, null,
            "https://www.netflix.com/deeplink?episode=4", now + 10_000L, "https://www.netflix.com/title/2",
            600_000, 1_800_000, now))
        settle()
        press(Key.DirectionCenter); settle()
        expectPageAction("Resume on Netflix")
        settle(11_000)
        expectPageAction("View on Netflix")
        assertEquals("t-w-ep", s.detail?.card?.key)
    }

    @Test fun movingWhilePlayIsDownCannotLaunchTheNextTitle() {
        toTitle(1)
        rule.onRoot().performKeyInput {
            keyDown(Key.MediaPlayPause)
            pressKey(Key.DirectionRight)
            keyUp(Key.MediaPlayPause)
        }
        settle()
        assertTrue(opened.isEmpty())
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t2"), opened)
    }

    @Test fun playBeforeDetailsArriveOpensTheHighlightedTitle() {
        toTitle(3)
        assertEquals("t-title:t3", s.current)
        press(Key.MediaPlayPause)
        assertNull(s.detail)
        assertEquals(listOf("t-title:t3"), opened)
    }

    @Test fun playOnASuggestionWithOnlyAnAppNeverLaunchesAnotherProvider() {
        s.apps = s.apps + app("com.amazon.firebat", "Prime Video")
        s.titles = listOf(Tmdb.Item(3, false, "Show 3", true, "com.amazon.firebat", "/b3.jpg", 99.0, null))
        settle()
        toTitle(1); settle()
        rule.onAllNodesWithText("Open Prime Video").assertCountEquals(1)
        press(Key.MediaPlay)
        assertEquals(listOf("t-title:t3"), opened)
    }

    @Test fun aFailedLaunchLeavesThePageAndButtonReadyForRetry() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionRight)
        val page = s.detail!!
        canLaunch = false
        press(Key.MediaPlayPause); settle()
        assertEquals(page, s.detail)
        assertFalse(s.launchPending)
        assertEquals("Couldn't open Show 1", s.toast)
        assertTrue(opened.isEmpty())
        canLaunch = true
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t1"), opened)
        assertNull(s.toast)
        assertNull(s.detail)
    }

    @Test fun playWhileATrailerOpensDoesntAlsoLaunchTheShow() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.MediaPlayPause)
        assertEquals(1, trailers.size)
        assertTrue(opened.isEmpty())
        assertEquals(1, s.detail?.index)
    }

    @Test fun playOnACardGoesStraightInEvenWithDetails() {
        toTitle(1)
        press(Key.MediaPlayPause)
        assertNull(s.detail)
        assertEquals(listOf("t-title:t1"), opened)
    }

    @Test fun okOnThePagePlaysAndThePageCloses() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionCenter)
        assertEquals(listOf("t-title:t1"), opened)
        assertNull(s.detail)
    }

    @Test fun playOnThePagePlaysWhicheverButtonIsPicked() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionRight)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t1"), opened)
        assertTrue(trailers.isEmpty())
    }

    @Test fun theTrailerOpensAndThePageStaysForWhenYouComeBack() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionRight)
        assertEquals(1, s.detail!!.index)
        press(Key.DirectionCenter)
        assertEquals(listOf("https://www.youtube.com/watch?v=abc123"), trailers)
        assertNotNull(s.detail)
        assertTrue(opened.isEmpty())
    }

    @Test fun theButtonsStopAtTheirEnds() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        press(Key.DirectionLeft)
        assertEquals(0, s.detail!!.index)
        repeat(7) { press(Key.DirectionRight) }
        assertEquals(3, s.detail!!.index)
        // The arrows are the page's while it's open: the card under it hasn't changed.
        assertEquals("t-title:t1", s.current)
    }

    @Test fun aTitleWithNoTrailerHasNoTrailerButton() {
        toTitle(2)
        press(Key.DirectionCenter); settle()
        assertEquals(listOf(DetailAct.PLAY, DetailAct.SAVE, DetailAct.SEEN), s.detail!!.acts)
        rule.onAllNodesWithText("Trailer").assertCountEquals(0)
    }

    @Test fun withoutYouTubeTheresNoTrailerButtonEither() {
        s.apps = s.apps.filter { it.pkg != YOUTUBE }
        settle()
        toTitle(1)
        press(Key.DirectionCenter); settle()
        assertEquals(listOf(DetailAct.PLAY, DetailAct.SAVE, DetailAct.SEEN), s.detail!!.acts)
    }

    private fun selectSeen() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        repeat(3) { press(Key.DirectionRight) }
        val page = s.detail!!
        assertEquals(DetailAct.SEEN, page.acts[page.index])
    }

    private fun expectQuestion() {
        assertEquals(listOf(DetailAct.LIKED, DetailAct.DISLIKED), s.detail!!.acts)
        expectPageAction("Liked it")
        expectPageAction("Didn't like it")
        rule.onAllNodesWithText("Save for later").assertCountEquals(0)
        assertTrue(s.saidCards.isEmpty() && s.hiddenCards.isEmpty() && opened.isEmpty())
    }

    @Test fun backFromTheQuestionKeepsSeenItSelectedAndPlayStillWorks() {
        selectSeen()
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        expectQuestion()
        assertEquals(1, s.detail!!.index)
        press(Key.Back)
        val page = s.detail!!
        assertEquals(DetailAct.SEEN, page.acts[page.index])
        assertTrue(s.saidCards.isEmpty())
        press(Key.Enter)
        expectQuestion()
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t1"), opened)
        assertTrue(s.saidCards.isEmpty())
    }

    @Test fun dislikeRemovesTheSaveAndMovesToTheNextTile() {
        selectSeen()
        press(Key.DirectionLeft)
        press(Key.Enter)
        assertTrue("title:t1" in s.saved)
        press(Key.DirectionRight)
        press(Key.Enter)
        press(Key.DirectionRight)
        press(Key.Enter); settle()
        assertNull(s.detail)
        assertEquals(setOf("title:t1"), s.saidCards)
        assertTrue(s.saved.isEmpty() && s.hiddenCards.isEmpty())
        assertEquals("Noted: Show 1 wasn't for you", s.toast)
        assertEquals("t-title:t2", s.focusAt)
    }

    @Test fun heldOkCannotAnswerTheQuestionItOpensOrRateByRepeating() {
        selectSeen()
        repeat(2) {
            rule.onRoot().performKeyInput {
                keyDown(Key.DirectionCenter)
                advanceEventTime(800)
                keyUp(Key.DirectionCenter)
            }
            settle()
            expectQuestion()
        }
        press(Key.Back)
        press(Key.Back); settle()
        assertNull(s.detail)
        assertEquals("t-title:t1", s.focusAt)
    }

    @Test fun aDoubleOkQueuedBeforeTheQuestionAppearsDoesNotRate() {
        selectSeen()
        rule.onRoot().performKeyInput {
            pressKey(Key.Enter)
            pressKey(Key.Enter)
        }
        settle()
        expectQuestion()
        press(Key.Enter); settle()
        assertEquals(setOf("title:t1"), s.saidCards)
        assertEquals("t-title:t2", s.focusAt)
    }

    /** A busy TV can take a few frames to redraw after Right. OK pressed in that time was meant for the answer
     * it moved to: the question was already up, and only its highlight moved. */
    @Test fun movingToTheOtherAnswerDoesNotIgnoreAQuickOk() {
        selectSeen()
        press(Key.Enter); settle()
        expectQuestion()
        val moved = s.detail!!.at(1)
        val now = android.os.SystemClock.uptimeMillis()
        fun ok(at: Long, action: Int) = androidx.compose.ui.input.key.KeyEvent(
            android.view.KeyEvent(now, at, action, android.view.KeyEvent.KEYCODE_DPAD_CENTER, 0))
        assertFalse(moved.answer(ok(now, android.view.KeyEvent.ACTION_DOWN)))
        moved.shown() // The redraw, while OK is still down.
        assertTrue(moved.answer(ok(now + 60, android.view.KeyEvent.ACTION_UP)))
    }

    @Test fun aTrailerComingInWhileAnsweringKeepsTheQuestionAndSelection() {
        toTitle(3)
        press(Key.Enter)
        repeat(2) { press(Key.DirectionRight) }
        press(Key.Enter)
        press(Key.DirectionRight)
        s.details += "title:t3" to info(3, "third")
        settle()
        expectQuestion()
        assertEquals(1, s.detail!!.index)
        press(Key.Back)
        assertEquals(3, s.detail!!.index)
        assertEquals(DetailAct.SEEN, s.detail!!.acts.last())
    }

    @Test fun theOptionsMenuKeepsOnlyTheExtraActions() {
        toTitle(1)
        press(Key.Menu); settle()
        assertEquals(listOf(MenuAct.FINISH_BY, MenuAct.NOT_TONIGHT, MenuAct.NOT_INTERESTED), s.menu!!.items)
        press(Key.Back)
        assertEquals("t-title:t1", s.current)
        assertTrue(opened.isEmpty())
    }

    @Test fun homeShowsRemoteSymbolsWithSpokenNamesAndHidesThemOnThePage() {
        toTitle(1); settle()
        listOf("OK", "Info", "View on Netflix", "Options").forEach {
            rule.onAllNodesWithText(it).assertCountEquals(1)
        }
        val icons = listOf("Play/Pause", "Menu")
        icons.forEach {
            rule.onAllNodesWithText(it).assertCountEquals(0)
            rule.onAllNodesWithContentDescription(it).assertCountEquals(1)
        }
        press(Key.Enter); settle()
        icons.forEach { rule.onAllNodesWithContentDescription(it).assertCountEquals(0) }
        rule.onAllNodesWithText("Info").assertCountEquals(0)
        rule.onAllNodesWithText("Options").assertCountEquals(0)
        assertTrue(opened.isEmpty())
    }

    @Test fun okBeforeDetailsArriveNeverLaunchesAndTheSelectionSurvivesATrailerArriving() {
        toTitle(3)
        press(Key.DirectionCenter); settle()
        assertTrue(opened.isEmpty())
        assertEquals("Show 3", s.detail?.info?.title)
        expectPageAction("View on Netflix")
        repeat(2) { press(Key.DirectionRight) }
        s.details = s.details + ("title:t3" to info(3, "third"))
        settle()
        rule.onAllNodesWithText("What Show 3 is about.").assertCountEquals(1)
        val page = s.detail!!
        assertEquals(DetailAct.SEEN, page.acts[page.index])
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t3"), opened)
    }

    @Test fun homeClosesThePage() {
        toTitle(1)
        press(Key.DirectionCenter); settle()
        s.home()
        assertNull(s.detail)
    }

    @Test fun onlyAnIdentifiedSeriesHasAShowMetadataKey() {
        val card = Card("w-1", Kind.RESUME, "com.netflix.ninja", "Continue", "Show 2", "S1 E2", Color.Red)
        assertNull(s.detailKey(card))
        assertEquals("title:t1", s.detailKey(Card("t-title:t1", Kind.TITLE, "com.netflix.ninja", "New", "Show 1", "", Color.Red)))
        assertEquals("title:t44", s.detailKey(Card("t-new-44", Kind.TITLE, "com.netflix.ninja", "New episode", "Show 44", "", Color.Red)))
    }
}
