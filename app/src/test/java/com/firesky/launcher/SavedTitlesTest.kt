package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Calendar

/** Bookmarks: what they keep, and what makes one step aside. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SavedTitlesTest {
    private val evening = Calendar.getInstance().apply {
        clear()
        set(2026, Calendar.MARCH, 4, 20, 10)
    }.timeInMillis
    private val s = HomeState().apply {
        apps = listOf("service", Kodi.PKG).map { AppEntry(it, it, Intent(), null, null, Color.Blue) }
    }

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
        assertEquals(0, s.saved.values.single().minutes)
        s.details = info
        val restored = HomeState().apply { load(ctx); apps = s.apps }
        assertEquals(22, restored.saved.values.single().minutes)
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
        assertEquals(listOf("t-w-abc"), s.tonight().map { it.key })
        s.watching = emptyList()
        assertEquals("service", s.tonight().single().pkg)
        s.apps = s.apps.filter { it.pkg != "service" }
        assertTrue(s.tonight().isEmpty())
    }

    /** Not interested takes the bookmark away. Skip tonight is how to set a saved film aside without losing it. */
    @Test fun skippingASavedFilmForTonightKeepsItsBookmark() {
        val ctx = RuntimeEnvironment.getApplication()
        s.load(ctx)
        movie(1, 22)
        movie(2, 30)
        s.toggleSaved(s.tonight().first { it.hideId == "title:m2" })
        val film = s.tonight().first { it.hideId == "title:m2" }
        assertTrue(film.saved)
        s.skipTonight(film)
        assertEquals(listOf("title:m1"), s.tonight().map { it.hideId })
        assertTrue("title:m2" in s.saved)
        assertTrue(s.hiddenCards.isEmpty())
        val restored = HomeState().apply { load(ctx); apps = s.apps; titles = s.titles; thumbs.putAll(s.thumbs) }
        assertTrue("title:m2" in restored.saved)
        assertEquals(listOf("title:m1"), restored.tonight().map { it.hideId })
        s.undoTonight()
        assertTrue(s.tonight().any { it.hideId == "title:m2" && it.saved })
    }
}
