package com.firesky.launcher

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

/** Drives the real home screen with remote presses, on the Mac, so nothing needs the TV. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class HomeScreenTest {
    @get:Rule val rule = createComposeRule()

    private val opened = mutableListOf<String>()
    private var amazon = 0
    private val s = HomeState()
    private val act = object : Actions {
        override fun open(c: Card) {
            when (c.kind) {
                Kind.ALL -> s.allApps = true
                else -> s.tryLaunch(c) { opened += c.key; true }
            }
        }
        override fun amazonHome() { amazon++ }
        override fun changed(key: String) { this@HomeScreenTest.changed += key }
    }
    private val changed = mutableListOf<String>()

    private fun app(pkg: String, label: String, hue: Long) = AppEntry(pkg, label, Intent(), null, null, Color(hue))

    @Before fun setUp() {
        s.load(RuntimeEnvironment.getApplication())
        s.apps = listOf(
            app("com.netflix.ninja", "Netflix", 0xFFB0101B),
            app("com.amazon.firebat", "Prime Video", 0xFF0A8FD0),
            app("com.hulu.plus", "Hulu", 0xFF14B86A),
        )
        s.resume = Resume.Info("com.netflix.ninja", 60_000, 600_000, System.currentTimeMillis())
        s.wx = Weather.parse(javaClass.classLoader!!.getResourceAsStream("open-meteo.json")!!.bufferedReader().readText())
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, act) }
        settle()
    }

    private fun settle(ms: Long = 700) = rule.mainClock.advanceTimeBy(ms)

    private fun press(k: Key) {
        rule.onRoot().performKeyInput { pressKey(k) }
        settle(120)
    }

    private fun hold(k: Key) {
        rule.onRoot().performKeyInput { keyDown(k) }
        settle(640)
        rule.onRoot().performKeyInput { keyUp(k) }
        settle(120)
    }

    @Test fun firstCardHasFocusAndOkOpensIt() {
        press(Key.DirectionCenter)
        assertEquals(listOf("t-resume"), opened)
    }

    @Test fun aSecondOkWhileTheAppOpensIsIgnored() {
        press(Key.DirectionCenter)
        press(Key.DirectionCenter)
        assertEquals(1, opened.size)
    }

    @Test fun playWhileAnAppOpensDoesntLaunchItAgain() {
        press(Key.DirectionCenter)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-resume"), opened)
    }

    @Test fun aQuickReturnFromAnAppAllowsAnImmediateNewChoice() {
        press(Key.DirectionCenter)
        rule.runOnIdle { s.back() }
        settle(120)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(listOf("t-resume", "a-com.netflix.ninja"), opened)
    }

    @Test fun returningToTheFirstEpisodeKeepsItSelectedWhenAnotherCardArrives() {
        val at = s.resume!!.savedAt
        fun episode(minutes: Int) = Watching.Item("com.netflix.ninja", "ep", "Last Light", 2, 4,
            null, "https://example.org/show", Long.MAX_VALUE, null, minutes * 60_000L, 45 * 60_000L, at)
        s.watching = listOf(episode(10))
        settle()
        assertEquals("t-w-ep", s.focusAt)
        press(Key.MediaPlayPause)
        rule.runOnIdle {
            s.back()
            s.watching = listOf(episode(25), Watching.Item("com.amazon.firebat", "newer", "Another show",
                1, 1, null, null, 0, null, 60_000, 600_000, at + 1))
            s.resume = Resume.Info("com.amazon.firebat", 180_000, 800_000, at + 1)
        }
        settle()
        assertEquals("t-w-newer", s.first())
        assertEquals("t-w-ep", s.focusAt)
        rule.onAllNodesWithText("S2 E4 · 20 min left", substring = true).assertCountEquals(1)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-ep", "t-w-ep"), opened)
        rule.runOnIdle { s.home() }
        settle()
        assertEquals("t-w-newer", s.focusAt)
    }

    @Test fun theProviderActionDescribesTheSelectedVideoAndNewKeepsItsCategory() {
        rule.onAllNodesWithText("RESUME").assertCountEquals(0)
        rule.onAllNodesWithText("Open Netflix").assertCountEquals(1)
        s.watching = listOf(Watching.Item("com.netflix.ninja", "ep", "Last Light", 2, 4,
            null, "https://example.org/show", Long.MAX_VALUE, null, 600_000L, 2_700_000L, s.resume!!.savedAt))
        suggestions()
        rule.onAllNodesWithText("CONTINUE").assertCountEquals(0)
        rule.onAllNodesWithText("Resume on Netflix").assertCountEquals(1)
        press(Key.DirectionRight); settle()
        rule.onAllNodesWithText("NEW").assertCountEquals(1)
    }

    @Test fun theAppCardGivesFocusToItsNamedEpisodeWhenProgressArrives() {
        val at = s.resume!!.savedAt
        press(Key.DirectionCenter)
        rule.runOnIdle {
            s.watching = listOf(Watching.Item("com.netflix.ninja", "ep", "Last Light", 2, 4,
                null, null, 0L, null, 600_000L, 2_700_000L, at))
            // The generic resume key now belongs to another app.
            s.resume = Resume.Info("com.amazon.firebat", 120_000L, 900_000L, at + 1)
            s.back()
        }
        settle()
        assertEquals("t-w-ep", s.focusAt)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-resume", "t-w-ep"), opened)
    }

    @Test fun aSuggestionBecomingContinueKeepsTheSameShowSelected() {
        val at = s.resume!!.savedAt
        s.resume = Resume.Info("com.amazon.firebat", 120_000L, 900_000L, at + 1)
        suggestions()
        press(Key.DirectionRight)
        assertEquals("t-title:t1", s.focusAt)
        press(Key.MediaPlayPause)
        rule.runOnIdle {
            s.shows = mapOf("Show 1" to Shows.Info(1, emptyMap(), null, null))
            s.watching = listOf(Watching.Item("com.netflix.ninja", "ep", "Show 1", 1, 1,
                null, null, 0L, null, 600_000L, 2_700_000L, at))
            s.back()
        }
        settle()
        assertEquals("t-w-ep", s.focusAt)
        rule.onAllNodesWithText("S1 E1 · 35 min left", substring = true).assertCountEquals(1)
        press(Key.DirectionDown)
        val app = s.focusAt
        suggestions(1)
        assertEquals(app, s.focusAt)
    }

    @Test fun aFinishedEpisodeLeavesFocusOnTheNextCard() {
        suggestions()
        press(Key.DirectionCenter)
        rule.runOnIdle {
            s.resume = null
            s.back()
        }
        settle()
        assertEquals("t-title:t1", s.focusAt)
    }

    @Test fun queuedPressesAreUnsafeWhenAnAppOrKodiFilmChangedInPlace() {
        val at = s.resume!!.savedAt
        val netflix = s.shape("t-resume")
        s.resume = Resume.Info("com.amazon.firebat", 60_000, 600_000, at)
        assertNotEquals(netflix, s.shape("t-resume"))
        s.apps = s.apps + app(Kodi.PKG, "Kodi", 0xFF176CA5)
        s.kodi = Kodi.Item("Last Light", "first.mkv", 600.0, 4800.0, at + 1)
        val film = s.shape("t-kodi")
        s.kodi = Kodi.Item("Last Light", "first.mkv", 900.0, 4800.0, at + 2)
        assertEquals(film, s.shape("t-kodi"))
        s.kodi = Kodi.Item("Below Zero", "second.mkv", 600.0, 4800.0, at + 3)
        assertNotEquals(film, s.shape("t-kodi"))
    }

    @Test fun okWorksAgainOnceTheAppHasHadTimeToOpen() {
        press(Key.DirectionCenter)
        s.openingUntil = 0
        press(Key.DirectionCenter)
        assertEquals(2, opened.size)
    }

    @Test fun menuButtonOpensTheSelectedTilesOptions() {
        press(Key.Menu); settle()
        assertEquals(listOf(MenuAct.HIDE_CARD), s.menu!!.items)
        assertFalse(s.panel)
        press(Key.Menu); settle()
        assertNull(s.menu)
        press(Key.DirectionDown); press(Key.Menu); settle()
        assertEquals(listOf(MenuAct.MOVE, MenuAct.HIDE), s.menu!!.items)
        press(Key.Back)
        assertTrue(opened.isEmpty())
    }

    private fun panelWith(vararg rain: Double) {
        val w = s.wx!!
        val hours = w.hours.map { Weather.Hour(it.hour, it.temp, 3, 0) }
        val next = Weather.next(false, 3, rain.toList(), hours)
        s.wx = Weather.Wx(w.temp, w.feels, w.wind, 3, w.isDay, next, rain.toList(), hours, w.days, w.sun)
        s.panel = true
        settle()
    }

    @Test fun noRainChartWhenItsDry() {
        panelWith(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)
        rule.onAllNodesWithText("Dry for the next 12 hours".uppercase()).assertCountEquals(1)
        rule.onAllNodesWithText("1 h").assertCountEquals(0)
    }

    @Test fun rainChartWhenRainIsComing() {
        panelWith(0.0, 0.0, 0.3, 0.8, 0.2, 0.0, 0.0, 0.0)
        rule.onAllNodesWithText("Rain in 30 min".uppercase()).assertCountEquals(1)
        rule.onAllNodesWithText("1 h").assertCountEquals(1)
        // The chip on the home screen says exactly what the panel says.
        rule.onAllNodesWithText("Rain in 30 min").assertCountEquals(1)
    }

    @Test fun weatherOpensFromTheChip() {
        press(Key.DirectionUp)
        press(Key.DirectionCenter); settle()
        assertTrue(s.panel)
    }

    @Test fun holdingOkOpensTheMenuAndItsReleasePicksNothing() {
        press(Key.DirectionDown)
        hold(Key.DirectionCenter)
        assertNotNull(s.menu)
        assertTrue(opened.isEmpty())
        assertEquals(listOf(MenuAct.MOVE, MenuAct.HIDE), s.menu!!.items)
        press(Key.Back)
        assertNull(s.menu)
    }

    @Test fun moveShiftsTheDockAndKeepsIt() {
        press(Key.DirectionDown)
        val first = s.dock().first().dockId
        hold(Key.DirectionCenter)
        press(Key.DirectionCenter)
        assertEquals(first, s.moving)
        rule.onAllNodesWithText("Left or Right to move · OK to finish").assertCountEquals(1)
        press(Key.DirectionRight)
        assertEquals(first, s.dock()[1].dockId)
        press(Key.DirectionCenter)
        assertNull(s.moving)
        rule.onAllNodesWithText("Left or Right to move · OK to finish").assertCountEquals(0)
        val again = HomeState().apply { load(RuntimeEnvironment.getApplication()); apps = s.apps }
        assertEquals(first, again.dock()[1].dockId)
    }

    @Test fun hideMovesATileOutOfTheDockAndResetBringsItBack() {
        press(Key.DirectionDown)
        val first = s.dock().first()
        hold(Key.DirectionCenter)
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        settle()
        assertFalse(s.dock().any { it.key == first.key })
        s.resetDock()
        settle()
        assertTrue(s.dock().any { it.key == first.key })
    }

    @Test fun settingsTileOffersAmazonHome() {
        val c = s.dock().first { it.dockId == "settings" }
        s.openMenu(c)
        assertTrue(MenuAct.AMAZON in s.menu!!.items)
        assertFalse(MenuAct.HIDE in s.menu!!.items)
    }

    @Test fun cardsCanBeHidden() {
        hold(Key.DirectionCenter)
        assertEquals(listOf(MenuAct.HIDE_CARD), s.menu!!.items)
        press(Key.DirectionCenter)
        settle()
        assertTrue(s.tonight().none { it.key == "t-resume" })
    }

    private fun suggestions(count: Int = 10) {
        s.titles = (1..count).map { Tmdb.Item(it, false, "Show $it", true, "com.netflix.ninja", "/b$it.jpg", 100.0 - it, null) }
        s.titles.forEach { s.thumbs["t-${it.key}"] = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
        settle()
    }

    private fun chooseOption(label: String) {
        press(Key.Menu)
        val i = s.menu!!.items.indexOfFirst { it.label == label }
        assertTrue("Missing option $label", i >= 0)
        repeat(i) { press(Key.DirectionDown) }
        press(Key.DirectionCenter)
        settle()
    }

    private fun episodes() {
        s.resume = null
        s.watching = listOf("First", "Second").mapIndexed { i, name ->
            Watching.Item(s.apps[i].pkg, name, name, 2, 4, null, "watch", Long.MAX_VALUE,
                "page", 60_000L, 1_260_000L, 20L - i)
        }
        settle()
    }

    @Test fun finishByLetsYouCycleWithoutMovingHomeAndBackRestoresTheOpener() {
        episodes()
        press(Key.DirectionRight)
        chooseOption("Finish by…")
        assertFalse(s.plain)
        rule.onAllNodesWithText("Sky at ", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("Ends around", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("min to spare", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("Resume on Netflix", substring = true).assertCountEquals(1)
        press(Key.DirectionDown)
        rule.onAllNodesWithText("Resume on Prime Video", substring = true).assertCountEquals(1)
        press(Key.Back)
        assertTrue(s.plain)
        assertEquals("t-w-Second", s.focusAt)
        assertTrue(opened.isEmpty())
    }

    @Test fun finishByInfoReturnsToTheSameChoiceAndCanPlayIt() {
        episodes()
        chooseOption("Finish by…")
        press(Key.DirectionDown)
        rule.onAllNodesWithText("Info", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("Play/Pause", substring = true).assertCountEquals(0)
        rule.onAllNodesWithContentDescription("Play/Pause").assertCountEquals(1)
        press(Key.DirectionCenter); settle()
        assertTrue(opened.isEmpty())
        assertEquals("t-w-Second", s.detail?.card?.key)
        rule.onAllNodesWithText("S2 E4", substring = true).assertCountEquals(1)
        press(Key.Back); settle()
        assertNull(s.detail)
        assertEquals("t-w-Second", s.finishBy?.selected?.card?.key)
        press(Key.DirectionCenter); press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-Second"), opened)
        assertTrue(s.plain)
    }

    @Test fun finishByUpWrapsAndChangingTheTimeKeepsTheChosenTitleThroughInfo() {
        episodes()
        chooseOption("Finish by…")
        rule.onAllNodesWithText("1 of 2", substring = true).assertCountEquals(1)
        press(Key.DirectionUp)
        assertEquals("t-w-Second", s.finishBy?.selected?.card?.key)
        press(Key.DirectionRight)
        rule.onAllNodesWithText("2 of 2", substring = true).assertCountEquals(1)
        rule.onAllNodesWithContentDescription("Up for previous, down for next", substring = true).assertCountEquals(1)
        val deadline = s.finishBy!!.deadline
        press(Key.DirectionCenter); settle()
        assertEquals("t-w-Second", s.detail?.card?.key)
        press(Key.Back); settle()
        assertEquals(deadline, s.finishBy?.deadline)
        rule.onAllNodesWithText("2 of 2", substring = true).assertCountEquals(1)
        press(Key.DirectionDown)
        assertEquals("t-w-First", s.finishBy?.selected?.card?.key)
        assertTrue(opened.isEmpty())
    }

    @Test fun browsingInEitherDirectionCancelsAPendingPlayPress() {
        episodes()
        chooseOption("Finish by…")
        for (direction in listOf(Key.DirectionDown, Key.DirectionUp)) {
            rule.onRoot().performKeyInput {
                keyDown(Key.MediaPlayPause)
                pressKey(direction)
                keyUp(Key.MediaPlayPause)
            }
            settle()
            assertTrue(opened.isEmpty())
        }
        assertEquals("t-w-First", s.finishBy?.selected?.card?.key)
    }

    @Test fun playInFinishByInfoRechecksTheSelectionBeforeOpening() {
        episodes()
        chooseOption("Finish by…")
        press(Key.DirectionCenter)
        assertNotNull(s.detail)
        s.watching = s.watching.drop(1)
        settle()
        press(Key.MediaPlayPause)
        assertNull(s.detail)
        assertTrue(opened.isEmpty())
        assertEquals("t-w-Second", s.finishBy?.selected?.card?.key)
        press(Key.MediaPlay)
        assertEquals(listOf("t-w-Second"), opened)
    }

    @Test fun finishByLaunchesOnlyTheChosenTitleAndLeavesNoChooserBehind() {
        episodes()
        chooseOption("Finish by…")
        press(Key.DirectionRight)
        press(Key.DirectionDown)
        press(Key.MediaPlayPause)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-Second"), opened)
        assertTrue(s.plain)
        s.back()
        settle()
        assertEquals("t-w-Second", s.focusAt)
    }

    @Test fun aReplacementCannotInheritTheOkPressInFinishBy() {
        episodes()
        chooseOption("Finish by…")
        s.watching = s.watching.drop(1)
        settle()
        press(Key.DirectionCenter)
        assertTrue(opened.isEmpty())
        assertNull(s.detail)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-Second"), opened)
    }

    @Test fun notTonightReplacesThePickWithoutLearningAndBackUndoesIt() {
        suggestions(3)
        press(Key.DirectionRight)
        val first = s.focusAt
        var learns = 0
        s.relearn = { learns++ }
        chooseOption("Not tonight")
        assertEquals("t-title:t2", s.focusAt)
        assertEquals(2, s.tonight().count { it.kind == Kind.TITLE })
        assertTrue(s.saidCards.isEmpty() && s.hiddenCards.isEmpty())
        assertEquals(0, learns)
        press(Key.Back)
        settle()
        assertEquals(first, s.focusAt)
        assertEquals(3, s.tonight().count { it.kind == Kind.TITLE })
    }

    /** Services take turns in the row, so the card after the pick can fold away behind More
     * while the same service's next title takes the pick's place. */
    private fun removingThePickKeepsTheRowShort(remove: () -> Unit) {
        s.titles = listOf(
            Tmdb.Item(1, false, "Show 1", true, "com.netflix.ninja", "/b1.jpg", 99.0, null),
            Tmdb.Item(3, false, "Show 3", true, "com.netflix.ninja", "/b3.jpg", 97.0, null),
            Tmdb.Item(2, false, "Show 2", true, "com.hulu.plus", "/b2.jpg", 98.0, null),
        )
        s.titles.forEach { s.thumbs["t-${it.key}"] = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap() }
        settle()
        press(Key.DirectionRight)
        assertEquals("t-title:t1", s.focusAt)
        assertEquals(listOf("t-title:t1", "t-title:t2", "t-title:t3"), s.tonight().drop(1).map { it.key })
        val short = s.rows[1].size
        remove()
        settle()
        assertEquals("t-title:t3", s.rows[1].last().key)
        assertEquals("t-title:t3", s.focusAt)
        assertEquals(short, s.rows[1].size)
        assertFalse(s.browsing)
    }

    @Test fun notTonightSelectsThePickThatTakesItsPlaceEvenFromAnotherService() =
        removingThePickKeepsTheRowShort { chooseOption("Not tonight") }

    @Test fun notInterestedSelectsThePickThatTakesItsPlace() =
        removingThePickKeepsTheRowShort { chooseOption("Not interested") }

    @Test fun hiddenOnAPhoneThePickThatTakesItsPlaceIsSelected() = removingThePickKeepsTheRowShort {
        s.fromPhone { s.setHidden("title:t1", "Show 1", true) }
        settle()
    }

    @Test fun aChangeOnAPhoneLeavesTheSelectionAloneOtherwise() {
        s.resume = null
        suggestions()
        press(Key.DirectionDown)
        val on = s.focusAt
        assertEquals(s.dock().first().key, on)
        s.fromPhone { s.setHidden("title:t1", "Show 1", true) }
        settle()
        assertEquals(on, s.focusAt)
        press(Key.DirectionUp)
        assertEquals("t-title:t2", s.focusAt)
        s.fromPhone { s.setHidden("title:t1", "Show 1", false) }
        settle()
        assertTrue(s.tonight().any { it.key == "t-title:t1" })
        assertTrue(s.focusAt!!.startsWith("t-title:"))
    }

    @Test fun seenItSelectsThePickThatTakesItsPlace() = removingThePickKeepsTheRowShort {
        s.details = mapOf("title:t1" to Details.Info("title:t1", "Show 1", "", "", "", "",
            emptyList(), 0.0, 0, emptyList(), "", null, minutes = 20))
        settle()
        press(Key.DirectionCenter)
        repeat(2) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        assertTrue(s.detail!!.asking)
        press(Key.DirectionCenter)
        assertEquals(setOf("title:t1"), s.saidCards)
    }

    @Test fun finishByWillNotPromiseAWholeSeasonFitsUsingItsAverage() {
        s.resume = null
        suggestions(1)
        s.details = mapOf("title:t1" to Details.Info("title:t1", "Show 1", "", "", "", "",
            emptyList(), 0.0, 0, emptyList(), "", null, minutes = 20))
        settle()
        chooseOption("Finish by…")
        rule.onAllNodesWithText("No known running times").assertCountEquals(1)
        press(Key.DirectionCenter)
        assertTrue(opened.isEmpty())
    }

    @Test fun tooShortAWindowOffersALaterTimeBeforeItCanLaunch() {
        s.resume = null
        s.apps = s.apps + app(Kodi.PKG, "Kodi", 0xFF5050BB)
        s.kodi = Kodi.Item("Film", "file:///film", 0.0, 70 * 60.0, 100L)
        settle()
        chooseOption("Finish by…")
        rule.onAllNodesWithText("No match by ", substring = true).assertCountEquals(1)
        press(Key.MediaPlayPause)
        rule.onAllNodesWithText("No match by ", substring = true).assertCountEquals(1)
        press(Key.DirectionCenter)
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("Play on Kodi", substring = true).assertCountEquals(1)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-kodi"), opened)
    }

    @Test fun aFreshEpisodeNeedsItsOwnRuntime() {
        episodes()
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        s.watching = s.watching.take(1)
        s.shows = mapOf("First" to Shows.Info(123, mapOf(2 to listOf(10, 10, 10, 10, 31)), null, Shows.Ep(2, 5, today)))
        settle()
        chooseOption("Finish by…")
        press(Key.DirectionDown)
        rule.onAllNodesWithText("31 min", substring = true).assertCountEquals(1)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-new-123"), opened)
    }

    @Test fun notTonightSurvivesARestartUntilTheNextViewingDay() {
        suggestions(3)
        press(Key.DirectionRight)
        chooseOption("Not tonight")
        settle(6000)
        press(Key.Back)
        val restored = HomeState().apply {
            load(RuntimeEnvironment.getApplication())
            apps = s.apps; titles = s.titles; thumbs.putAll(s.thumbs)
        }
        assertEquals("t-title:t2", restored.tonight().first().key)
        try {
            Passed.trial(1)
            assertEquals("t-title:t1", restored.tonight().first().key)
        } finally { Passed.trial(null) }
    }

    @Test fun pressingOkAcrossAChangeOfSelectionRequiresAFreshPress() {
        episodes()
        chooseOption("Finish by…")
        rule.onRoot().performKeyInput {
            keyDown(Key.DirectionCenter)
            pressKey(Key.DirectionDown)
            keyUp(Key.DirectionCenter)
        }
        settle()
        assertTrue(opened.isEmpty())
        assertNull(s.detail)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-w-Second"), opened)
    }

    @Test fun theChooserNeverBecomesTheHomePictureOnIdle() {
        episodes()
        chooseOption("Finish by…")
        var captured = false
        s.beforeIdle = { captured = true }
        s.goIdle()
        assertFalse(captured)
        press(Key.DirectionCenter)
        assertTrue(s.plain)
        assertTrue(opened.isEmpty())
    }

    @Test fun aFilmSetAsideOnHomeIsAlsoAbsentFromFinishBy() {
        episodes()
        s.titles = listOf(Tmdb.Item(1, true, "Short", true, s.apps.first().pkg, "/a", 1.0, null))
        s.thumbs["t-title:m1"] = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
        s.details = mapOf("title:m1" to Details.Info("title:m1", "Short", "", "", "", "",
            emptyList(), 0.0, 0, emptyList(), "", null, 20))
        settle()
        assertTrue(s.choices().any { it.card.title == "Short" })
        repeat(2) { press(Key.DirectionRight) }
        chooseOption("Not tonight")
        assertFalse(s.choices().any { it.card.title == "Short" })
        press(Key.Back)
        assertTrue(s.choices().any { it.card.title == "Short" })
    }

    @Test fun onlyOneSuggestionUntilYouAskForMore() {
        suggestions()
        val row = s.tonight()
        assertEquals(row.take(2).map { it.key }, s.rows[1].map { it.key })
        rule.onAllNodesWithText("Show 2").assertCountEquals(0)
        press(Key.DirectionRight)
        assertEquals(row[1].key, s.focusAt)
        rule.onAllNodesWithText("More").assertCountEquals(1)
        val compact = s.shape(s.focusAt)
        press(Key.DirectionRight)
        assertEquals(row.map { it.key }, s.rows[1].map { it.key })
        assertEquals(row[2].key, s.focusAt)
        assertNotEquals(compact, s.shape(row[1].key))
        rule.onAllNodesWithText("More").assertCountEquals(0)
        press(Key.DirectionRight)
        press(Key.Back); settle()
        assertEquals(row.take(2).map { it.key }, s.rows[1].map { it.key })
        assertEquals(row[1].key, s.focusAt)
        press(Key.MediaPlayPause)
        assertEquals(listOf(row[1].key), opened)
    }

    @Test fun homeFoldsTheRowAndGoesBackToContinue() {
        suggestions()
        repeat(6) { press(Key.DirectionRight) }
        s.home(); settle()
        assertEquals("t-resume", s.focusAt)
        assertEquals(2, s.rows[1].size)
        assertTrue(s.rects.getValue("t-resume").left > 0)
    }

    @Test fun noMoreHintOrExtraStopForASinglePick() {
        s.resume = null
        suggestions(1)
        press(Key.DirectionRight)
        assertEquals("t-title:t1", s.focusAt)
        rule.onAllNodesWithText("More").assertCountEquals(0)
        press(Key.MediaPlayPause)
        assertEquals(listOf("t-title:t1"), opened)
    }

    @Test fun dismissingThePickLeavesItsReplacementSelected() {
        suggestions()
        press(Key.DirectionRight); chooseOption("Not interested")
        assertEquals("t-title:t2", s.focusAt)
        assertEquals(2, s.rows[1].size)
        press(Key.DirectionRight)
        assertEquals("t-title:t3", s.focusAt)
    }

    @Test fun resumeTimeFallsBackToPositionOnlyWhenDurationIsUnknown() {
        rule.onAllNodesWithText("9 min left · ends ", substring = true).assertCountEquals(1)
        s.resume = Resume.Info("com.netflix.ninja", 180_000, 0, System.currentTimeMillis())
        settle()
        rule.onAllNodesWithText("3 min in").assertCountEquals(1)
    }

    @Test fun titlesFromOnePlayerCanBeToldApartWithoutPictures() {
        fun item(id: String, title: String, at: Long) = Watching.Item("com.netflix.ninja", id, title, null, null, null, null, 0, null,
            20 * 60_000L, 90 * 60_000L, System.currentTimeMillis() - at)
        s.watching = listOf(item("session-a", "Cloudrail", 1), item("session-b", "Night Harbour", 2))
        settle()
        // Once on its card, and once more in large type for the one that's selected.
        rule.onAllNodesWithText("Cloudrail").assertCountEquals(2)
        rule.onAllNodesWithText("Night Harbour").assertCountEquals(1)
    }

    @Test fun aShowInProgressIsNotSuggestedAgainAndUsualIsAnAlternative() {
        val pkg = "com.netflix.ninja"
        s.watching = listOf(Watching.Item(pkg, "first", "Show 1", 2, 4, null, null, 0, null,
            13 * 60_000L, 45 * 60_000L, System.currentTimeMillis()))
        s.shows = mapOf("Show 1" to Shows.Info(1, emptyMap(), null, null))
        s.usual = Usage.Usual("com.hulu.plus", "Most evenings")
        suggestions()
        assertEquals(listOf("t-w-first", "t-usual", "t-title:t2"), s.rows[1].map { it.key })
        assertTrue(s.tonight().none { it.key == "t-title:t1" })
        rule.onAllNodesWithText("S2 E4 · 32 min left · ends ", substring = true).assertCountEquals(1)
        s.watching = emptyList()
        s.resume = null
        settle()
        assertEquals(listOf("t-usual", "t-title:t1"), s.rows[1].map { it.key })
    }

    @Test fun bothResumesStayInViewAndAreOrderedByRecency() {
        s.apps = s.apps + app(Kodi.PKG, "Kodi", 0xFF176CA5)
        s.kodi = Kodi.Item("Last Light", "movie", 1200.0, 4800.0, s.resume!!.savedAt + 1)
        suggestions()
        assertEquals(listOf("t-kodi", "t-resume", "t-title:t1"), s.rows[1].map { it.key })
        rule.onAllNodesWithText("1 h left · ends ", substring = true).assertCountEquals(1)
        press(Key.DirectionRight); press(Key.DirectionCenter)
        assertEquals(listOf("t-resume"), opened)
    }

    @Test fun playOnTheSecondUnfinishedTitleOpensThatTitle() {
        s.watching = listOf(Watching.Item("com.netflix.ninja", "first", "First film", null, null,
            null, null, 0, null, 60_000, 600_000, s.resume!!.savedAt))
        s.apps = s.apps + app(Kodi.PKG, "Kodi", 0xFF176CA5)
        s.kodi = Kodi.Item("Last Light", "movie", 1200.0, 4800.0, s.resume!!.savedAt - 1)
        settle()
        press(Key.DirectionRight)
        assertEquals("t-kodi", s.focusAt)
        press(Key.MediaPlay)
        assertEquals(listOf("t-kodi"), opened)
    }

    @Test fun kodiKeepsThePathOfTheSelectedFilmAndOnlyOffersResumeForABookmark() {
        s.apps = s.apps + app(Kodi.PKG, "Kodi", 0xFF176CA5)
        s.kodi = Kodi.Item("Last Light", "first.mkv", 1200.0, 4800.0, s.resume!!.savedAt + 1)
        settle()
        rule.onAllNodesWithText("Resume on Kodi").assertCountEquals(1)
        val first = s.rows[1].first()
        s.kodi = Kodi.Item("Below Zero", "second.mkv", 0.0, 4800.0, s.resume!!.savedAt + 2)
        settle()
        assertEquals("first.mkv", s.playback(first).link)
        rule.onAllNodesWithText("Play on Kodi").assertCountEquals(1)
    }

    @Test fun backFromMoreKeepsTheDockSelectionAndItsOrder() {
        suggestions()
        val dock = s.dock()
        repeat(6) { press(Key.DirectionRight) }
        press(Key.DirectionDown)
        val selected = s.focusAt
        assertTrue(dock.any { it.key == selected })
        press(Key.Back); settle()
        assertEquals(selected, s.focusAt)
        assertEquals(dock, s.rows[0])
        assertEquals(2, s.rows[1].size)
        assertTrue(s.rects.getValue("t-resume").left > 0)
    }

    /** Up from the dock goes back to where you were in the row, and after folding that's the featured pick. */
    @Test fun upAfterFoldingFromTheDockIsTheFeaturedPick() {
        suggestions()
        val row = s.tonight()
        repeat(5) { press(Key.DirectionRight) }
        assertEquals(row[5].key, s.focusAt)
        press(Key.DirectionDown)
        press(Key.Back); settle()
        // Not left to whichever card is nearest, which depends on how wide the dock is.
        assertEquals(row[1].key, s.backTo(up = true))
        press(Key.DirectionUp)
        assertEquals(row[1].key, s.focusAt)
    }

    @Test fun theFeaturedPickTellsAScreenReaderThereIsMore() {
        suggestions()
        rule.onAllNodes(hasStateDescription(MORE_HINT)).assertCountEquals(1)
        press(Key.DirectionRight); press(Key.DirectionRight)
        rule.onAllNodes(hasStateDescription(MORE_HINT)).assertCountEquals(0)
    }

    @Test fun aNewEpisodeSaysHowLongEpisodesRunButAShowInProgressDoesnt() {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        s.watching = listOf(Watching.Item("com.netflix.ninja", "first", "Show 1", 2, 4, null, null, 0, null,
            13 * 60_000L, 45 * 60_000L, System.currentTimeMillis()))
        s.shows = mapOf("Show 1" to Shows.Info(1, emptyMap(), null, Shows.Ep(2, 5, today)))
        s.details = mapOf("title:t1" to Details.parse(org.json.JSONObject("""{"id":1,"name":"Show 1","episode_run_time":[55]}"""), false, "US", "en-US"))
        settle()
        assertEquals(listOf("t-w-first", "t-new-1"), s.rows[1].map { it.key })
        press(Key.DirectionRight); settle(1500)
        assertEquals("t-new-1", s.focusAt)
        rule.onAllNodesWithText("about 55 min per episode", substring = true).assertCountEquals(1)
        press(Key.DirectionLeft); settle(1500)
        rule.onAllNodesWithText("about 55 min per episode", substring = true).assertCountEquals(0)
    }

    @Test fun aTitleCanBeMarkedSeenAndLeavesTheRow() {
        Taste.init(RuntimeEnvironment.getApplication())
        var relearned = 0
        s.relearn = { relearned++ }
        suggestions()
        val card = s.tonight().first { it.kind == Kind.TITLE }
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        repeat(2) { press(Key.DirectionRight) }
        press(Key.DirectionCenter)
        assertEquals(listOf(DetailAct.LIKED, DetailAct.DISLIKED), s.detail!!.acts)
        press(Key.DirectionCenter); settle()
        assertNull(s.detail)
        assertEquals("t-title:t2", s.focusAt)
        assertTrue(s.tonight().none { it.key == card.key })
        assertTrue(card.hideId in s.saidCards)
        assertFalse(card.hideId in s.hiddenCards)
        assertEquals(1, relearned)
        // Kept with the watch history, so the picks learn from it.
        val ctx = RuntimeEnvironment.getApplication()
        val until = SystemClock.uptimeMillis() + 3000
        while (card.hideId !in Taste.said(ctx) && SystemClock.uptimeMillis() < until) Thread.sleep(20)
        assertTrue(card.hideId in Taste.said(ctx))
        assertEquals(1, Taste.all(ctx).single { it.key == card.hideId }.said)
        // Not interested hides the next one, and counts against it.
        val next = s.tonight().first { it.kind == Kind.TITLE }
        s.openMenu(next)
        repeat(s.menu!!.items.indexOf(MenuAct.NOT_INTERESTED)) { press(Key.DirectionDown) }
        press(Key.DirectionCenter); settle()
        assertTrue(next.hideId in s.hiddenCards)
        assertEquals(2, relearned)
        // Cards that aren't titles FireSky offered keep a plain Hide.
        s.openMenu(s.tonight().first { it.kind != Kind.TITLE && it.hideId != null })
        assertEquals(MenuAct.HIDE_CARD, s.menu!!.items.first())
    }

    @Test fun closingAllAppsGoesBackToItsTile() {
        press(Key.DirectionDown)
        // All apps is the last tile, however many the dock has.
        repeat(s.dock().size - 1) { press(Key.DirectionRight) }
        press(Key.DirectionCenter); settle()
        assertTrue(s.allApps)
        press(Key.DirectionDown); press(Key.DirectionRight)
        press(Key.Back); settle()
        assertFalse(s.allApps)
        // The hero names what's selected: the All apps tile again, not whatever caught focus.
        rule.onAllNodesWithText("All apps").assertCountEquals(1)
    }

    @Test fun backingOutOfAllAppsWorks() {
        s.allApps = true; settle()
        press(Key.Back); settle()
        assertFalse(s.allApps)
    }

    @Test fun idleTimerDoesntCountWhileYoureInAnotherApp() {
        s.shown = false
        s.lastInput = SystemClock.uptimeMillis() - HomeState.IDLE_MS * 10
        assertFalse(s.idleDue())
    }

    @Test fun comingBackIsNeverTheIdleScreen() {
        s.lastInput = SystemClock.uptimeMillis() - HomeState.IDLE_MS * 10
        s.idle = true
        s.back()
        assertFalse(s.idle)
        assertFalse(s.idleDue())
        // Left alone on the home screen, it still goes idle as before.
        assertTrue(s.idleDue(SystemClock.uptimeMillis() + HomeState.IDLE_MS + 1))
    }

    /** The picture of the home screen for coming back to it is taken just before the idle screen, never of it. */
    @Test fun thePictureIsTakenBeforeTheIdleScreen() {
        var pictures = 0
        s.beforeIdle = { assertFalse(s.idle); pictures++ }
        s.goIdle(); s.goIdle()
        assertEquals(1, pictures)
        assertTrue(s.nearIdle())
        s.idle = false
        assertTrue("the home screen is still coming back", s.nearIdle())
        assertFalse(s.nearIdle(SystemClock.uptimeMillis() + HomeState.IDLE_LEAVE_MS + 1))
    }

    /** Home from FireSky's own settings is the home screen, as Back is. */
    @Test fun homeClosesSettings() {
        s.settings = true; s.guide = true; settle()
        s.home(); settle()
        assertFalse(s.settings)
        assertFalse(s.guide)
    }

    @Test fun wakingRunsTheRise() {
        s.woke(); settle(200); settle(1400)
        assertEquals(1, s.wakeTick)
    }

    @Test fun goesIdleAndAPressBringsTheScreenBack() {
        s.idle = true; settle()
        press(Key.DirectionRight); settle()
        assertFalse(s.idle)
    }

    private fun playing() {
        s.apps = s.apps + app("com.spotify.tv.android", "Spotify", 0xFF1DB954)
        s.music = Music.Track("com.spotify.tv.android", "A Song", "An Artist", null, intArrayOf(0xFFE04040.toInt(), 0xFF4060E0.toInt()), "k")
        settle()
    }

    /** OK on the music's card shows the music on its own, with its app a press away; Back goes home. */
    @Test fun theMusicCardShowsTheMusicOnItsOwn() {
        playing()
        assertEquals(HomeState.MUSIC_CARD, s.tonight().first().key)
        press(Key.DirectionCenter); settle()
        assertTrue(s.idle)
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("Open Spotify").assertCountEquals(1)
        press(Key.Back); settle()
        assertFalse(s.idle)
        assertTrue(opened.isEmpty())
    }

    @Test fun okOnTheMusicOpensItsApp() {
        playing()
        s.idle = true; settle()
        press(Key.DirectionCenter); settle()
        assertFalse(s.idle)
        assertEquals(listOf("a-com.spotify.tv.android"), opened)
    }

    /** The remote's play keys are the music's while it's on screen: they don't wake the home screen. */
    @Test fun playKeysGoOnToTheMusic() {
        playing()
        s.idle = true; settle()
        press(Key.MediaPlayPause); settle()
        assertTrue(s.idle)
        assertTrue(opened.isEmpty())
        // And on its card, Play is the music's too, not a title page.
        s.idle = false; settle()
        press(Key.MediaPlayPause); settle()
        assertNull(s.detail)
        assertTrue(opened.isEmpty())
    }

    /** Without music, the idle screen has no button, and OK wakes the home screen as any key does. */
    @Test fun noMusicNoButton() {
        s.idle = true; settle()
        rule.onAllNodesWithText("Open", substring = true).assertCountEquals(0)
        press(Key.DirectionCenter); settle()
        assertFalse(s.idle)
        assertTrue(opened.isEmpty())
    }

    @Test fun theCardStopsAdvertisingOkWhileItsMenuHasTheRemote() {
        rule.onAllNodesWithText("Open Netflix").assertCountEquals(1)
        press(Key.Menu); settle()
        rule.onAllNodesWithText("Open Netflix").assertCountEquals(0)
        press(Key.Back); settle()
        rule.onAllNodesWithText("Open Netflix").assertCountEquals(1)
    }

    @Test fun wakingFromIdleKeepsTheSelectedAppAndConsumesTheFirstOk() {
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        val app = s.dock()[1].key
        assertEquals(app, s.focusAt)
        s.goIdle(); settle(1200)
        press(Key.DirectionCenter)
        assertFalse(s.idle)
        assertTrue(opened.isEmpty())
        assertEquals(app, s.focusAt)
        // Another press during the fade goes straight to the selected app.
        press(Key.DirectionCenter)
        assertEquals(listOf(app), opened)
    }

    @Test fun theClockCanFadeOutTheWeatherWithoutLosingItsFocus() {
        press(Key.DirectionUp)
        assertEquals(HomeState.WX, s.focusAt)
        rule.runOnIdle { s.goIdle() }
        settle(1500)
        press(Key.DirectionCenter)
        assertFalse(s.idle)
        assertFalse(s.panel)
        assertEquals(HomeState.WX, s.focusAt)
        press(Key.DirectionCenter)
        assertTrue(s.panel)
    }

    private fun fillDock() {
        s.apps = Prefs.DEFAULT_DOCK.map { app(it, it.substringAfterLast('.'), 0xff004082) }
        repeat(4) { i ->
            val pkg = "extra$i"
            s.apps = s.apps + app(pkg, pkg, 0xff932051)
            s.addToDock(pkg)
        }
        settle()
    }

    /** A console can be found while you're already in the dock, and its tile goes in ahead of Settings. */
    @Test fun inputsAppearingInTheDockDontPushTheSelectedTileOutOfView() {
        s.apps = Prefs.DEFAULT_DOCK.map { app(it, it.substringAfterLast('.'), 0xff004082) }
        s.loading = false
        settle()
        press(Key.DirectionDown)
        repeat(s.dock().lastIndex) { press(Key.DirectionRight) }
        assertEquals("d-all", s.focusAt)
        s.hdmi = Hdmi.preview("1:Xbox,2:Nintendo_Switch,3:Cable_Box,4:Blu-ray")
        settle()
        assertEquals("d-all", s.focusAt)
        val tile = s.rects.getValue("d-all")
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        assertTrue("All apps is clipped or out of view: $tile", tile.width >= screen * .04f && tile.right <= screen * .96f)
    }

    @Test fun aFullDockKeepsTheSelectedTileInViewEvenAfterMovingIt() {
        fillDock()
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        fun visible(key: String) {
            settle()
            assertEquals(key, s.focusAt)
            val tile = s.rects.getValue(key)
            assertTrue("$key is squeezed or clipped: $tile", tile.width >= screen * .04f)
            assertTrue("$key is outside the TV safe area: $tile", tile.left >= screen * .04f && tile.right <= screen * .96f)
        }
        val dock = s.dock()
        press(Key.DirectionDown)
        // Down initially picks the closest app to the wide Continue card.
        repeat(2) { press(Key.DirectionLeft) }
        visible(dock.first().key)
        repeat(dock.lastIndex) { press(Key.DirectionRight) }
        visible(dock.last().key)
        press(Key.DirectionCenter); settle()
        assertTrue(s.allApps)
        press(Key.Back)
        visible(dock.last().key)
        hold(Key.DirectionCenter)
        press(Key.DirectionCenter)
        assertEquals("all", s.moving)
        repeat(dock.lastIndex) { press(Key.DirectionLeft) }
        visible(dock.last().key)
        press(Key.DirectionCenter)
        assertEquals("all", s.dock().first().dockId)
    }

    @Test fun homeShowsAFullDockFromItsStartAgain() {
        fillDock()
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        val dock = s.dock()
        press(Key.DirectionDown)
        repeat(dock.size) { press(Key.DirectionRight) }
        settle()
        assertEquals(dock.last().key, s.focusAt)
        assertTrue("the dock should have scrolled along", s.rects.getValue(dock.first().key).left < screen * .04f)
        // Home goes back to the first card, and the dock goes back to its first app, not where it was left.
        rule.runOnIdle { s.home() }
        settle()
        assertEquals(s.first(), s.focusAt)
        val start = s.rects.getValue(dock.first().key)
        assertTrue("the dock's first app is off screen after Home: $start", start.left >= screen * .04f)
    }

    @Test fun downAfterHomeOrWakeStartsWhereItDidOnAFreshDock() {
        fillDock()
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        val dock = s.dock()
        press(Key.DirectionDown)
        val start = s.focusAt
        for (reset in listOf(s::home, s::woke)) {
            repeat(dock.size) { press(Key.DirectionRight) }
            assertEquals(dock.last().key, s.focusAt)
            press(Key.DirectionUp)
            rule.runOnIdle { reset() }
            settle()
            press(Key.DirectionDown); settle()
            assertEquals(start, s.focusAt)
            assertTrue(s.rects.getValue(dock.first().key).left >= screen * .04f)
        }
    }

    @Test fun homeFromAllAppsStartsOnTheFirstCard() {
        press(Key.DirectionDown)
        repeat(s.dock().size) { press(Key.DirectionRight) }
        press(Key.DirectionCenter); settle()
        assertTrue(s.allApps)
        rule.runOnIdle { s.home() }
        settle()
        assertEquals("t-resume", s.focusAt)
        press(Key.DirectionCenter)
        assertEquals(listOf("t-resume"), opened)
    }

    @Test fun moreRevealsLongSavedListsInBatchesWithoutLosingTheNextPress() {
        val pkg = s.apps.first().pkg
        val ids = (1..25).map { "title:m$it" }
        ids.forEach { id -> s.toggleSaved(Card("t-$id", Kind.TITLE, pkg, "New", id, "", Color.Blue, hideId = id)) }
        settle()
        assertEquals("t-resume", s.focusAt)
        press(Key.DirectionRight)
        assertEquals("t-title:m25", s.focusAt)
        press(Key.DirectionRight)
        val firstBatch = s.rows[1].size
        assertTrue(firstBatch in 3..12)
        assertEquals("t-title:m24", s.focusAt)
        for (n in 23 downTo 1) {
            press(Key.DirectionRight)
            assertEquals("t-title:m$n", s.focusAt)
        }
        press(Key.Enter)
        assertEquals("title:m1", s.detail?.card?.hideId)
        press(Key.Back)
        press(Key.Back); settle()
        assertEquals("t-title:m25", s.focusAt)
        assertEquals(2, s.rows[1].size)
        press(Key.DirectionRight)
        assertEquals(firstBatch, s.rows[1].size)
    }

    @Test fun eightCardsAndTheRowSlidesToTheOneYouPick() {
        suggestions()
        val row = s.tonight()
        assertEquals(HomeState.MAX_CARDS, row.size)
        val screen = rule.onRoot().fetchSemanticsNode().size.width
        // The first five fit without the row moving.
        repeat(4) { press(Key.DirectionRight) }
        settle()
        assertTrue(s.rects.getValue(row[4].key).right <= screen)
        assertTrue(s.rects.getValue(row[0].key).left > 0)
        repeat(row.size - 5) { press(Key.DirectionRight) }
        settle()
        val last = s.rects.getValue(row.last().key)
        assertTrue("last card off screen: $last of $screen", last.left >= 0 && last.right <= screen)
        press(Key.MediaPlayPause)
        assertEquals(listOf(row.last().key), opened)
        // And back to the start, where the first card is where it began.
        repeat(row.size - 1) { press(Key.DirectionLeft) }
        settle()
        assertTrue(s.rects.getValue(row[0].key).left > 0)
    }

    @Test fun upToTheWeatherAndBackDownIsTheCardYouLeft() {
        suggestions()
        val row = s.tonight()
        for (n in listOf(0, 2, 6)) {
            while (s.current != row[n].key) press(if (row.indexOfFirst { it.key == s.current } < n) Key.DirectionRight else Key.DirectionLeft)
            press(Key.DirectionUp)
            assertEquals("wx", s.current)
            press(Key.DirectionDown); settle()
            assertEquals(row[n].key, s.focusAt)
        }
    }

    @Test fun upFromTheDockAndBackDownIsTheTileYouLeft() {
        suggestions()
        val row = s.tonight()
        repeat(3) { press(Key.DirectionRight) }
        press(Key.DirectionDown)
        val dock = s.dock()
        for (n in listOf(dock.lastIndex, 0, 2)) {
            while (s.current != dock[n].key) press(if (dock.indexOfFirst { it.key == s.current } < n) Key.DirectionRight else Key.DirectionLeft)
            press(Key.DirectionUp); settle()
            // Up is back to the card you came down from, too.
            assertEquals(row[3].key, s.focusAt)
            press(Key.DirectionUp); press(Key.DirectionDown); press(Key.DirectionDown); settle()
            assertEquals(dock[n].key, s.focusAt)
        }
    }

    @Test fun cardsArrivingDontPullFocusOffTheDock() {
        press(Key.DirectionDown); press(Key.DirectionRight)
        val tile = s.dock()[1].key
        suggestions()
        press(Key.DirectionCenter)
        assertEquals(listOf(tile), opened)
    }

    /** What decides whether presses made on a picture of the home screen can be played on the real one. */
    @Test fun theShapeOfTheScreenFollowsItsTilesAndTheOneSelected() {
        val first = s.first()
        assertEquals("t-resume", first)
        assertEquals(first, s.focusAt)
        val shape = s.shape(s.focusAt)
        press(Key.DirectionDown)
        assertEquals(s.dock().first().key, s.focusAt)
        assertNotEquals("another tile is selected", shape, s.shape(s.focusAt))
        assertEquals(shape, s.shape(first))
        s.resume = null
        settle()
        assertNotEquals("a card has gone", shape, s.shape(first))
    }

    @Test fun aCardThatChangesIsShownWithoutAPress() {
        rule.onAllNodesWithText("9 min left", substring = true).assertCountEquals(1)
        s.resume = Resume.Info("com.netflix.ninja", 300_000, 600_000, System.currentTimeMillis())
        settle()
        rule.onAllNodesWithText("5 min left", substring = true).assertCountEquals(1)
        rule.onAllNodesWithText("9 min left", substring = true).assertCountEquals(0)
    }

    @Test fun pastTheEndOfTheDockGoesNowhere() {
        suggestions()
        press(Key.DirectionDown)
        // Three more than it takes to reach All apps, the last tile.
        repeat(s.dock().size + 2) { press(Key.DirectionRight) }
        press(Key.DirectionCenter); settle()
        assertTrue(s.allApps)
        assertTrue(opened.isEmpty())
    }

    @Test fun fireSkySettingsOpenFromTheSettingsTileAndChangeThings() {
        Prefs.init(RuntimeEnvironment.getApplication())
        // From Auto, whatever this build's own defaults are.
        Prefs.set(Prefs.TEMPERATURE, ""); Prefs.set(Prefs.CLOCK, ""); Prefs.set(Prefs.PLACE, ""); Prefs.set(Prefs.MOTION, "")
        try {
            s.openMenu(s.dock().first { it.dockId == "settings" })
            assertEquals(MenuAct.FIRESKY, s.menu!!.items.first())
            press(Key.DirectionCenter); settle()
            assertTrue(s.settings)
            // The place first: mountains, then water, and the backdrop is told.
            press(Key.DirectionRight)
            assertEquals(Places.WATER, Prefs.chosen(Prefs.PLACE))
            assertEquals(listOf(Prefs.PLACE), changed)
            press(Key.DirectionLeft)
            assertEquals("", Prefs.chosen(Prefs.PLACE))
            // Then the home screen's motion, on until turned off.
            press(Key.DirectionDown); press(Key.DirectionRight)
            assertFalse(Prefs.motion)
            press(Key.DirectionLeft)
            assertTrue(Prefs.motion)
            // App colours can be turned off without changing the place or motion.
            press(Key.DirectionDown)
            assertTrue(Prefs.appColours)
            press(Key.DirectionRight)
            assertEquals(Prefs.APP_COLOURS, changed.last())
            Prefs.init(RuntimeEnvironment.getApplication())
            assertFalse(Prefs.appColours)
            assertTrue(Prefs.motion)
            assertEquals("", Prefs.chosen(Prefs.PLACE))
            press(Key.DirectionLeft)
            assertTrue(Prefs.appColours)
            // Then the temperature: Auto, then °C.
            press(Key.DirectionDown); press(Key.DirectionRight)
            assertEquals("celsius", Prefs.chosen(Prefs.TEMPERATURE))
            assertFalse(Prefs.fahrenheit)
            press(Key.DirectionLeft)
            assertEquals("", Prefs.chosen(Prefs.TEMPERATURE))
            // Two down is the clock.
            press(Key.DirectionDown); press(Key.DirectionDown); press(Key.DirectionRight)
            assertTrue(!Prefs.clock24 && Prefs.chosen(Prefs.CLOCK) == "12")
            press(Key.Back); settle()
            assertFalse(s.settings)
            assertTrue(opened.isEmpty())
        } finally { Prefs.forget() }
    }

    /** More settings than fit on screen: the list follows the selection down to the last. */
    @Test fun theLastSettingCanBeReached() {
        s.settings = true; settle()
        repeat(settingRows(s, act).size) { press(Key.DirectionDown) }
        settle()
        rule.onAllNodesWithText("Version").assertCountEquals(1)
        rule.onAllNodesWithText("Place").assertCountEquals(0)
        repeat(settingRows(s, act).size) { press(Key.DirectionUp) }
        settle()
        rule.onAllNodesWithText("Place").assertCountEquals(1)
        s.settings = false
    }

    @Test fun untilHomeWorksTheFirstCardSaysHow() {
        s.homeReady = false
        settle()
        assertEquals(Kind.SETUP, s.tonight().first().kind)
        s.homeReady = true
        settle()
        assertTrue(s.tonight().none { it.kind == Kind.SETUP })
    }

    @Test fun theUpdateCardSaysWhatItBringsWhileSelected() {
        s.homeReady = true
        s.update = Updater.Ready("1.2.0", java.io.File("FireSky-1.2.0.apk"), listOf("See what an update brings", "Quicker Home"))
        settle()
        val update = s.tonight().first()
        assertEquals(Kind.UPDATE, update.kind)
        repeat(3) { if (s.focusAt != update.key) press(Key.DirectionLeft) }
        assertEquals(update.key, s.focusAt)
        settle()
        rule.onAllNodesWithText("UPDATE · OK TO INSTALL").assertCountEquals(1)
        rule.onAllNodesWithText("See what an update brings").assertCountEquals(1)
        rule.onAllNodesWithText("Quicker Home").assertCountEquals(1)
        press(Key.DirectionRight); settle()
        rule.onAllNodesWithText("See what an update brings").assertCountEquals(0)
    }

    @Test fun anUpdateWithoutNotesJustSaysItsReady() {
        s.homeReady = true
        s.update = Updater.Ready("1.2.0", java.io.File("FireSky-1.2.0.apk"))
        settle()
        repeat(3) { if (s.focusAt != "t-update") press(Key.DirectionLeft) }
        assertEquals("t-update", s.focusAt)
        settle()
        rule.onAllNodesWithText("Ready to install · OK to update").assertCountEquals(1)
    }

    @Test fun theStepsOpenAndBackClosesThem() {
        s.guide = true; settle()
        press(Key.DirectionRight)
        press(Key.Back); settle()
        assertFalse(s.guide)
        assertTrue(opened.isEmpty())
    }

    @Test fun allAppsAddsToTheDockAndHidesApps() {
        s.apps = s.apps + app("com.spotify.tv.android", "Spotify", 0xFF1DB954)
        settle()
        val spotify = s.app("com.spotify.tv.android")!!
        s.allApps = true; settle()
        s.openMenu(s.allCard(spotify))
        assertEquals(listOf(MenuAct.ADD_DOCK, MenuAct.HIDE_APP), s.menu!!.items)
        press(Key.DirectionCenter); settle()
        val dock = s.dock().mapNotNull { it.dockId }
        assertTrue("com.spotify.tv.android" in dock)
        // In before Settings and All apps, which stay at the end.
        assertEquals(listOf("settings", "all"), dock.takeLast(2))
        s.openMenu(s.allCard(spotify))
        assertEquals(MenuAct.UNDOCK, s.menu!!.items.first())
        press(Key.DirectionCenter); settle()
        assertTrue(s.dock().none { it.dockId == "com.spotify.tv.android" })
        s.openMenu(s.allCard(spotify))
        press(Key.DirectionDown); press(Key.DirectionCenter); settle()
        assertTrue(s.shownApps.none { it.pkg == "com.spotify.tv.android" })
        s.showHiddenApps()
        assertTrue(s.shownApps.any { it.pkg == "com.spotify.tv.android" })
        assertTrue(opened.isEmpty())
    }

    @Test fun holdingOkOrMenuInAllAppsOffersTheDock() {
        s.apps = s.apps + app("com.spotify.tv.android", "Spotify", 0xFF1DB954)
        settle()
        press(Key.DirectionDown)
        repeat(s.dock().size - 1) { press(Key.DirectionRight) }
        press(Key.DirectionCenter); settle()
        assertTrue(s.allApps)
        hold(Key.DirectionCenter)
        assertTrue(s.menu!!.card.key.startsWith("all-"))
        press(Key.Back)
        press(Key.Menu); settle()
        assertTrue(s.menu!!.card.key.startsWith("all-"))
        press(Key.Back)
        assertTrue(opened.isEmpty())
    }

    @Test fun okOnANamedHdmiTileOpensThatInput() {
        s.hdmi = Hdmi.preview("3:Xbox")
        s.focus("d-hdmi-3")
        settle()
        assertEquals("d-hdmi-3", s.focusAt)
        press(Key.DirectionCenter)
        assertEquals(listOf("d-hdmi-3"), opened)
    }
}
