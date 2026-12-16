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
    return tonight(limit = MAX_CHOICES).mapNotNull { c ->
        if (c.pkg in hiddenApps || c.hideId in resting || c.title.isBlank()) return@mapNotNull null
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
                val show = shows.values.firstOrNull { c.key == "t-new-${it.id}" } ?: return@mapNotNull null
                val e = show.last ?: return@mapNotNull null
                episode = "S${e.season} E${e.episode}"
                val runtime = e.minutes.takeIf { it > 0 } ?: show.runtimes[e.season]?.getOrNull(e.episode - 1)
                (runtime ?: 0) * MINUTE
            }
            c.kind == Kind.TITLE -> {
                val info = details[c.hideId]?.takeIf { it.movie } ?: return@mapNotNull null
                info.minutes * MINUTE
            }
            else -> return@mapNotNull null
        }
        if (ms > 0 && ms <= 24 * 60 * MINUTE) Choice(c, ms, episode) else null
    }
}

private const val MAX_CHOICES = 32

/** A fixed set of quarter-hours, even across midnight. The clock advancing must never shift
 * a time under the remote, or silently switch a highlighted title to a different one. */
internal class FinishBy(private val options: List<Choice>, now: Long) {
    private val start = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.MINUTE, 15 - get(Calendar.MINUTE) % 15)
    }.timeInMillis.let { if (it - now < STEP) it + STEP else it }

    val times = List(16) { start + it * STEP }
    var index by mutableIntStateOf(2)
        private set
    val deadline get() = times[index]
    val shortest = options.minOfOrNull { it.ms }
    var selected by mutableStateOf(options.firstOrNull { it.fits(now, deadline) })
        private set
    var armed: Key? = null

    fun later(now: Long) = shortest?.let { ms -> times.indexOfFirst { it - now >= ms + BUFFER }.takeIf { it > index } }
    fun another(now: Long) = options.count { it.fits(now, deadline) } > 1

    fun choose(i: Int, now: Long) {
        armed = null
        index = i
        selected = options.firstOrNull { it.fits(now, deadline) }
    }

    fun cycle(now: Long) {
        armed = null
        val fits = options.filter { it.fits(now, deadline) }
        selected = fits.getOrNull(fits.indexOf(selected) + 1) ?: fits.firstOrNull()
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
            s.finishBy = FinishBy(fresh, now).apply {
                choose(times.indexOf(this@FinishBy.deadline).takeIf { it >= 0 } ?: index, now)
            }
            s.toast = "That choice changed · Check again"
        }
    }
}

internal fun timeAt(ms: Long) = Calendar.getInstance().run {
    timeInMillis = ms
    Prefs.timeOfDay(get(Calendar.HOUR_OF_DAY), get(Calendar.MINUTE))
}
