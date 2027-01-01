package com.firesky.launcher

import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneLibraryTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val pkg = "com.netflix.ninja"
    private val apps = listOf(AppEntry(pkg, "Netflix", Intent(), null, null, Color.Gray))
    private val opened = mutableListOf<Card>()
    private val catalogue = PhoneCatalogue({ true }, { path, _ ->
        when (path) {
            "search/multi" -> JSONObject("""{"results":[{"media_type":"movie","id":1,"title":"Film"}]}""")
            "movie/2" -> JSONObject().put("title", "Found by ID")
            else -> JSONObject().put("watch/providers", JSONObject().put("results", JSONObject()
                .put(Prefs.region, JSONObject("""{"flatrate":[{"provider_id":8}]}"""))))
        }
    }, { mapOf("title:m1" to "https://www.netflix.com/title/42") }, { null })
    private var active: HomeState? = null
    private val api = PhoneActions(ctx, catalogue, { apps }, { Hdmi.Inputs() }, { active },
        Dispatchers.Unconfined, { _, c -> opened.add(c) })
    private fun state() = HomeState().apply { load(ctx); apps = this@PhoneLibraryTest.apps }
    private fun call(op: String, value: String = "") = runBlocking {
        api.handle(JSONObject().put("op", op).put("value", value)) { true }
    }
    private fun first(op: String, value: String = "") = call(op, value).getJSONArray("items").getJSONObject(0)
    private fun send(op: String, row: JSONObject) = assertTrue(call(op, row.getString("ref")).getBoolean("ok"))
    private fun film(n: Int) = Card("t-title:m$n", Kind.TITLE, pkg, "New", "Film $n", "", Color.Gray, hideId = "title:m$n")

    @Test fun phoneAndRemoteNeverOverwriteEachOtherEvenWithASecondState() {
        val old = state()
        val s = state()
        active = s
        val result = first("search", "film")
        send("save", result)
        assertEquals("Film", s.saved["title:m1"]?.title)
        old.toggleSaved(film(2))
        assertEquals(2, s.saved.size)
        assertEquals(2, call("saved").getJSONArray("items").length())
        send("remove", first("saved"))
        assertEquals(setOf("title:m1"), old.saved.keys)
        active = null
        send("open", first("saved"))
        assertEquals("https://www.netflix.com/title/42", opened.single().link)
        send("hide", result)
        assertTrue(old.saved.isEmpty())
        old.hide(film(3), null)
        assertEquals(setOf("title:m1", "title:m3"), state().hiddenCards)
        val hidden = call("hidden").getJSONArray("items")
        send("undo", List(2) { hidden.getJSONObject(it) }.single { it.getString("title") == "Film" })
        assertEquals(setOf("title:m3"), s.hiddenCards)
    }

    @Test fun undoingNotInterestedBringsTheBookmarkBackToo() {
        val s = state()
        active = s
        val result = first("search", "film")
        send("save", result)
        val kept = s.saved.getValue("title:m1")
        send("hide", result)
        assertTrue(s.saved.isEmpty())
        send("undo", result)
        assertEquals(kept, s.saved["title:m1"])
        assertTrue(s.hiddenCards.isEmpty())
        // Only what it took away: a title that wasn't saved doesn't become so.
        send("remove", result)
        send("hide", result)
        send("undo", result)
        assertTrue(s.saved.isEmpty())
    }

    @Test fun forYouUsesHomesActualSuggestionsAndUndoRestoresEligibility() {
        val s = state()
        active = s
        assertTrue(call("picks").getBoolean("invite"))
        s.titles = listOf(Tmdb.Item(1, true, "Film", true, pkg, "/art.jpg", 1.0, null))
        s.thumbs["t-title:m1"] = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).asImageBitmap()
        val pick = first("picks")
        assertEquals("New", pick.getString("reason"))
        send("open", pick)
        send("hide", pick)
        assertFalse(s.tonight().any { it.hideId == "title:m1" })
        send("undo", first("hidden"))
        assertTrue(s.tonight().any { it.hideId == "title:m1" })
        send("save", pick)
        assertEquals(0, call("picks").getJSONArray("items").length())
        send("like", pick)
        assertTrue(s.saved.isEmpty())
        assertTrue("title:m1" in s.saidCards)
        send("dislike", first("rated"))
        assertFalse(first("rated").getBoolean("liked"))
        send("unrate", first("rated"))
        assertTrue(Taste.all(ctx).isEmpty())
        assertTrue(s.saidCards.isEmpty())
    }

    @Test fun lessOfThisFollowsTheActualReasonAndCanBeUndoneWithoutHidingOrRating() {
        val s = state()
        active = s
        val director = Facts.Tag("director", "Wen Glasspool")
        val weight = Picks.Weight(director.id, director.name, director.role, 2f,
            mutableListOf(Picks.From("PRIVATE", "director", "", true)))
        s.pool = Picks.Pool(mapOf(director.id to weight), (1..2).map {
            Picks.Cand("title:m$it", "Forest $it", pkg, "", null, listOf(director), 7.0, 200)
        }, 0)
        for (n in 1..3) s.thumbs["t-title:m$n"] = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).asImageBitmap()
        s.titles = listOf(Tmdb.Item(3, true, "Feed", true, pkg, "/art.jpg", 1.0, null))
        val row = first("picks")
        assertTrue(row.getString("thumb").startsWith("data:image/jpeg;base64,"))
        assertTrue(row.getString("reason").contains(director.name))
        assertFalse(row.toString().contains("PRIVATE"))
        assertTrue(call("less", director.id).has("error"))
        send("less", row)
        assertEquals("Feed", first("picks").getString("title"))
        assertEquals(1, call("picks").getInt("reduced"))
        assertEquals(director.name, state().less[director.id])
        assertTrue(ctx.getSharedPreferences("dock", 0).getString("less", "")!!.contains(director.name))
        assertTrue(s.hiddenCards.isEmpty() && s.saidCards.isEmpty())
        val entry = first("reasons")
        assertEquals(director.name, entry.getString("title"))
        assertFalse(entry.toString().contains("PRIVATE"))
        active = null
        send("restore", entry)
        assertEquals(0, call("reasons").getJSONArray("items").length())
        assertTrue(s.less.isEmpty())
        active = s
        assertEquals(3, call("picks").getJSONArray("items").length())
        send("less", call("picks").getJSONArray("items").getJSONObject(2))
        assertEquals(2, call("picks").getJSONArray("items").length())
        send("restore", first("reasons"))
        assertEquals(3, call("picks").getJSONArray("items").length())
    }

    @Test fun infoUsesIssuedReferencesAndOnlyPassesTextAndTrailerAvailability() {
        val ref = first("search", "Film").getString("ref")
        val info = Details.Info("title:m1", "Film", "Moss <b>garden</b>", "2030", "G", "1 h",
            listOf("Comedy"), 7.7, 8, listOf("Mae"), "By Ren", "AbCd1234567")
        Details.keep(ctx, info)
        val response = call("info", ref)
        assertEquals(info.overview, response.getString("overview"))
        assertEquals("Mae", response.getString("cast"))
        assertEquals("Comedy", response.getString("genres"))
        assertFalse(response.getBoolean("trailer"))
        assertFalse(response.toString().contains("AbCd1234567"))
        assertFalse(response.toString().contains("https://"))
        assertTrue(call("info", info.key).has("error"))
        assertTrue(call("trailer", "https://invalid.example").has("error"))
        assertTrue(call("trailer", ref).has("error"))
    }

    @Test fun libraryWorksWithNoActivityAndAnExistingSave() {
        val old = SavedTitle("title:t22", "From before", pkg, null, "/old.jpg", 55, 1)
        ctx.getSharedPreferences("dock", 0).edit().putString("saved", SavedTitle.encode(listOf(old))).commit()
        assertEquals("From before", first("saved").getString("title"))
        val film = first("search", "film")
        send("open", film)
        send("save", film)
        assertEquals(2, call("saved").getJSONArray("items").length())
        send("remove", first("saved"))
        send("hide", film)
        send("undo", first("hidden"))
        send("dislike", film)
        send("like", first("rated"))
        send("unrate", first("rated"))
        val next = state()
        assertEquals(old, next.saved.values.single())
        assertTrue(next.hiddenCards.isEmpty())
        assertTrue(next.saidCards.isEmpty())
        assertEquals(1, opened.size)
    }

    @Test fun coldForYouUsesCachedTitlesAndRespectsRemoteActions() {
        Tmdb.forget(ctx)
        File(ctx.filesDir, "titles.json").writeText("""[{"id":1,"title":"Film","movie":true,"new":true,
            "pkg":"$pkg","art":"/poster.jpg","pop":3.2,"link":""}]""")
        File(ctx.filesDir, "art").mkdirs()
        File(ctx.filesDir, "art/poster.jpg").writeText("cached")
        try {
            assertEquals("Film", first("picks").getString("title"))
            val remote = state()
            remote.hide(film(1), null)
            assertEquals(0, call("picks").getJSONArray("items").length())
            send("undo", first("hidden"))
            assertEquals("Film", first("picks").getString("title"))
        } finally { Tmdb.forget(ctx) }
    }

    @Test fun allHiddenTitlesAreReachableAndRemakesHaveIndependentRatings() {
        val s = state()
        for (n in 1..15) s.setHidden("title:m$n", "Film $n", true)
        assertTrue(call("hidden").getBoolean("more"))
        val page = runBlocking { api.handle(JSONObject().put("op", "hidden").put("page", 1)) { true } }
        assertEquals(3, page.getJSONArray("items").length())
        assertFalse(page.getBoolean("more"))
        s.rate("title:m600", "Remake", pkg, true)
        s.rate("title:m601", "Remake", pkg, false)
        assertEquals(2, call("rated").getJSONArray("items").length())
        s.rate("title:m601", "Remake", pkg, null)
        assertTrue(first("rated").getBoolean("liked"))
    }

    @Test fun existingHiddenAndExplicitRatingsSurviveAndPrivateHistoryIsNeverListed() {
        ctx.getSharedPreferences("dock", 0).edit().putStringSet("cards", setOf("title:m2", "watch:PRIVATE")).commit()
        val watched = """{"t":"Film","p":"$pkg","max":1,"last":1,"ends":1,"k":"title:m1","said":-1,"at":1000}"""
        val history = """{"t":"PRIVATE","max":1,"last":1,"ends":1,"k":"title:m3","at":500}"""
        File(ctx.filesDir, "taste.json").writeText("[$watched,$history]")
        val s = state()
        val hidden = call("hidden")
        assertFalse(hidden.toString().contains("PRIVATE"))
        assertEquals("Found by ID", first("hidden").getString("title"))
        assertFalse(call("rated").toString().contains("PRIVATE"))
        assertFalse(first("rated").getBoolean("liked"))
        send("like", first("rated"))
        assertTrue(first("rated").getBoolean("liked"))
        send("unrate", first("rated"))
        val seen = Taste.all(ctx).single { it.key == "title:m1" }
        assertEquals(Taste.Verdict.FINISHED, Taste.verdict(seen, System.currentTimeMillis()))
        assertEquals(1000, seen.lastAt)
        assertTrue(s.saidCards.isEmpty())
        assertEquals(0, call("rated").getJSONArray("items").length())
    }
}
