package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FinishByTest {
    private val evening = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.MARCH, 4, 20, 10)
    }.timeInMillis
    private val s = HomeState().apply {
        apps = listOf("service", Kodi.PKG).map { AppEntry(it, it, Intent(), null, null, Color.Blue) }
    }

    private fun episode(id: String, progress: Long, duration: Long, episode: Int = 4) =
        Watching.Item("service", id, "Northbound", 2, episode, null, "resume", evening + 5000,
            "page", progress, duration, evening)

    private fun movie(id: Int, minutes: Int) {
        val title = Tmdb.Item(id, true, "Film $id", true, "service", "poster", 1000.0 - id, null)
        s.titles += title
        s.thumbs["t-${title.key}"] = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImageBitmap()
        s.details += title.key to Details.Info(title.key, title.title, "", "", "", "", emptyList(),
            0.0, 0, emptyList(), "", null, minutes)
    }

    @Test fun cachedDetailsAndArtworkStayWithASavedTitleWhenTheFeedRotates() {
        val ctx = RuntimeEnvironment.getApplication()
        s.load(ctx)
        movie(1, 22)
        val card = s.tonight().single()
        Details.keep(ctx, s.details.getValue("title:m1"))
        val image = java.io.File(ctx.filesDir, "art/poster")
        image.parentFile!!.mkdirs()
        image.outputStream().use {
            Bitmap.createBitmap(32, 18, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        s.toggleSaved(card)
        val restored = HomeState().apply { load(ctx); apps = s.apps }
        assertEquals("poster", restored.backdrop(restored.tonight().single()))
        kotlinx.coroutines.runBlocking { restored.restoreSaved(ctx) }
        assertEquals("Film 1", restored.details["title:m1"]?.title)
        assertEquals(32, restored.thumbs["t-title:m1"]?.width)
    }

    @Test fun savingBeforeInfoArrivesKeepsTheRuntimeOnceKnown() {
        val ctx = RuntimeEnvironment.getApplication()
        s.load(ctx)
        movie(1, 22)
        val info = s.details
        s.details = emptyMap()
        s.toggleSaved(s.tonight().single())
        assertTrue(s.choices().isEmpty())
        s.details = info
        val restored = HomeState().apply { load(ctx); apps = s.apps }
        assertEquals(22 * 60_000L, restored.choices().single().ms)
        restored.showInfo(restored.tonight().single())
        assertEquals(22, restored.detail!!.info.minutes)
        assertEquals("22 min", restored.detail!!.info.length)
    }

    @Test fun aSavedFilmKeepsItsServiceAndOnlyStepsAsideForTheSamePage() {
        movie(1, 22)
        val film = s.tonight().single().copy(link = "page")
        s.toggleSaved(film)
        s.titles = listOf(Tmdb.Item(1, true, "Film 1", true, Kodi.PKG, "art", 90.0, "other"))
        assertEquals("page", s.tonight().single().link)
        s.watching = listOf(Watching.Item("service", "abc", "Film 1", null, null, null, null, 0, "page",
            60_000, 22 * 60_000L, evening))
        assertEquals(listOf("t-w-abc"), s.choices().map { it.card.key })
        s.watching = emptyList()
        assertEquals("service", s.choices().single().card.pkg)
        s.apps = s.apps.filter { it.pkg != "service" }
        assertTrue(s.tonight().isEmpty())
    }

    @Test fun aSavedSeriesIsNeverTimedFromAnEpisodeAverage() {
        movie(1, 22)
        val card = s.tonight().single().copy(key = "t-title:t1", hideId = "title:t1")
        s.titles = emptyList()
        s.details = mapOf("title:t1" to Details.Info("title:t1", "Series", "", "", "", "", emptyList(),
            0.0, 0, emptyList(), "", null, 22))
        s.toggleSaved(card)
        assertTrue(s.tonight().single().saved)
        assertTrue(s.choices().isEmpty())
    }

    @Test fun warmingWrapsAndSkipsAnythingThatWontFitTheSelectedTime() {
        val choices = listOf(20, 60, 30, 10, 70).map { length ->
            Choice(Card("test-$length", Kind.TITLE, "service", "", "Film", "", Color.Blue), length * 60_000L)
        }
        val f = FinishBy(choices, evening)
        assertEquals(listOf(choices[0], choices[2], choices[3]), f.nearby(evening))
        f.choose(3, evening)
        assertEquals(listOf(choices[0], choices[1], choices[3]), f.nearby(evening))
        f.cycle(evening, previous = true)
        assertEquals(listOf(choices[3], choices[0], choices[2]), f.nearby(evening))
        // Once nothing fits, it's the first match at the next time that has one.
        assertEquals(listOf(choices[3]), f.nearby(f.deadline))
    }

    @Test fun exactBoundaryIncludesThreeMinutesToGetStartedButNeverRoundsDown() {
        s.watching = listOf(episode("a", 180_000, 3_000_000))
        val f = FinishBy(s.choices(), evening)
        assertEquals(evening + 50 * 60_000, f.deadline)
        assertEquals("t-w-a", f.selected?.card?.key)
        assertFalse(f.selected!!.fits(evening + 1, f.deadline))
        assertNull(FinishBy(s.choices(), evening + 1).selected)
    }

    @Test fun choosingAcrossMidnightUsesTheLocalClockAndAnAbsoluteDeadline() {
        val late = evening + 210 * 60_000
        val f = FinishBy(emptyList(), late)
        assertEquals(late + 50 * 60_000, f.deadline)
        Prefs.init(RuntimeEnvironment.getApplication())
        try {
            Prefs.set(Prefs.CLOCK, "12")
            assertEquals("12:30 AM", timeAt(f.deadline))
            Prefs.set(Prefs.CLOCK, "24")
            assertEquals("0:30", timeAt(f.deadline))
        } finally { Prefs.forget() }
    }

    @Test fun bareProgressAndBadMeasurementsCannotBecomeARecommendation() {
        s.resume = Resume.Info("service", 60_000, 600_000, evening)
        s.kodi = Kodi.Item("Movie", "file", 50.0, Double.NaN, evening)
        assertTrue(s.choices().isEmpty())
        for ((pos, total) in listOf(0L to 0L, -20L to 50_000L, 10_000L to 10_000L, 20_000L to 10_000L)) {
            s.watching = listOf(episode("a", pos, total))
            assertTrue(s.choices().isEmpty())
        }
    }

    @Test fun canFindACachedShortFilmBeyondTheRowWithoutOfferingHiddenOrSeenFilms() {
        for (i in 1..12) movie(i, if (i < 10) 120 else 22)
        s.hiddenCards = setOf("title:m10")
        s.saidCards = setOf("title:m11")
        val initial = s.tonight()
        assertFalse(initial.any { it.key == "t-title:m12" })
        val f = FinishBy(s.choices(), evening)
        assertEquals("t-title:m12", f.selected?.card?.key)
        assertNull(f.position(evening))
        assertEquals(initial, s.tonight())
        s.hiddenApps = setOf("service")
        assertTrue(s.choices().isEmpty())
    }

    @Test fun onlyTheRemainingPartOfTheMostRecentFileCountsAndCyclingWraps() {
        s.watching = listOf(episode("a", 120_000, 1_380_000))
        s.kodi = Kodi.Item("Movie", "file", 3670.0, 5400.0, evening + 1)
        movie(1, 25)
        val f = FinishBy(s.choices(), evening)
        assertEquals(1_730_000L, f.selected?.ms)
        assertEquals("t-kodi", f.selected?.card?.key)
        f.cycle(evening)
        assertEquals("t-w-a", f.selected?.card?.key)
        f.cycle(evening)
        assertEquals("t-title:m1", f.selected?.card?.key)
        f.cycle(evening)
        assertEquals("t-kodi", f.selected?.card?.key)
        f.choose(0, evening)
        assertNull(f.selected)
        assertEquals(1, f.later(evening))
    }

    @Test fun changingTimeKeepsTheSameFilmUntilItNoLongerFits() {
        movie(1, 55)
        movie(2, 10)
        movie(3, 30)
        val f = FinishBy(s.choices(), evening)
        f.cycle(evening)
        val chosen = f.selected!!
        assertEquals("t-title:m3", chosen.card.key)
        assertEquals("2 of 2", f.position(evening))
        f.choose(3, evening) // A longer film now fits ahead of both matches.
        assertEquals(chosen, f.selected)
        assertEquals("3 of 3", f.position(evening))
        f.choose(1, evening)
        assertEquals(chosen, f.selected)
        assertEquals("2 of 2", f.position(evening))
        f.choose(0, evening)
        assertEquals("t-title:m2", f.selected?.card?.key)
        assertNull(f.position(evening))
    }

    @Test fun upAndDownWrapPastLongFilmsAndSkipTitlesAsTheyRunOutOfTime() {
        movie(1, 10)
        movie(2, 95)
        movie(3, 47)
        movie(4, 15)
        val f = FinishBy(s.choices(), evening)
        assertEquals("1 of 3", f.position(evening))
        assertTrue(f.cycle(evening, previous = true))
        assertEquals("t-title:m4", f.selected?.card?.key)
        assertEquals("3 of 3", f.position(evening))
        assertTrue(f.cycle(evening, previous = true))
        assertEquals("t-title:m3", f.selected?.card?.key)
        assertNull(f.position(evening + 1))
        assertFalse(f.cycle(evening + 1))
        assertEquals("t-title:m3", f.selected?.card?.key)
        f.choose(2, evening + 1)
        assertEquals("1 of 2", f.position(evening + 1))
        assertTrue(f.cycle(evening + 1))
        assertEquals("t-title:m4", f.selected?.card?.key)
        assertTrue(f.cycle(evening + 1, previous = true))
        assertEquals("t-title:m1", f.selected?.card?.key)
    }

    @Test fun replacementUsesTheChosenDeadlineAndNeedsAFreshPress() {
        movie(1, 55)
        movie(2, 10)
        movie(3, 15)
        val f = FinishBy(s.choices(), evening)
        s.finishBy = f
        f.choose(3, evening)
        assertEquals("t-title:m2", f.selected?.card?.key)
        s.hiddenCards = setOf("title:m2")
        f.confirm(s, evening) { error("Replacement inherited the original press") }
        val refreshed = s.finishBy!!
        assertEquals(f.deadline, refreshed.deadline)
        assertEquals("t-title:m1", refreshed.selected?.card?.key)
        assertEquals("1 of 2", refreshed.position(evening))
    }

    @Test fun retryUsesTheRenewedPlaybackActionAndStaysOnTheSamePickUntilSuccess() {
        s.watching = listOf(episode("a", 180_000, 600_000))
        val f = FinishBy(s.choices(), evening)
        s.finishBy = f
        var succeed = false
        val opened = mutableListOf<String?>()
        val act = object : Actions {
            override fun amazonHome() {}
            override fun open(c: Card) {
                s.tryLaunch(c) { opened += s.playback(c, evening + 10_000).link; succeed }
            }
        }
        f.confirm(s, evening + 10_000, act::open)
        assertEquals(f, s.finishBy)
        assertFalse(s.launchPending)
        succeed = true
        f.confirm(s, evening + 11_000, act::open)
        assertNull(s.finishBy)
        assertEquals(listOf("page", "page"), opened)
    }

    @Test fun aReusedKeyDoesNotAuthoriseAnotherEpisodeOrKodiFile() {
        s.watching = listOf(episode("a", 0, 600_000))
        val before = s.choices().single()
        s.watching = listOf(episode("a", 0, 600_000, 5))
        assertFalse(before.sameAs(s.choices().single()))
        s.watching = emptyList()
        s.kodi = Kodi.Item("Movie", "file1", 0.0, 1500.0, evening)
        val movie = s.choices().single()
        s.kodi = Kodi.Item("Movie", "file2", 0.0, 1500.0, evening)
        assertFalse(movie.sameAs(s.choices().single()))
    }

    @Test fun spareTimeAgreesWithTheVisibleClockEvenHalfwayThroughAMinute() {
        s.watching = listOf(episode("a", 180_000, 2_700_000))
        val now = evening + 30_000
        val f = FinishBy(s.choices(), now)
        assertEquals(evening + 50 * 60_000, f.deadline)
        assertEquals(8L, f.selected!!.spareMinutes(now, f.deadline))
    }

    @Test fun homeWakeAndIdleDropThePreviewAndPendingOk() {
        movie(1, 20)
        for (leave in listOf(s::home, s::woke, s::goIdle)) {
            s.finishBy = FinishBy(s.choices(), evening).apply { armed = Key.DirectionCenter }
            leave()
            assertNull(s.finishBy)
        }
    }
}
