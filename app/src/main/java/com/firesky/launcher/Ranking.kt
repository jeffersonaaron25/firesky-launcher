package com.firesky.launcher

import com.firesky.launcher.Picks.Cand
import com.firesky.launcher.Picks.Pick
import com.firesky.launcher.Picks.Thread
import com.firesky.launcher.Picks.Weight
import kotlin.math.ln

/** Precompute relevance once per pool. Room, visibility and the current sky are cheap row filters. */
internal object Ranking {
    class Match(val c: Cand, val threads: List<Thread>, val score: Float) {
        val eligible = score > .5f && solid(c, threads)
        val people = c.tags.filter { it.id.startsWith("p:") }.map { it.id }
        val themes = threads.filter { it.tag.role == "kw" && it.w > 0 }.take(2).map { it.tag.id }
        val reason = Picks.reason(threads)
        val recommended = 1.2f * minOf(3, c.recFrom.size) > (reason?.w ?: 0f)
        // Only offer alternatives that actually contributed to the score.
        val reasons = threads.filter { it.w > 0 && it.tag.role != "genre" && it.tag.role != "country" }
            .groupBy { it.tag.id.first() }.flatMap { (family, group) ->
                val cap = if (family == 'k') 6f else 12f
                group.take(if (group.first().w >= cap) 1 else 2)
            }.sortedByDescending { it.w }
    }

    /** A smoothed inverse document frequency. Count titles, never repeated tags or providers. */
    fun prepare(profile: Map<String, Weight>, cands: List<Cand>): List<Match> {
        if (profile.isEmpty()) return emptyList()
        val docs = cands.distinctBy { it.key }
        val frequency = HashMap<String, Int>()
        for (c in docs) for (id in c.tags.map { it.id }.distinct()) {
            frequency[id] = (frequency[id] ?: 0) + 1
        }
        val factors = frequency.mapValues { (_, n) ->
            if (docs.size < 12) 1f else (ln((docs.size + 1.0) / (n + 1)) / 2.3).let { (.12 + it * it).coerceAtMost(1.6).toFloat() }
        }
        return docs.map { c ->
            val th = Picks.threads(c, profile).map {
                if (it.tag.role == "language" || it.tag.role == "country") it
                else Thread(it.tag, it.weight, it.w * factors.getValue(it.tag.id))
            }.sortedWith(compareByDescending<Thread> { kotlin.math.abs(it.w) }.thenBy { frequency[it.tag.id] })
            Match(c, th, score(c, th))
        }.sortedWith(compareByDescending<Match> { it.score }.thenBy { it.c.key })
    }

    fun score(c: Cand, th: List<Thread>): Float {
        // At most two supporting and two opposing signals per family. A page of
        // keywords cannot swamp a person, nor a large cast swamp the subject.
        fun contribution(kind: Char, limit: Float): Float {
            var good = 0f
            var bad = 0f
            var positive = 0
            var negative = 0
            for (t in th) if (t.tag.id.first() == kind) {
                if (t.w > 0 && positive++ < 2) good += t.w.coerceAtMost(limit)
                if (t.w < 0 && negative++ < 2) bad += t.w.coerceAtLeast(-limit)
            }
            return (good + bad).coerceIn(-limit, limit)
        }
        val votes = c.votes.coerceAtLeast(0)
        val quality = ((c.vote - 6.8) * .4 * votes / (votes + 300.0)).toFloat()
        return contribution('p', 12f) + contribution('k', 6f) + contribution('g', .55f) +
            contribution('l', 1.4f) + contribution('c', .22f) + 1.2f * minOf(3, c.recFrom.size) + quality
    }

    fun solid(c: Cand, th: List<Thread>): Boolean {
        val good = th.filter { it.w >= .6f && it.tag.role != "genre" }
        return good.any { it.tag.role != "kw" || it.weight.from.count { f -> f.good } >= 2 } ||
            good.size >= 2 || (good.isNotEmpty() && c.recFrom.isNotEmpty())
    }

    private fun reason(m: Match, used: Set<String>, last: String?, less: Set<String>): Pick {
        val top = requireNotNull(m.reason)
        val t = m.reasons.firstOrNull { it.tag.id !in used && it.tag.id !in less && it.w >= top.w * .35f }
            ?: m.reasons.firstOrNull { it.tag.id != last && it.tag.id !in less && it.w >= top.w * .35f }
            ?: top
        if (m.recommended) {
            return Pick(m.c, "Because you liked", "Often watched after " + Picks.names(m.c.recFrom.take(2)),
                "recommendations", "Similar titles")
        }
        val tag = when {
            m.c.feed == "new" -> "New · your kind"
            m.c.feed == "trending" -> "Trending · your kind"
            t.tag.role in Picks.CREW -> "Thread · " + t.tag.name
            else -> "Because you liked"
        }
        return Pick(m.c, tag, Picks.say(t), t.tag.id, t.tag.label)
    }

    private fun overlap(a: Match, b: Match): Float {
        var penalty = if (a.c.pkg == b.c.pkg) .16f else 0f
        if (a.reason?.tag?.id == b.reason?.tag?.id) penalty += .24f
        if (a.people.any { it in b.people }) penalty += .18f
        if (a.themes.any { it in b.themes }) penalty += .14f
        return penalty
    }

    fun row(all: List<Match>, sky: String?, room: Int, hidden: Set<String>, ok: (Cand) -> Boolean, week: Int, less: Set<String>): List<Pick> {
        if (all.isEmpty() || room <= 0) return emptyList()
        val shown = all.filter { it.c.key !in hidden && ok(it.c) }
        val out = ArrayList<Pick>()
        val used = HashSet<String>()
        val explained = HashSet<String>()
        var previous: Match? = null
        fun add(m: Match, pick: Pick) {
            if (out.size < room && used.add(m.c.key)) { out += pick; previous = m; explained += pick.reasonId }
        }
        if ("series" !in less) shown.filter { it.c.partSeen > 0 }.sortedBy { it.c.part }.forEach {
            add(it, Pick(it.c, "Unfinished business", Picks.partWhy(it.c), "series", "Next in a series"))
        }
        // Remove this reason for offering a title, never the title itself. It can
        // still qualify for the weather, a series, or the daily feed.
        val ranked = shown.filter { m ->
            m.eligible && (if (m.recommended) "recommendations" else m.reason?.tag?.id) !in less
        }
        val floor = ranked.take(6).lastOrNull()?.score
        val wild = if (floor == null || "wild" in less) null else shown.filter { x ->
            x.c.key !in used && x.c.vote >= 7.3 && x.c.votes >= 500 &&
                x.score < floor * .6f && x.reason?.tag?.id?.startsWith("p:") == true &&
                x.reason.tag.id !in less && x.reason.w >= .8f
        }.minByOrNull { (it.c.key + week).hashCode() }
        fun next() {
            if (out.size >= room) return
            val last = previous
            var considered = 0
            var best: Match? = null
            var value = -1f
            for (m in ranked) {
                if (m.score < value) break
                if (m === wild || m.c.key in used) continue
                // Prefer variety within a small band of peers without dropping strong
                // matches out of a row just because they share a subject.
                if (++considered > 5 - out.size % 5) break
                val adjusted = if (last == null) m.score else m.score * (1f - overlap(last, m))
                if (adjusted > value) { best = m; value = adjusted }
            }
            best?.let { add(it, reason(it, explained, out.lastOrNull()?.reasonId, less)) }
        }
        val front = out.size
        next()
        next()
        if (wild != null) add(wild, Pick(wild.c, "Wild card", "Far from your usual. " + Picks.say(wild.reason!!),
            "wild", "Wild cards"))
        while (out.size < room) {
            val prior = out.size
            next()
            if (out.size == prior) break
        }
        // Last, and put in after the first pick: its reason is the sky outside right now, so it changes
        // with the weather while every other card stays where it was.
        val weather = if (sky == null || "sky:$sky" in less) null else shown.firstOrNull { m ->
            (if (sky == "rain") "storm" else sky) in m.c.skies && m.score > -.5f && out.take(front + 1).none { it.cand.key == m.c.key }
        }
        if (weather != null && sky != null) {
            val extra = weather.reason?.takeIf { it.tag.role != "genre" && it.tag.id !in less }?.let { ". " + Picks.say(it) }.orEmpty()
            val tag = Picks.SKY_TAG.getValue(sky)
            out.removeAll { it.cand.key == weather.c.key }
            out.add(minOf(front + 1, out.size), Pick(weather.c, tag, Picks.SKY_WHY.getValue(sky) + extra, "sky:$sky", tag))
        }
        return out.take(room)
    }
}
