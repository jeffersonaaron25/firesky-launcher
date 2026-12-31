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
}
