package com.firesky.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.lang.management.ManagementFactory

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class PickRefreshTest {
    private val ctx = RuntimeEnvironment.getApplication()

    @Test fun nativeTitlesKeepLettersAndVowelSignsAcrossMatchingAndHistory() {
        val words = listOf("किरण", "தென்றல்", "చిత్రం", "മഴ", "கல்", "கால்", "दिल 2", "दिन 2")
        assertEquals(words.size, words.map(Facts::norm).filter(String::isNotEmpty).distinct().size)
        assertEquals(Facts.norm("Amélie"), Facts.norm("amelie"))
        assertEquals("pokemon 2 the movie", Facts.norm("  Pokémon 2: The Movie! "))
        assertEquals("law and order", Facts.norm("Law & Order"))
        Prefs.init(ctx)
        Prefs.set(Prefs.TMDB, "fixture")
        val search = Facts.search
        try {
            Facts.search = { _, _ -> JSONObject("""{"results":[{"id":1,"title":"கல்"},{"id":2,"original_title":"கால்"}]}""") }
            assertEquals("title:m2", Facts.match(ctx, "கால்", false))
            assertEquals("title:m1", Facts.match(ctx, "கல்", false))
        } finally { Facts.search = search; Prefs.forget() }
    }

    @Test fun repeatedLanguageCanFindAFilmOnLocalAppsButCountryAloneCannot() {
        Facts.forget(ctx)
        val doc = JSONObject("""{"title":"Fogmill","original_language":"ml","origin_country":["IN"]}""")
        fun liked(index: Int) = Picks.Watched(Facts.parse("title:m$index", doc, true, "US"),
            Taste.Verdict.FINISHED, false, 0)
        assertTrue(Picks.profile(listOf(liked(1)), 0).isEmpty())
        val profile = Picks.profile(listOf(liked(1), liked(2)), 0)
        assertTrue(profile.getValue("l:ml").w > profile.getValue("c:IN").w)
        fun candidate(id: Int, lang: String) = Picks.Cand("title:m$id", "Cloud $id", "app", "", null,
            listOf(Facts.Tag("language", lang), Facts.Tag("country","IN")), 7.0, 90)
        val ranked = Ranking.prepare(profile, listOf(candidate(4, "ta"), candidate(3, "ml")))
        assertTrue(ranked.first().eligible)
        assertFalse(ranked.last().eligible)
        assertNull(ranked.last().reason)
        val pick = Ranking.row(ranked, null, 1, emptySet(), { true }, 1, emptySet()).single()
        assertEquals("l:ml", pick.reasonId)
        assertTrue(pick.why.contains("Malayalam"))
        var calls = 0
        repeat(2) {
            val ids = Facts.discover(ctx, emptyList(), emptyList(), listOf(8), listOf("ml", "te", "ta")) { path, args ->
                calls++
                assertEquals("discover/movie", path)
                assertTrue(args["with_original_language"] in listOf("ml", "te"))
                assertEquals(Prefs.region, args["watch_region"])
                assertEquals("8", args["with_watch_providers"])
                JSONObject("""{"results":[{"id":3}]}""")
            }
            assertEquals(listOf("title:m3"), ids)
        }
        assertEquals(2, calls)
    }

    /** These tests run on a computer, which accepts patterns that stop the app on a TV as soon as the class loads. */
    @Test fun noPatternNamesAScriptInAWayAndroidRefuses() {
        val files = java.io.File("src/main/java").walk().filter { it.extension == "kt" }.toList()
        assertTrue(files.size > 50)
        assertEquals(emptyList<String>(), files.filter { f -> Regex("""\\[pP]\{(Is|In|java)""").containsMatchIn(f.readText()) }.map { it.name })
    }

    @Test fun watchingFilmsInEnglishDoesNotMakeEveryEnglishFilmAPick() {
        fun liked(index: Int, language: String) = Picks.Watched(Facts.parse("title:m$index",
            JSONObject("""{"title":"Liked $index","original_language":"$language"}"""), true, "US"), Taste.Verdict.TWICE, false, 0)
        val profile = Picks.profile((1..6).map { liked(it, "en") } + listOf(liked(7, "ta"), liked(8, "ta")), 0)
        assertNull(profile["l:en"])
        assertNotNull(profile["l:ta"])
        val other = Picks.Cand("title:m9", "Fogmill", "app", "", null, listOf(Facts.Tag("language", "en")), 7.0, 90)
        assertFalse(Ranking.prepare(profile, listOf(other)).single().eligible)
    }

    @Test fun budgetSurvivesFeedbackAndRestartsAndResetsOnTheNextViewingDay() {
        val first = PickLookups(ctx, 200)
        repeat(40) { assertTrue(first.take()) }
        val again = PickLookups(ctx, 200)
        repeat(30) { assertTrue(again.take()) }
        assertFalse(first.take())
        assertFalse(PickLookups(ctx, 200).take())
        assertEquals(70, PickLookups(ctx, 201).remaining)
    }

    @Test fun personAndThemeIdsRoundTripAndDiscoveryIsRegionalAndWeekly() {
        Facts.forget(ctx)
        val doc = JSONObject("""{"title":"Fogmill","credits":{"crew":[{"job":"Director","name":"Ivo Skypond","id":44}],
            "cast":[{"name":"Fen Lightquay","id":55}]},"keywords":{"keywords":[{"name":"tin cliffs","id":83}]}}""")
        Facts.keep(ctx, Facts.parse("title:m1", doc, true, "US"))
        Facts.flush(ctx)
        assertEquals(listOf(44,55,83), Facts.cached(ctx, "title:m1")!!.tags.map { it.tmdbId })
        val calls = mutableListOf<String>()
        fun ask(providers: List<Int>) = Facts.discover(ctx, listOf(44), listOf(83), providers) { path, args ->
            calls += path
            if (path.startsWith("person")) {
                assertEquals("person/44/tv_credits", path)
                JSONObject("""{"cast":[{"id":82},{"id":91,"adult":true}]}""")
            } else {
                assertEquals("8|15", args["with_watch_providers"])
                assertEquals(Prefs.region, args["watch_region"])
                assertTrue(args["with_people"] == "44" || args["with_keywords"] == "83")
                JSONObject("""{"results":[{"id":72}]}""")
            }
        }
        assertTrue(ask(emptyList()).isEmpty())
        val ids = ask(listOf(15,8))
        assertEquals(setOf("title:m72", "title:t72", "title:t82"), ids.toSet())
        assertEquals(ids, ask(listOf(8,15)))
        assertEquals(4, calls.size)
        val file = File(ctx.filesDir, "facts-extra.json")
        val cache = JSONObject(file.readText())
        cache.keys().forEach { cache.getJSONObject(it).put("at", System.currentTimeMillis() - 8 * 86_400_000L) }
        file.writeText(cache.toString())
        ask(listOf(8,15))
        assertEquals(8, calls.size)
    }

    /** Waking before the network does mustn't cost the day its lookups, or count as the day's refresh. */
    @Test fun aRefreshWithoutANetworkCostsNothingAndIsTriedAgain() {
        Prefs.init(ctx)
        Prefs.set(Prefs.TMDB, "fixture")
        Taste.init(ctx)
        Taste.forget(ctx); Picks.forget(ctx); Facts.forget(ctx)
        val search = Facts.search
        var asked = 0
        try {
            val now = System.currentTimeMillis()
            val history = JSONArray()
            for (n in 1..12) history.put(JSONObject().put("t", "Unmet Harbour $n").put("p", "fixture").put("at", now).put("first", now)
                .put("max", 1.0).put("last", 1.0).put("ends", 1))
            File(ctx.filesDir, "taste.json").writeText(history.toString())
            Facts.search = { _, _ -> asked++; throw java.net.UnknownHostException("offline") }
            Picks.refresh(ctx, emptyList(), setOf("fixture"), emptyMap(), emptySet())
            assertEquals(3, asked)
            assertEquals(70, PickLookups(ctx).remaining)
            assertTrue(Picks.stale(ctx))
            // TMDB answering that it has no such title is a lookup like any other, and the day is done.
            Facts.search = { _, _ -> asked++; JSONObject("{\"results\":[]}") }
            Picks.refresh(ctx, emptyList(), setOf("fixture"), emptyMap(), emptySet())
            assertEquals(3 + 12, asked)
            assertEquals(58, PickLookups(ctx).remaining)
            assertFalse(Picks.stale(ctx))
        } finally {
            Facts.search = search
            Picks.forget(ctx); Facts.forget(ctx); Taste.forget(ctx); Prefs.forget()
            ctx.getSharedPreferences("pick-lookups", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @Test fun chatShowsDontCrowdOutAnActorsOwnWork() {
        Facts.forget(ctx)
        val shows = Facts.discover(ctx, listOf(7), emptyList(), listOf(8)) { path, _ ->
            if (path.startsWith("person")) JSONObject("""{"cast":[{"id":1,"popularity":900,"genre_ids":[10767]},
                {"id":2,"popularity":800,"genre_ids":[35],"character":"Self - Guest"},{"id":3,"popularity":4,"genre_ids":[18],"character":"Mara"}]}""")
            else JSONObject("{\"results\":[]}")
        }
        assertEquals(listOf("title:t3"), shows)
    }

    @Test fun theDaysRowStaysPutWhileItsWeatherPickFollowsTheSky() {
        val info = Facts.Info("title:m1", "Tin Road", 2025, listOf(Facts.Tag("director", "Miri Driftpond")),
            emptyList(), emptyList(), 0, 8.0, 250, 7.0, null, 0)
        val history = listOf(Picks.Watched(info, Taste.Verdict.LIKED, false, 0))
        val titles = (2..10).map {
            Picks.Cand("title:m$it", "Echo Ridge $it", "bay", "", null, info.tags, 7.9, 500,
                skies = setOf(if (it == 3) "snow" else "night"))
        }
        val pool = Picks.Pool(Picks.profile(history, 0), titles, 0, 18)
        val back = Picks.fromJson(Picks.toJson(pool))
        fun row(p: Picks.Pool, sky: String?, week: Int) = Picks.row(p, sky, 9, emptySet(), { true }, week)
        fun List<Picks.Pick>.rest(vararg gone: String) = map { it.cand.key }.filter { it !in gone }
        val dry = row(pool, null, 18)
        assertTrue(dry.none { it.why.contains("outside") || it.why.contains("Stars out") })
        val snow = row(pool, "snow", 18)
        assertEquals("For the snow", snow[1].tag)
        val snowy = snow[1].cand.key
        // It stops snowing, and nothing says it still is. The week is the day's own.
        val night = row(back, "night", 19)
        assertEquals("For a clear night", night[1].tag)
        assertTrue(night.none { it.tag == "For the snow" })
        val starry = night[1].cand.key
        assertEquals(dry.first().cand.key, snow.first().cand.key)
        assertEquals(dry.first().cand.key, night.first().cand.key)
        assertEquals(dry.rest(snowy, starry), snow.rest(snowy, starry))
        assertEquals(dry.rest(snowy, starry), night.rest(snowy, starry))
        val lines = Picks.comparison(history, pool, "snow", 18)
        assertTrue(lines.isNotEmpty() && lines.all { it.contains("1.16") && it.contains("|  current") })
    }

    /** Repeatable, warm-cache refresh. Invented apps have no network provider or link resolver.
     * Includes seed, fact parsing, candidate gathering, scoring, and the on-disk pool. */
    @Test fun cachedRefreshCost() {
        Prefs.init(ctx)
        Prefs.set(Prefs.TMDB, "fixture")
        Taste.init(ctx)
        Taste.forget(ctx)
        Picks.forget(ctx)
        Facts.forget(ctx)
        try {
            val now = System.currentTimeMillis()
            val history = JSONArray()
            val feed = (1..80).map { n ->
                val key = "title:m$n"
                val title = "Nightstream $n"
                val pkg = "fixture" + n % 6
                if (n <= 10) history.put(JSONObject().put("t", title).put("p", pkg).put("k", key)
                    .put("at", now).put("first", now).put("max", 1.0).put("last", 1.0).put("ends", 1).put("said", 1))
                Facts.keep(ctx, Facts.Info(key, title, 2024,
                    listOf(Facts.Tag("actor", "Orrin Cloud " + n % 5), Facts.Tag("director", "Fern Day " + n % 7),
                        Facts.Tag("kw", "reed maze " + n % 3)),
                    if (n <= 10) (11..50).map { "title:m$it" } else emptyList(), listOf(pkg),
                    0, 7.7, 300, n.toDouble(), "/art.jpg", now))
                Tmdb.Item(n, true, title, false, pkg, "/art.jpg", n.toDouble(), null)
            }.drop(10)
            File(ctx.filesDir, "taste.json").writeText(history.toString())
            Facts.flush(ctx)
            val apps = feed.mapTo(HashSet()) { it.pkg }
            fun refresh() = Picks.refresh(ctx, feed, apps, emptyMap(), emptySet())!!
            repeat(3) { assertEquals(70, refresh().cands.size) }
            val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            fun bytes() = bean.getThreadAllocatedBytes(Thread.currentThread().id)
            val times = ArrayList<Long>()
            val allocations = ArrayList<Long>()
            repeat(9) {
                val start = System.nanoTime()
                val before = bytes()
                refresh()
                allocations += bytes() - before
                times += System.nanoTime() - start
            }
            assertEquals(70, PickLookups(ctx).remaining)
            assertFalse(Picks.stale(ctx))
            println("REFRESH medianUs=" + times.sorted()[4] / 1000 + " allocatedKiB=" +
                allocations.sorted()[4] / 1024 + " poolBytes=" + File(ctx.filesDir, "picks.json").length())
        } finally {
            Picks.forget(ctx)
            Facts.forget(ctx)
            Taste.forget(ctx)
            Prefs.forget()
        }
    }
}
