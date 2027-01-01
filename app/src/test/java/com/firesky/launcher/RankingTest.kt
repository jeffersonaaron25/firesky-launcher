package com.firesky.launcher

import com.firesky.launcher.Taste.Verdict
import org.junit.Assert.*
import org.junit.Test

class RankingTest {
    private val person = Facts.Tag("director", "Kel Aubryn", 8)
    private val theme = Facts.Tag("kw", "brass forests", 7)
    private val tags = listOf(person, theme)
    private fun watched(id: Int, verdict: Verdict, hidden: Boolean = false, saved: Boolean = false) =
        Picks.Watched(Facts.Info("title:m$id", "Ivory Way $id", 2025, tags, emptyList(),
            listOf("box"), 0, 7.0, 10, 1.0, null, 0), verdict, false, 0, hidden, saved)
    private fun cand(n: Int, tags: List<Facts.Tag>, pkg: String = "box", votes: Int = 100) =
        Picks.Cand("title:m$n", "Frost Track $n", pkg, "", null, tags, 8.5, votes)

    @Test fun explicitOpinionsDominateAndPassingOverDoesNotBlameTheCast() {
        fun weight(verdict: Verdict, hidden: Boolean = false, saved: Boolean = false) =
            Picks.profile(listOf(watched(3, verdict, hidden, saved)), 0)
        val like = weight(Verdict.LIKED)
        val finish = weight(Verdict.FINISHED)
        val left = weight(Verdict.LEFT)
        val hide = weight(Verdict.LEFT, hidden = true)
        val saved = weight(Verdict.WATCHING, saved = true)
        assertTrue(like.getValue(theme.id).w > 2 * finish.getValue(theme.id).w)
        assertTrue(weight(Verdict.DISLIKED).getValue(theme.id).w < 2 * left.getValue(theme.id).w)
        assertTrue(saved.getValue(person.id).w in .01f..finish.getValue(person.id).w * .5f)
        for (negative in listOf(left, hide)) {
            assertTrue(negative.getValue(person.id).w < 0)
            assertTrue(negative.getValue(person.id).w > negative.getValue(theme.id).w / 3)
        }
        val several = Picks.profile((1..3).map { watched(it, Verdict.FINISHED) }, 0)
        assertTrue(several.getValue(person.id).w > 3 * finish.getValue(person.id).w)
        val repeated = Picks.profile(List(5) { watched(1, Verdict.FINISHED) }, 0)
        assertEquals(finish.getValue(person.id).w, repeated.getValue(person.id).w, .001f)
    }

    @Test fun rarityCountsTitlesAndNeitherKeywordsNorTinyVoteCountsDominate() {
        val profile = Picks.profile(listOf(watched(1, Verdict.LIKED)), 0)
        val catalogue = List(15) { cand(it, if (it == 0) tags else listOf(person)) }
        val top = Ranking.prepare(profile, catalogue).first()
        assertEquals(theme.id, top.reason?.tag?.id)
        assertEquals(top.score, Ranking.prepare(profile, catalogue + catalogue).first().score, .001f)
        val keywords = List(40) { Picks.Thread(Facts.Tag("kw", "Theme $it"), profile.getValue(theme.id)) }
        assertEquals(Picks.score(catalogue.first(), keywords.take(2)), Picks.score(catalogue.first(), keywords), .001f)
        assertTrue(Picks.score(cand(9, tags, votes = 2000), emptyList()) > Picks.score(cand(8, tags, votes = 3), emptyList()))
    }

    @Test fun lessOfSomeoneCoversTheWildCardToo() {
        val other = Facts.Tag("director", "Una Saltmarsh")
        val profile = Picks.profile(listOf(watched(1, Verdict.LIKED)), 0).toMutableMap()
        profile[other.id] = Picks.Weight(other.id, other.name, other.role, .9f, mutableListOf(Picks.From("Low Tide", "director", "", true)))
        val all = (1..6).map { cand(it, tags) } + cand(7, listOf(other), votes = 900)
        fun wild(less: Set<String>) = Picks.row(Picks.Pool(profile, all, 0), null, 8, emptySet(), { true }, 42, less).filter { it.tag == "Wild card" }
        assertEquals(listOf("title:m7"), wild(emptySet()).map { it.cand.key })
        assertTrue(wild(setOf(other.id)).isEmpty())
    }

    @Test fun peersAlternateWhenPossibleWithoutDroppingTheOnlyAvailableService() {
        val other = Facts.Tag("actor", "Wim Ashblue")
        val profile = Picks.profile(listOf(watched(1, Verdict.LIKED)), 0).toMutableMap()
        profile[other.id] = Picks.Weight(other.id, other.name, other.role, profile.getValue(person.id).w,
            mutableListOf(Picks.From("Iris Hill", "actor", "", true)))
        val all = (1..3).map { cand(it, listOf(person)) } + (4..5).map { cand(it, listOf(other), "bay") }
        val pool = Picks.Pool(profile, all, 0)
        fun row(only: Boolean) = Picks.row(pool, null, 5, emptySet(), { !only || it.pkg == "box" }, 42)
        assertEquals(listOf("box", "bay", "box", "bay", "box"), row(false).map { it.cand.pkg })
        assertEquals(3, row(true).size)
        for (pick in row(false)) assertTrue(pick.cand.tags.any { it.id == pick.reasonId && pick.why.contains(it.name) })
    }

    @Test fun playersTeachWithoutALaunchAndAPauseIsNotAnEarlyExit() {
        val length = 100 * 60_000L
        val pkg = "com.amazon.firebat"
        val start = 1_770_000_000_000L
        fun seen(series: Boolean) = Taste.Seen("Tideglass", series, pkg, 0f, 0f, 0, HashSet(), start, start)
        val early = seen(false)
        Taste.step(early, Taste.directProgress(pkg, length / 8, length)!!, null, null, start)
        assertEquals(Verdict.WATCHING, Taste.verdict(early, start + 1))
        assertEquals(Verdict.LEFT, Taste.verdict(early, start + Taste.LEFT_MS + 1))
        val film = seen(false)
        Taste.step(film, Taste.directProgress(pkg, length * 9 / 10, length)!!, null, null, start)
        assertEquals(Verdict.FINISHED, Taste.verdict(film, start + 1))
        // One episode to the end isn't a show watched: it takes a few to say it's liked.
        val show = seen(true)
        for (day in 0..2) {
            assertEquals(Verdict.WATCHING, Taste.verdict(show, start + day * 86_400_000L))
            Taste.step(show, Taste.directProgress(pkg, length * 9 / 20, length / 2)!!, null, null, start + day * 86_400_000L)
        }
        assertEquals(Verdict.FINISHED, Taste.verdict(show, start + 3 * 86_400_000L))
        assertNull(Taste.directProgress("unknown", length, length))
        assertNull(Taste.directProgress(pkg, 5, 10))
        assertNull(Taste.directProgress(pkg, -1, length))
    }
}
