package com.firesky.launcher

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PhoneSearchTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val netflix = "com.netflix.ninja"
    private fun app(pkg: String) = AppEntry(pkg, if (pkg == netflix) "Netflix" else pkg, Intent(), null, null, Color.Gray)
    private val apps = listOf(netflix, "extra", "secret", YOUTUBE).map(::app)
    private val s = HomeState().apply {
        apps = this@PhoneSearchTest.apps
        hiddenApps = setOf("secret")
        added = setOf("extra")
        order = listOf("extra", netflix)
        hdmi = Hdmi.preview("1:Xbox,2:Soundbar")
    }
    private val launched = mutableListOf<Card>()
    private var enabled = true
    private var down = false
    private var slow = ""
    private var offer = "flatrate"
    private val catalogue = PhoneCatalogue({ enabled }, { path, params ->
        check(!down && path != slow)
        if (path == "search/multi") {
            if (params["query"] == "none") JSONObject().put("results", JSONArray())
            else JSONObject("""{"results":[{"media_type":"movie","id":1,"title":"No app"},
                {"media_type":"person","id":5,"name":"Person"},
                {"media_type":"tv","id":2,"name":"<b>No HTML</b>","first_air_date":"2012-05-02","poster_path":"/a.jpg"},
                {"media_type":"movie","id":3,"title":"Film","release_date":"2020-01-01"}]}""")
        } else {
            val country = JSONObject().put(offer, JSONArray().put(JSONObject().put("provider_id", if (path == "movie/1") 999 else 8)))
            JSONObject().put("runtime", 90).put("watch/providers", JSONObject().put("results", JSONObject().put(Prefs.region, country)))
        }
    }, { mapOf("title:t2" to "https://www.netflix.com/title/234") }, { "data:image/jpeg;base64,AQ==" })
    private val api = PhoneActions(ctx, catalogue, { apps }, { s.hdmi }, { s }, Dispatchers.Unconfined,
        { _, c -> launched.add(c) }, { it == "test" })
    private fun call(op: String, value: String = "", allowed: Boolean = true) = runBlocking {
        api.handle(JSONObject().put("op", op).put("value", value)) { allowed }
    }

    @Test fun searchShortcutsUseVisibleDockOrderAndLocalIconsEvenWithoutAKey() {
        val image = Bitmap.createBitmap(144, 144, Bitmap.Config.ARGB_8888).asImageBitmap()
        val entries = apps.map { AppEntry(it.pkg, it.label, it.launch, null, image, it.hue) }
        val phone = PhoneActions(ctx, catalogue, { entries }, { s.hdmi }, { s }, Dispatchers.Unconfined)
        enabled = false
        fun get(op: String) = runBlocking { phone.handle(JSONObject().put("op", op)) { true } }
        val quick = get("search").getJSONArray("shortcuts")
        assertEquals("extra", quick.getJSONObject(0).getString("ref"))
        assertTrue(quick.length() in 1..4)
        assertFalse(quick.toString().contains("secret"))
        assertFalse(quick.toString().contains("input-"))
        val png = quick.getJSONObject(0).getString("icon")
        assertTrue(png.startsWith("data:image/png;base64,"))
        assertEquals(png, get("apps").getJSONArray("items").getJSONObject(0).getString("icon"))
    }

    @Test fun phoneCanSearchWithoutTmdbAndRechecksAppVisibilityBeforeOpening() {
        enabled = false
        val opened = mutableListOf<String>()
        val search = AppSearch(ctx, canSearch = { false }, open = { pkg, words -> opened.add("$pkg/$words") })
        var active: HomeState? = null
        var reads = 0
        val phone = PhoneActions(ctx, catalogue, { reads++; apps }, { error("No HDMI needed") },
            { active }, Dispatchers.Unconfined, appSearch = search)
        fun ask(op: String, value: String = "", ref: String = "") = runBlocking {
            phone.handle(JSONObject().put("op", op).put("ref", ref).put("value", value)) { true }
        }
        val list = ask("searchTargets")
        assertTrue(ask("searchTargets", list.getString("revision")).getBoolean("unchanged"))
        assertEquals(1, reads)
        val target = list.getJSONArray("items").getJSONObject(0).getString("ref")
        active = s
        s.hiddenApps = setOf(YOUTUBE)
        assertTrue(ask("appSearch", "Hidden", target).has("error"))
        assertTrue(ask("searchTargets").getJSONArray("items").length() == 0)
        s.hiddenApps = emptySet()
        val fresh = ask("searchTargets").getJSONArray("items").getJSONObject(0).getString("ref")
        assertTrue(ask("appSearch", "Tides", fresh).getBoolean("ok"))
        assertEquals(listOf("$YOUTUBE/Tides"), opened)
    }

    @Test fun installedFirstHonestLinksAndNoClientChosenIntents() {
        val response = call("search", "film")
        val items = response.getJSONArray("items")
        assertEquals(3, items.length())
        val show = items.getJSONObject(0)
        assertEquals("<b>No HTML</b>", show.getString("title"))
        assertEquals("2012", show.getString("year"))
        assertEquals("Show", show.getString("kind"))
        assertTrue(show.getString("poster").startsWith("data:image/"))
        assertEquals("Open on TV", show.getString("open"))
        assertEquals("Open Netflix", items.getJSONObject(1).getString("open"))
        assertFalse(items.getJSONObject(2).has("open"))
        assertTrue(response.getBoolean("youtube"))
        assertTrue(call("open", show.getString("ref")).getBoolean("ok"))
        assertEquals("https://www.netflix.com/title/234", launched.single().link)
        assertTrue(call("open", "https://invalid.example").has("error"))
        assertTrue(call("youtube", "test").getBoolean("ok"))
        assertFalse(show.toString().contains("https://"))
    }

    @Test fun unavailableTitleCanBeSavedButNeverLaunched() {
        val r = call("search", "film").getJSONArray("items").getJSONObject(2).getString("ref")
        assertTrue(call("save", r).getBoolean("ok"))
        val saved = call("saved").getJSONArray("items").getJSONObject(0)
        assertEquals("No app", saved.getString("title"))
        assertFalse(saved.has("open"))
        assertTrue(call("open", saved.getString("ref")).has("error"))
        assertTrue(launched.isEmpty())
        assertEquals(s.saved, SavedTitle.decode(SavedTitle.encode(s.saved.values)))
    }

    @Test fun missingKeyEmptyResultsAndServiceFailureAreDifferent() {
        enabled = false
        assertTrue(call("search", "test").getString("error").contains("New and Trending"))
        assertTrue(call("apps").getJSONArray("items").length() > 0)
        enabled = true
        assertEquals(0, call("search", "none").getJSONArray("items").length())
        down = true
        assertTrue(call("search", "film").getString("error").contains("TMDB"))
    }

    @Test fun oneSlowLookupKeepsTheOthersAndDoesntSayTheTitleIsMissing() {
        slow = "movie/3"
        val items = call("search", "film").getJSONArray("items")
        val row = (0 until items.length()).map(items::getJSONObject).single { it.getString("title") == "Film" }
        assertEquals(3, items.length())
        assertEquals("Couldn’t check your apps", row.getString("service"))
        assertFalse(row.has("open"))
        assertEquals("Netflix", items.getJSONObject(0).getString("service"))
    }

    @Test fun aRentalSaysSo() {
        offer = "rent"
        assertEquals("Netflix, to rent or buy", call("search", "film").getJSONArray("items").getJSONObject(0).getString("service"))
    }

    @Test fun searchShowsWhatsAlreadySavedRatedOrHidden() {
        fun row(title: String) = call("search", "film").getJSONArray("items").let { a -> (0 until a.length()).map(a::getJSONObject).single { it.getString("title") == title } }
        assertFalse(row("Film").has("mark"))
        call("save", row("Film").getString("ref"))
        assertEquals("saved", row("Film").getString("mark"))
        call("hide", row("Film").getString("ref"))
        assertEquals("hidden", row("Film").getString("mark"))
        call("undo", row("Film").getString("ref"))
        call("like", row("Film").getString("ref"))
        assertEquals("rated", row("Film").getString("mark"))
    }

    @Test fun appsFollowTheDockAndLaunchOnlyVisibleCurrentTargets() {
        // A build of your own can always show a PlayStation, by its local.properties.
        Prefs.init(ctx)
        Prefs.set(Prefs.PS5, "0")
        val items = call("apps").getJSONArray("items")
        assertEquals(listOf("extra", "Netflix", YOUTUBE, "Xbox"), List(items.length()) { items.getJSONObject(it).getString("title") })
        assertTrue(call("app", items.getJSONObject(3).getString("ref")).getBoolean("ok"))
        assertEquals(1, launched.single().port)
        assertTrue(call("app", "secret").has("error"))
        assertTrue(call("app", netflix, false).has("error"))
        s.hiddenApps += netflix
        assertTrue(call("app", netflix).has("error"))
        assertEquals(1, launched.size)
    }
}
