package com.firesky.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import java.util.Calendar
import kotlin.math.ceil

private const val MINUTE = 60_000L
private const val STEP = 15 * MINUTE
private const val BUFFER = 3 * MINUTE

/** One identifiable title. A show-wide average can't tell us when a particular episode ends. */
internal class Choice(val card: Card, val ms: Long, val episode: String? = null) {
    fun fits(now: Long, by: Long) = ms <= by - now - BUFFER
    // Match the two times the viewer sees. Eligibility above still uses the full duration.
    fun spareMinutes(now: Long, by: Long) = by / MINUTE - (now + ms) / MINUTE

    // Kodi reuses a key for every file, and some apps reuse theirs across episodes.
    fun sameAs(other: Choice) = card.key == other.card.key && card.pkg == other.card.pkg &&
        card.hideId == other.card.hideId && episode == other.episode
}

/** Use the existing order (Continue, new episodes, personal picks, discovery), including cached
 * suggestions beyond the short row. No catalogue requests, artwork loads or disk reads on a press. */
internal fun HomeState.choices(): List<Choice> {
    val resting = Passed.resting()
    return tonight(limit = MAX_CHOICES, savedFirst = true).mapNotNull { c ->
        if (c.pkg in hiddenApps || (!c.saved && c.hideId in resting) || c.title.isBlank()) return@mapNotNull null
        var episode: String? = null
        val ms = when {
            c.kind == Kind.KODI -> {
                val k = kodi ?: return@mapNotNull null
                if (k.positionS < 0) return@mapNotNull null
                ceil((k.totalS - k.positionS) * 1000).toLong()
            }
            c.continuing -> {
                val w = watchingFor(c) ?: return@mapNotNull null
                if (w.progressMs < 0 || w.durationMs <= w.progressMs) return@mapNotNull null
                if (w.season != null && w.episode != null) episode = "S${w.season} E${w.episode}"
                w.durationMs - w.progressMs
            }
            c.key.startsWith("t-new-") -> {
                val (number, minutes) = newEpisode(c) ?: return@mapNotNull null
                episode = number
                minutes * MINUTE
            }
            c.kind == Kind.TITLE -> {
                if (c.hideId?.startsWith("title:m") != true) return@mapNotNull null
                val minutes = details[c.hideId]?.minutes?.takeIf { it > 0 } ?: saved[c.hideId]?.minutes
                (minutes ?: 0) * MINUTE
            }
            else -> return@mapNotNull null
        }
        if (ms > 0 && ms <= 24 * 60 * MINUTE) Choice(c, ms, episode) else null
    }
}

internal const val MAX_CHOICES = 32

/** A fixed set of quarter-hours, even across midnight. The clock advancing must never shift
 * a time under the remote, or silently switch a highlighted title to a different one. */
internal class FinishBy(private val options: List<Choice>, now: Long, restoreDeadline: Long? = null) {
    private val start = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, 15 - get(Calendar.MINUTE) % 15)
    }.timeInMillis.let { if (it - now < STEP) it + STEP else it }

    val times = List(16) { start + it * STEP }
    var index by mutableIntStateOf(times.indexOf(restoreDeadline).takeIf { it >= 0 } ?: 2)
        private set
    val deadline get() = times[index]
    val shortest = options.minOfOrNull { it.ms }
    var selected by mutableStateOf(options.firstOrNull { it.fits(now, deadline) })
        private set
    var armed: Key? = null
    // Returning from Info or rechecking a changed match isn't a new opening.
    var opening = restoreDeadline == null

    fun later(now: Long) = shortest?.let { ms -> times.indexOfFirst { it - now >= ms + BUFFER }.takeIf { it > index } }

    /** Only count current matches. An expired pick stays visible for Check again. */
    fun position(now: Long): String? {
        val pick = selected ?: return null
        val by = deadline
        var number = 0
        var total = 0
        for (choice in options) {
            if (!choice.fits(now, by)) continue
            total++
            if (choice === pick) number = total
        }
        return if (number > 0 && total > 1) "$number of $total" else null
    }

    fun choose(i: Int, now: Long) {
        armed = null
        index = i
        if (selected?.fits(now, deadline) != true) selected = options.firstOrNull { it.fits(now, deadline) }
    }

    /** Browsing and warming must agree, including wraparound and skipped long films. */
    private fun neighbour(now: Long, previous: Boolean): Choice? {
        val pick = selected ?: return null
        val by = deadline
        if (!pick.fits(now, by)) return null
        val step = if (previous) -1 else 1
        var i = options.indexOf(pick)
        repeat(options.size - 1) {
            i = (i + step + options.size) % options.size
            val next = options[i]
            if (next.fits(now, by)) return next
        }
        return null
    }

    /** What the next press can bring up, soonest needed first: this match, the ones either side of it, and
     * the one at the next time offered. That can be hours on, as few films fit the first times. */
    fun nearby(now: Long): List<Choice> {
        val here = selected?.takeIf { it.fits(now, deadline) }
        fun at(i: Int) = times.getOrNull(i)?.let { by -> here?.takeIf { it.fits(now, by) } ?: options.firstOrNull { it.fits(now, by) } }
        return listOfNotNull(here, neighbour(now, previous = false), neighbour(now, previous = true),
            later(now)?.takeIf { here == null }?.let(::at), at(index + 1), at(index - 1)).distinct()
    }

    fun cycle(now: Long, previous: Boolean = false): Boolean {
        armed = null
        selected = neighbour(now, previous) ?: return false
        return true
    }

    /** Recheck progress and provider before showing Info or playing. A replacement
     * always needs a fresh press, even if something changed between down and up. */
    fun confirm(s: HomeState, now: Long, open: (Card) -> Unit) {
        val pick = selected
        if (pick == null) {
            val next = later(now)
            if (next != null) choose(next, now) else s.finishBy = null
            return
        }
        val fresh = s.choices()
        val live = fresh.firstOrNull { it.sameAs(pick) && it.fits(now, deadline) }
        if (live != null && pick.fits(now, deadline)) open(live.card)
        else {
            s.detail = null
            s.finishBy = FinishBy(fresh, now, deadline)
            s.toast = "That choice changed · Check again"
        }
    }
}

internal fun timeAt(ms: Long) = Calendar.getInstance().run {
    timeInMillis = ms
    Prefs.timeOfDay(get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE))
}
