package com.firesky.launcher

import com.firesky.launcher.Picks.CREW
import com.firesky.launcher.Picks.Cand
import com.firesky.launcher.Picks.From
import com.firesky.launcher.Picks.GENRE_MAX
import com.firesky.launcher.Picks.HALF_LIFE_MS
import com.firesky.launcher.Picks.Pick
import com.firesky.launcher.Picks.Pool
import com.firesky.launcher.Picks.ROLE
import com.firesky.launcher.Picks.SKY_TAG
import com.firesky.launcher.Picks.SKY_WHY
import com.firesky.launcher.Picks.Thread
import com.firesky.launcher.Picks.Watched
import com.firesky.launcher.Picks.Weight
import com.firesky.launcher.Picks.counts
import com.firesky.launcher.Picks.names
import com.firesky.launcher.Picks.partWhy
import com.firesky.launcher.Picks.reason
import com.firesky.launcher.Picks.say
import com.firesky.launcher.Picks.tail
import com.firesky.launcher.Picks.threads
import kotlin.math.pow

/** Frozen ranking for the DUMP-only comparison. No separate fetches or viewer history. */
internal object Picks116 {
    fun profile(watched: List<Watched>, now: Long): Map<String, Weight> {
        val m = LinkedHashMap<String, Weight>()
        for (v in watched) {
            val base = if (v.hidden) -.5f else v.verdict.weight
            if (base == 0f) continue
            val w = base * .5.pow((now - v.at).coerceAtLeast(0) / HALF_LIFE_MS).toFloat()
            for (t in v.info.tags.distinctBy { it.id }.filter(::counts)) {
                val e = m.getOrPut(t.id) { Weight(t.id, t.name, t.role, 0f, ArrayList()) }
                e.w += w * (ROLE[t.role] ?: 1f)
                e.from += From(v.info.title, t.role, tail(v), base > 0)
            }
        }
        return m
    }

    fun score(c: Cand, th: List<Thread>): Float =
        th.sumOf { (if (it.tag.role == "genre") it.w.coerceIn(-GENRE_MAX, GENRE_MAX) else it.w).toDouble() }.toFloat() +
            1.2f * minOf(3, c.recFrom.size) + if (c.votes >= 300) ((c.vote - 6.8) * .4).toFloat() else 0f

    /**
     * Enough to stand on: someone it shares with what you liked, or two things it's about, or TMDB
     * recommending it after something you liked. One shared keyword alone is chance.
     */
    fun solid(c: Cand, th: List<Thread>): Boolean {
        val good = th.filter { it.w >= .6f && it.tag.role != "genre" }
        return good.any { it.tag.role != "kw" } || good.size >= 2 || (good.isNotEmpty() && c.recFrom.isNotEmpty())
    }

    private class Scored(val c: Cand, val th: List<Thread>, val s: Float)

    /**
     * Up to [room] picks for the row, in order. The rest of a series of films you've started comes
     * first, then the best few by taste, one through a person behind the camera, one for the
     * weather, a wild card that changes each [week], and the best of the day's New and Trending.
     */
    fun row(pool: Pool, sky: String?, room: Int, hidden: Set<String>, ok: (Cand) -> Boolean, week: Int): List<Pick> {
        if (pool.empty || room <= 0) return emptyList()
        val scored = pool.cands.filter { it.key !in hidden && ok(it) }.map { c -> threads(c, pool.profile).let { Scored(c, it, score(c, it)) } }
        val out = ArrayList<Pick>()
        val used = HashSet<String>()
        val said = HashSet<String>()
        fun add(c: Cand, tag: String, why: String) { if (out.size < room && used.add(c.key)) out += Pick(c, tag, why) }
        // The best reason not yet given in the row: the same one twice reads like a list, not a choice.
        // A strong reason that others share counts for a little less, so each pick can have its own.
        val share = HashMap<String, Int>()
        fun fresh(x: Scored): Thread? = x.th.filter { it.w >= .6f && it.tag.role != "genre" && it.tag.id !in said }
            .maxByOrNull { it.w / kotlin.math.sqrt((share[it.tag.id] ?: 1).toFloat()) }
        // A keyword learned from one title is a thin reason; when TMDB recommends the pick after
        // something you watched, that says more.
        fun after(x: Scored) = x.c.recFrom.firstOrNull()?.let { "rf:$it" }?.takeIf { it !in said }
        fun because(x: Scored): String? {
            val t = fresh(x)
            val thin = t != null && t.tag.role == "kw" && t.weight.from.count { it.good } <= 1
            val a = after(x)
            if ((t == null || thin) && a != null) { said += a; return "Often watched after ${names(x.c.recFrom.take(2))}" }
            return t?.let { said += it.tag.id; say(it) }
        }
        fun liked(x: Scored) { because(x)?.let { add(x.c, "Because you liked", it) } }
        // A reason worth giving: something real it shares, not just a genre or a whisker of weight.
        val ranked = scored.filter { x -> x.s > .5f && solid(x.c, x.th) }.sortedByDescending { it.s }
        ranked.forEach { x -> x.th.forEach { share[it.tag.id] = (share[it.tag.id] ?: 0) + 1 } }

        scored.filter { it.c.partSeen > 0 }.sortedBy { it.c.part }.forEach { add(it.c, "Unfinished business", partWhy(it.c)) }
        // The one for the weather is set aside first, so a taste pick doesn't take it.
        val skyPick = sky?.let { k ->
            val want = if (k == "rain") "storm" else k
            (ranked + scored.sortedByDescending { it.s }).firstOrNull { it.c.key !in used && want in it.c.skies && it.s > -.5f }
        }
        val free = { x: Scored -> x.c.key !in used && x !== skyPick && x.c.key != skyPick?.c?.key }
        ranked.firstOrNull(free)?.let(::liked)
        val crew = { t: Thread -> t.w > 0 && t.tag.role in CREW && t.tag.id !in said }
        ranked.firstOrNull { free(it) && it.th.any(crew) }?.let { x -> x.th.first(crew).let { said += it.tag.id; add(x.c, "Thread · ${it.tag.name}", say(it)) } }
        if (sky != null && skyPick != null) {
            add(skyPick.c, SKY_TAG.getValue(sky), SKY_WHY.getValue(sky) + (reason(skyPick.th)?.takeIf { it.tag.role != "genre" }?.let { ". " + say(it) } ?: ""))
        }
        ranked.firstOrNull { free(it) && (fresh(it) != null || after(it) != null) }?.let(::liked)
        wild(scored, ranked, week, used)?.let { (x, t) -> add(x.c, "Wild card", "Far from your usual. ${say(t)}") }
        ranked.filter { it.c.feed.isNotEmpty() && it.c.key !in used }.maxByOrNull { it.s }?.let {
            add(it.c, if (it.c.feed == "new") "New · your kind" else "Trending · your kind",
                (if (it.c.feed == "new") "New this month. " else "Popular this week. ") + say(fresh(it) ?: reason(it.th)!!))
        }
        // Then more, each with a reason of its own where there is one, and the same ones again only after.
        ranked.forEach { if (it.c.key !in used) liked(it) }
        ranked.forEach { if (it.c.key !in used) add(it.c, "Because you liked", say(reason(it.th)!!)) }
        return out
    }

    /**
     * Once a week, something well liked that isn't your usual kind of thing, joined to what you
     * watch by one person. The same one all week.
     */
    private fun wild(scored: List<Scored>, ranked: List<Scored>, week: Int, used: Set<String>): Pair<Scored, Thread>? {
        val usual = ranked.take(6).map { it.s }.minOrNull() ?: return null
        return scored.filter { x -> x.c.key !in used && x.c.vote >= 7.3 && x.c.votes >= 500 && x.s < usual * .6f }
            .mapNotNull { x -> x.th.firstOrNull { it.w >= .8f && it.tag.role !in setOf("kw", "genre") }?.let { x to it } }
            .minByOrNull { (x, _) -> (x.c.key + week).hashCode() }
    }
}
