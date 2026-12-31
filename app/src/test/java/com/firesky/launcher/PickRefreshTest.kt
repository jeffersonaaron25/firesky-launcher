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

    @Test fun sameDayRowSurvivesCacheAndWeatherChangesAndTrialShowsBothColumns() {
        val info = Facts.Info("title:m1", "Tin Road", 2025, listOf(Facts.Tag("director", "Miri Driftpond")),
            emptyList(), emptyList(), 0, 8.0, 250, 7.0, null, 0)
        val history = listOf(Picks.Watched(info, Taste.Verdict.LIKED, false, 0))
        val titles = (2..10).map {
            Picks.Cand("title:m$it", "Echo Ridge $it", "bay", "", null, info.tags, 7.9, 500,
                skies = setOf(if (it == 3) "snow" else "night"))
        }
        val pool = Picks.Pool(Picks.profile(history, 0), titles, 0, "snow", 18)
        val back = Picks.fromJson(Picks.toJson(pool))
        fun row(p: Picks.Pool, sky: String, week: Int) = Picks.row(p, sky, 8, emptySet(), { true }, week)
        val a = row(pool, "snow", 18)
        assertTrue(a.any { it.tag == "For the snow" })
        assertEquals(a.map { it.cand.key }, row(back, "night", 19).map { it.cand.key })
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
