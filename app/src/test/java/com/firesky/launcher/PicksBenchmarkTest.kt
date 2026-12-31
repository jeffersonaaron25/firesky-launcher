package com.firesky.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixed synthetic catalogue, independent of the ranker. All names, credits and histories
 * here are invented. Hold out the whole record, including its contribution to the profile.
 * Both versions see the same candidates. This isolates ranking from TMDB retrieval. */
class PicksBenchmarkTest {
    private val now = 1_750_000_000_000L
    private val places = listOf("Tinlight", "Copperfall", "Tidemere", "Spindle", "Moonmill",
        "Ashport", "Amberglass", "Firgate", "Hushbay", "Glowfield")
    private val motifs = listOf("clockwork boats", "mountain couriers", "tidal farms", "kite races",
        "orbital gardens", "harbour puzzles", "glass birds", "lost forests", "lantern divers", "rain collectors")
    private val people = listOf("Tavi", "Zilo", "Ami", "Pavo", "Sura", "Peli", "Navo", "Vilo", "Firi", "Orri")

    // Ten worlds, each with nine films and nine shows. Teams cross over, some actors
    // work everywhere and a few releases have unusually verbose catalogue metadata.
    private val catalogue = List(180) { i ->
        val world = i / 18
        val n = i % 18
        val film = n < 9
        val team = (world + if (n % 3 == 2) 3 else 0) % 10
        val tags = buildList {
            add(Facts.Tag(if (film) "director" else "creator", people[team] + " Quillwind"))
            add(Facts.Tag("actor", people[(n + world * 2) % 10] + " Driftwell"))
            if (n % 4 != 3) add(Facts.Tag("actor", people[n % 2] + " Skyweld"))
            if (n % 3 == 0) add(Facts.Tag("writer", people[(world + n) % 10] + " Tideglass"))
            add(Facts.Tag("kw", motifs[world]))
            add(Facts.Tag("kw", "journey " + (n % 4)))
            if (n % 5 == 0) repeat(8) { add(Facts.Tag("kw", "festival scene " + it)) }
            add(Facts.Tag("genre", "Style " + world % 3))
        }
        val key = Details.key(film, 1000 + i)
        Picks.Cand(key, places[world] + " " + (n + 1), "app" + ((world + n / 4) % 3), "", null,
            tags, 5.8 + ((i * 13) % 37) / 10.0, if (n % 4 == 0) 11 else 80 + (i * 73) % 1500,
            feed = if (i % 7 == 0) "new" else "")
    }.shuffled(kotlin.random.Random(117))

    private class Home(val name: String, val likes: List<Int>, val finished: List<Int>, val left: List<Int>)
    private val homes = listOf(
        Home("Film fan", listOf(0,1,3,5,7,36,37,39,42), listOf(55,72,90,109), listOf(4,22)),
        Home("Family", listOf(18,20,23,25,29,31,125,120,110,112), listOf(3,57,94,145), listOf(41,67)),
        Home("Show binger", listOf(45,46,47,49,52,81,83,84,86,88), listOf(9,32,122), listOf(64,70)),
        Home("Five titles", listOf(54,55,57,62), listOf(90), emptyList()),
        Home("Two tastes", listOf(72,74,76,78,79,153,154,156,157,161), listOf(12,31,52,58), listOf(73,160)),
        Home("Mixed formats", listOf(90,93,98,100,101,105,109,116,119,121), listOf(3,28,55,64,145), listOf(42,77)),
        Home("Weekend pair", listOf(126,127,131,135,140,162,165,166,172,176), listOf(25,86,114), listOf(32,82)),
    )

    private fun watched(i: Int, verdict: Taste.Verdict): Picks.Watched {
        val c = catalogue.single { it.id == 1000 + i }
        val info = Facts.Info(c.key, c.title, 2025, c.tags, emptyList(), listOf(c.pkg), 0, c.vote, c.votes,
            1.0, null, now)
        return Picks.Watched(info, verdict, !c.movie, now)
    }

    @Test fun leaveOneLikeOut() {
        var hits = 0
        var rows = 0
        val pairs = IntArray(3)
        var adjacent = 0
        var reasons = 0
        var people = 0
        var apps = 0
        val start = System.nanoTime()
        val scores = mutableListOf<Int>()
        val before = listOf(1, 0, 0, 1, 1, 3, 3)
        for (home in homes) {
            var found = 0
            for (id in home.likes) {
                val history = (home.likes - id).map { watched(it, Taste.Verdict.LIKED) } +
                    home.finished.map { watched(it, Taste.Verdict.FINISHED) } +
                    home.left.map { watched(it, Taste.Verdict.LEFT) }
                val known = history.map { it.info.key }.toSet()
                val candidates = catalogue.filter { it.key !in known }
                val pool = Picks.Pool(Picks.profile(history, now), candidates, now)
                val row = Picks.row(pool, null, 10, emptySet(), { true }, 202524)
                assertEquals(10, row.map { it.cand.key }.distinct().size)
                assertTrue(row.none { it.cand.key in known })
                if (row.any { it.cand.id == 1000 + id }) found++
                rows++
                for ((index, a) in row.withIndex()) for (b in row.drop(index + 1)) {
                    if (a.why == b.why) pairs[0]++
                    if (a.cand.tags.any { t -> t.id.startsWith("p:") && b.cand.tags.any { it.id == t.id } }) pairs[1]++
                    if (a.cand.pkg == b.cand.pkg) pairs[2]++
                }
                for ((a, b) in row.zipWithNext()) {
                    adjacent++
                    if (a.why == b.why) reasons++
                    if (a.cand.pkg == b.cand.pkg) apps++
                    if (a.cand.tags.any { t -> t.id.startsWith("p:") && b.cand.tags.any { it.id == t.id } }) people++
                }
            }
            scores += found
            hits += found
            println("BENCH " + home.name + " " + found + "/" + home.likes.size)
        }
        println("BENCH all pairs=" + (rows * 45) + " " + pairs.toList())
        println("BENCH hits=$hits/$rows pairs=$adjacent reason=$reasons person=$people app=$apps ms=" +
            (System.nanoTime() - start) / 1_000_000)
        for ((i, hitsForHome) in scores.withIndex()) assertTrue(homes[i].name, hitsForHome >= before[i])
        assertTrue(hits > before.sum())
        assertEquals(0, reasons)
        assertTrue(people < 397 && apps < 198)
    }
}
