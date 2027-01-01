package com.firesky.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ServiceLinksTest {
    @Test fun mixedServicesShareOneSearchAndOneEntityFetchAndNeverBorrowLinks() {
        val disney = "com.disney.disneyplus"
        val peacock = "com.peacocktv.peacockandroid"
        val paramount = "com.cbs.ott"
        assertEquals(disney, Tmdb.pkgOf(337))
        for (id in listOf(386, 387)) assertEquals(peacock, Tmdb.pkgOf(id))
        for (id in listOf(531, 2303, 2616)) assertEquals(paramount, Tmdb.pkgOf(id))
        for (channel in listOf(582,633,2553)) assertNull(Tmdb.pkgOf(channel))
        val packages = listOf(disney, peacock, paramount, "com.netflix.ninja", "com.amazon.firebat",
            "com.apple.atve.amazon.appletv", "com.hulu.plus", "com.hbo.hbonow")
        fun title(pkg: String, film: Boolean = true) = Tmdb.Item(if (film) 9 else 10, film, "Frost", false, pkg, "", 1.0, null)
        val items = packages.flatMap { listOf(title(it), title(it, false)) }
        fun claim(value: String) = JSONArray().put(JSONObject().put("mainsnak", JSONObject()
            .put("datavalue", JSONObject().put("value", value))))
        val id = "entity-e0a9fee4-2959-4077-ad8c-8fab4fd6e4d1"
        val film = JSONObject().put("P4947", claim("9")).put("P13902", claim(id))
            .put("P11815", claim("movies/frost")).put("P1874", claim("123")).put("P13147", claim("unconfirmed"))
        val show = JSONObject().put("P4983", claim("10")).put("P11815", claim("tv/frost"))
            .put("P13902", claim("../bad")).put("P8055", claim("TV10"))
        val calls = mutableListOf<String>()
        val links = Tmdb.serviceLinks(items) { url ->
            calls += url
            if (calls.size == 1) JSONObject("""{"query":{"search":[{"title":"Q1"},{"title":"Q2"}]}}""")
            else JSONObject().put("entities", JSONObject().put("Q1", JSONObject().put("claims", film))
                .put("Q2", JSONObject().put("claims", show)))
        }
        assertEquals(2, calls.size)
        assertTrue(calls.first().contains("P4947") && calls.first().contains("P4983"))
        assertTrue(calls.last().contains("wbgetentities"))
        assertEquals("https://www.disneyplus.com/browse/$id", links[disney + "title:m9"])
        assertEquals("https://www.peacocktv.com/stream-movies/frost", links[peacock + "title:m9"])
        assertEquals("https://www.peacocktv.com/stream-tv/frost", links[peacock + "title:t10"])
        assertEquals("https://www.netflix.com/title/123", links["com.netflix.ninja" + "title:m9"])
        assertNull(links[disney + "title:t10"])
        assertNull(links[paramount + "title:m9"])
        assertNull(links["com.netflix.ninja" + "title:t10"])
    }

    /** Wikidata's "no" comes as a plain answer with an error inside, and must not read as "has no link". */
    @Test fun answersAreKeptAndARefusalIsAskedAgainWithoutForgettingWhatWasFound() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        Links.init(ctx)
        Links.forget()
        val netflix = "com.netflix.ninja"
        fun film(id: Int) = Tmdb.Item(id, true, "Frost $id", false, netflix, "", 1.0, null)
        fun ids(url: String) = Regex("P4947(?:=|%3D)(\\d+)").findAll(url).map { it.groupValues[1].toInt() }.toList()
        val asked = mutableListOf<Int>()
        var refusing = true
        var found = emptyList<Int>()
        fun answer(url: String): JSONObject {
            if ("list=search" in url) {
                found = ids(url); asked += found
                if (refusing) return JSONObject("""{"error":{"code":"ratelimited","info":"wait"}}""")
                return JSONObject().put("query", JSONObject().put("search", JSONArray(found.map { JSONObject().put("title", "Q$it") })))
            }
            fun claim(v: String) = JSONArray().put(JSONObject().put("mainsnak", JSONObject().put("datavalue", JSONObject().put("value", v))))
            return JSONObject().put("entities", JSONObject().apply {
                for (id in found) put("Q$id", JSONObject().put("claims", JSONObject().put("P4947", claim("$id")).apply { if (id % 2 == 1) put("P1874", claim("80$id")) }))
            })
        }
        try {
            assertTrue(Tmdb.serviceLinks(listOf(film(1), film(2)), request = ::answer).isEmpty())
            assertTrue(Tmdb.owing)
            assertNull(Links.known(netflix + "title:m1"))
            refusing = false
            val got = Tmdb.serviceLinks(listOf(film(1), film(2)), request = ::answer)
            assertEquals(mapOf(netflix + "title:m1" to "https://www.netflix.com/title/801"), got)
            asked.clear()
            // Another day's list: only the new title is asked about, by Home and by a phone alike.
            assertEquals(2, Tmdb.serviceLinks(listOf(film(1), film(2), film(3)), request = ::answer).size)
            assertEquals(listOf(3), asked)
            assertEquals("https://www.netflix.com/title/803", Links.to(netflix, "title:m3"))
            assertNull(Links.to(netflix, "title:m2"))
            assertEquals(1, Tmdb.serviceLinks(listOf(film(1)), quick = true, request = ::answer).size)
            assertEquals(listOf(3), asked)
            // One with no link is asked about again in a week, and a found one isn't.
            ctx.getSharedPreferences("links", 0).edit().putString(netflix + "title:m2", "${System.currentTimeMillis() / 86_400_000L - 8}|")
                .putString(netflix + "title:m1", "${System.currentTimeMillis() / 86_400_000L - 8}|https://www.netflix.com/title/801").commit()
            Tmdb.serviceLinks(listOf(film(1), film(2)), request = ::answer)
            assertEquals(listOf(3, 2), asked)
        } finally { Links.forget() }
    }
}
