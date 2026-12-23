package com.firesky.launcher

import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1280dp-h720dp-land")
class BriefTest {
    @get:Rule val rule = createComposeRule()

    private val sun = Sun(7 * 60 + 4, 17 * 60 + 3)
    private fun at(h: Int, m: Int = 0) = Calendar.getInstance().apply { set(2026, Calendar.NOVEMBER, 10, h, m, 0) }
    private val hours = listOf(9, 11, 14, 12, 8, 7).mapIndexed { i, t -> Weather.Hour(8 + i, t, 0, 0) }
    private val days = listOf(Weather.Day("2026-11-10", 6, 15, 0, 0))
    private fun wx(rainAt: String? = "Rain at 4 PM") =
        Weather.Wx(9, 6, 5, 0, true, rainAt, emptyList(), hours, days, sun, more = Weather.More(daylight = 599))
    private val notes = listOf(Almanac.Note("Stars", "Clear until 3 AM", "Cloud now 6%"))

    @Test fun theMorningSaysWhatTheDayHolds() {
        val b = Brief.text(at(7, 45), wx(), sun, notes, null)
        assertEquals("Good morning", b.label)
        assertTrue(b.date, b.date.contains("10") && b.date.contains("November"))
        assertEquals("Clear, 9° now · high 15°, low 6° · rain at 4 PM", b.weather)
        assertEquals("Sunset ${Prefs.timeOfDay(17, 3)} · 9 h 59 min of daylight", b.light)
        assertEquals(notes, b.notes)
        assertNull(b.extra)
    }

    @Test fun otherTimesOfDayHaveTheirOwnWords() {
        assertEquals("Good afternoon", Brief.text(at(14), wx(), sun, notes, null).label)
        val evening = Brief.text(at(18, 40), wx(null), sun, notes, null)
        assertEquals("This evening", evening.label)
        assertEquals("Clear, 9° now · down to 7° overnight · dry for the next 12 hours", evening.weather)
        assertEquals("Sunrise ${Prefs.timeOfDay(7, 4)}", evening.light)
        assertEquals("Sunrise ${Prefs.timeOfDay(7, 4)} · sunset ${Prefs.timeOfDay(17, 3)}", Brief.text(at(5, 30), wx(), sun, notes, null).light)
    }

    @Test fun anOldForecastIsLeftOutRatherThanRepeated() {
        val b = Brief.text(at(7, 45), null, sun, notes, null)
        assertNull(b.weather)
        assertTrue(b.notes.isEmpty())
        assertEquals("Sunset ${Prefs.timeOfDay(17, 3)}", b.light)
    }

    @Test fun aNewEpisodeGetsALine() {
        val card = Card("t-new-5", Kind.TITLE, "com.netflix.ninja", "New episode", "Harbour Lights", "S2 E5 · out today", Color.Red)
        assertEquals("New episode of Harbour Lights today", Brief.text(at(7, 45), wx(), sun, notes, card).extra)
        assertEquals("New season of Harbour Lights", Brief.text(at(7, 45), wx(), sun, notes, Card("t-new-5", Kind.TITLE, null, "New season", "Harbour Lights", "S3 E1 · out now", Color.Red)).extra)
    }

    @Test fun itsForTheFirstWakeOfTheDayAndTheFirstAfterSunsetAndCanBeTurnedOff() {
        val ctx = RuntimeEnvironment.getApplication()
        Prefs.init(ctx)
        val s = HomeState()
        assertNotNull(Brief.due(ctx, s, at(7, 45)))
        assertNull(Brief.due(ctx, s, at(9)))
        // The evening's, once, after sunset (17:00 by default without a forecast).
        assertNotNull(Brief.due(ctx, s, at(19, 30)))
        assertNull(Brief.due(ctx, s, at(21)))
        val tomorrow = at(7, 45).apply { add(Calendar.DAY_OF_YEAR, 1) }
        Prefs.set(Prefs.BRIEF, "off")
        assertNull(Brief.due(ctx, s, tomorrow))
        Prefs.set(Prefs.BRIEF, "")
        assertNotNull(Brief.due(ctx, s, tomorrow))
        Prefs.forget()
    }

    /** A day whose first wake is after sunset has only the one brief. */
    @Test fun oneBriefAtATime() {
        val day = 2026314
        assertTrue(Brief.wanted(0, 0, day, 20 * 60, 17 * 60))
        assertFalse(Brief.wanted(day, day, day, 21 * 60, 17 * 60))
        assertTrue(Brief.wanted(day, 0, day, 18 * 60, 17 * 60))
        assertFalse(Brief.wanted(day, 0, day, 12 * 60, 17 * 60))
    }

    @Test fun theButtonNamesAndOpensTheFirstNamedTitle() {
        val s = HomeState()
        val app = "com.netflix.ninja"
        s.apps = listOf(AppEntry(app, "Netflix", Intent(), null, null, Color.Red))
        s.watching = listOf(Watching.Item(app, "one", "Harbour", 2, 3, null, "resume", Long.MAX_VALUE, "page",
            120_000, 600_000, System.currentTimeMillis()))
        val opened = mutableListOf<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, object : Actions {
            override fun open(c: Card) { opened += c.key }
            override fun amazonHome() {}
        }) }
        s.brief = Brief.text(at(7), null, sun, notes, null)
        rule.mainClock.advanceTimeBy(800)
        rule.onNodeWithText("Resume Harbour").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        assertEquals("t-w-one", s.first())
        // OK opens something now, so the way home is named beside it.
        rule.onNodeWithText("Go to home").assertExists()
        rule.onRoot().performKeyInput { advanceEventTime(100); pressKey(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(200)
        assertEquals(listOf("t-w-one"), opened)
        assertNull(s.brief)
    }

    @Test fun aCoveredBriefDoesNotUseUpEitherGreeting() {
        val ctx = RuntimeEnvironment.getApplication()
        val state = HomeState()
        val evening = at(19)
        assertNotNull(Brief.due(ctx, state, evening, record = false))
        val shown = Brief.due(ctx, state, evening, record = false)!!
        Brief.shown(ctx, state, shown)
        assertNull(Brief.due(ctx, state, evening))
    }

    @Test fun backAndAHeldOkLeaveTheBriefWithoutOpeningItsApp() {
        val s = HomeState()
        s.apps = listOf(AppEntry("a", "Orchard", Intent(), null, null, Color.Red))
        val opened = mutableListOf<String>()
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, object : Actions {
            override fun open(c: Card) { opened += c.key }
            override fun amazonHome() {}
        }) }
        fun start() {
            s.previewBrief(Intent().putExtra("habit", "a"))
            s.brief = Brief.text(at(7), null, sun, notes, null)
        }
        start()
        rule.mainClock.advanceTimeBy(1900)
        rule.onRoot().performKeyInput { pressKey(Key.Back) }
        assertNull(s.brief)
        start()
        rule.mainClock.advanceTimeBy(1900)
        rule.onRoot().performKeyInput {
            keyDown(Key.DirectionCenter)
            advanceEventTime(800)
            keyUp(Key.DirectionCenter)
        }
        assertNull(s.brief)
        start()
        rule.mainClock.advanceTimeBy(100)
        rule.onRoot().performKeyInput { pressKey(Key.Enter) }
        assertTrue(opened.isEmpty())
    }

    @Test fun itShowsInPlaceOfTheTitleAndOkGoesHome() {
        val opened = mutableListOf<String>()
        val s = HomeState()
        s.load(RuntimeEnvironment.getApplication())
        s.apps = listOf(AppEntry("com.netflix.ninja", "Netflix", Intent(), null, null, Color.Red))
        s.resume = Resume.Info("com.netflix.ninja", 60_000, 600_000, System.currentTimeMillis())
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, object : Actions { override fun open(c: Card) { opened += c.key }; override fun amazonHome() {} }) }
        rule.mainClock.advanceTimeBy(700)
        s.brief = Brief.text(at(7, 45), wx(), sun, notes, null)
        rule.mainClock.advanceTimeBy(300)
        rule.onAllNodesWithText("Clear, 9° now · high 15°, low 6° · rain at 4 PM").assertCountEquals(1)
        rule.onAllNodesWithText("Clear until 3 AM").assertCountEquals(1)
        rule.onAllNodesWithText("Go to home").assertCountEquals(1)
        rule.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        rule.mainClock.advanceTimeBy(1200)
        assertNull(s.brief)
        // The press went home: it opened nothing.
        assertTrue(opened.isEmpty())
        rule.onAllNodesWithText("Clear until 3 AM").assertCountEquals(0)
    }

    /** Just woken, the forecast is hours old: the brief comes up without it, and it comes in once there's a new one. */
    @Test fun theWeatherComesInOnceThereIsSome() {
        val s = HomeState()
        s.load(RuntimeEnvironment.getApplication())
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, object : Actions { override fun open(c: Card) {}; override fun amazonHome() {} }) }
        rule.mainClock.advanceTimeBy(500)
        s.brief = Brief.text(at(7, 45), null, sun, notes, null)
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodesWithText("Go to home").assertCountEquals(1)
        rule.onAllNodesWithText("Clear, 9° now · high 15°, low 6° · rain at 4 PM").assertCountEquals(0)
        rule.onAllNodesWithText("Clear until 3 AM").assertCountEquals(0)
        val woke = at(7, 45)
        s.brief = Brief.text(woke, wx(), sun, notes, null)
        rule.mainClock.advanceTimeBy(1500)
        rule.onAllNodesWithText("Clear, 9° now · high 15°, low 6° · rain at 4 PM").assertCountEquals(1)
        rule.onAllNodesWithText("Clear until 3 AM").assertCountEquals(1)
        assertEquals(woke.timeInMillis, s.brief!!.at)
    }

    /** It waits to be read: left alone, it stays. */
    @Test fun leftAloneItStays() {
        val s = HomeState()
        s.load(RuntimeEnvironment.getApplication())
        rule.mainClock.autoAdvance = false
        rule.setContent { Home(s, object : Actions { override fun open(c: Card) {}; override fun amazonHome() {} }) }
        rule.mainClock.advanceTimeBy(500)
        s.brief = Brief.text(at(7, 45), wx(), sun, notes, null)
        rule.mainClock.advanceTimeBy(30_000)
        assertNotNull(s.brief)
        s.shown = true
        assertFalse(s.idleDue(Long.MAX_VALUE))
    }
}
