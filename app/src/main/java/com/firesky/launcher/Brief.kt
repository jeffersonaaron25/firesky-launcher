package com.firesky.launcher

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The first time the TV wakes each day, and again the first time after sunset, the home screen holds
 * back and says what the day is: the date, the weather, the light, tonight's sky, and anything new to
 * watch. It stays until a key is pressed, with one action picked, so there's time to read it.
 */
object Brief {
    class Text(
        val label: String, val date: String,
        /** Null when the forecast is too old to repeat. */
        val weather: String?,
        val light: String, val notes: List<Almanac.Note>,
        /** Something new for you today, or null. */
        val extra: String?,
        /** When it's for, so made again later it still greets the same part of the day. */
        val at: Long = 0L,
    )

    /** Wakes the home screen as if the TV had just woken, so the brief can be seen at once from adb. */
    @Volatile var wake: (() -> Unit)? = null
    @Volatile var cancelWake: (() -> Unit)? = null
    /** A forecast older than this isn't the day's weather any more. */
    private const val OLD_MS = 3 * 3_600_000L

    private fun lower(s: String) = s.replaceFirstChar { it.lowercase(Locale.getDefault()) }
    private fun clock(min: Int) = Prefs.timeOfDay(min / 60, min % 60)

    /** The words, from the forecast and what's new. [w] is null when there's no forecast fit to show. */
    fun text(now: Calendar, w: Weather.Wx?, sun: Sun, notes: List<Almanac.Note>, fresh: Card?): Text {
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = hour * 60 + now.get(Calendar.MINUTE)
        val evening = hour >= 17 || minute > sun.set
        val label = when { evening -> "This evening"; hour < 12 -> "Good morning"; else -> "Good afternoon" }
        val weather = w?.let {
            val today = it.days.firstOrNull()
            val range = if (evening) it.hours.minOfOrNull { h -> h.temp }?.let { low -> "down to $low° overnight" }
                else today?.let { d -> "high ${d.high}°, low ${d.low}°" }
            listOfNotNull("${it.condition}, ${it.temp}° now", range, lower(it.rainLine)).joinToString(" · ")
        }
        val light = when {
            evening -> "Sunrise ${clock(sun.rise)}"
            minute < sun.rise -> "Sunrise ${clock(sun.rise)} · sunset ${clock(sun.set)}"
            else -> "Sunset ${clock(sun.set)}" + (w?.more?.daylight?.let { " · ${it / 60} h ${it % 60} min of daylight" } ?: "")
        }
        val extra = fresh?.let { "${it.label} of ${it.title}" + if ("today" in it.meta) " today" else "" }
        return Text(label, SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now.time), weather, light, if (w == null) emptyList() else notes, extra, now.timeInMillis)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("brief", Context.MODE_PRIVATE)

    /** For trying it out over adb: today's briefs not yet shown, so the next wake has one. */
    fun again(ctx: Context) = prefs(ctx).edit().remove("day").remove("evening").apply()

    /**
     * Whether a wake now gets a brief: the day's first, or the first after sunset. One brief at a
     * time: a day whose first wake is after sunset has only the evening's.
     */
    internal fun wanted(lastDay: Int, lastEvening: Int, day: Int, minute: Int, sunset: Int): Boolean =
        lastDay != day || (minute >= sunset && lastEvening != day)

    /** A wake can still be handed to HDMI while the screen is covered. Count it only once visible. */
    fun due(ctx: Context, s: HomeState, now: Calendar = Calendar.getInstance(), record: Boolean = true): Text? {
        if (!Prefs.brief) return null
        val day = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR)
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val sunset = s.wx?.sun?.set ?: Sky.DEFAULT_SUN.set
        val p = prefs(ctx)
        if (!wanted(p.getInt("day", 0), p.getInt("evening", 0), day, minute, sunset)) return null
        val text = now(ctx, s, now)
        if (record) shown(ctx, s, text)
        return text
    }

    internal fun shown(ctx: Context, s: HomeState, text: Text) {
        val now = Calendar.getInstance().apply { timeInMillis = text.at }
        val day = now.get(Calendar.YEAR) * 1000 + now.get(Calendar.DAY_OF_YEAR)
        val minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val sunset = s.wx?.sun?.set ?: Sky.DEFAULT_SUN.set
        prefs(ctx).edit().putInt("day", day).apply { if (minute >= sunset) putInt("evening", day) }.apply()
    }

    /**
     * The brief's words as they are now. The TV doesn't look at the weather while it sleeps, so on
     * waking the forecast is hours old and the brief has only the date; once a new one is in, the
     * brief showing is made again with it.
     */
    fun now(ctx: Context, s: HomeState, now: Calendar = Calendar.getInstance()): Text {
        val w = s.wx?.takeIf { Weather.age(ctx) < OLD_MS }
        val here = Place.get(ctx)
        val notes = w?.let { runCatching { Almanac.tonight(it, now.timeInMillis, here.lat, here.lon) }.getOrNull() }.orEmpty()
        val fresh = runCatching { s.tonight().firstOrNull { it.key.startsWith("t-new-") } }.getOrNull()
        return text(now, w, s.wx?.sun ?: Sky.DEFAULT_SUN, notes, fresh)
    }
}

private val WARM = Color(0xFFFFC27A)

/** [v]'s part of the brief: there from the start if [v] is, otherwise fading and opening in once it comes. */
@Composable
private fun <V : Any> Arriving(v: V?, content: @Composable (V) -> Unit) {
    // Kept for the fade out, which shows what was there.
    val last = remember { arrayOfNulls<Any>(1) }
    if (v != null) last[0] = v
    AnimatedVisibility(v != null, enter = fadeIn(tween(900, 200)) + expandVertically(tween(600)), exit = fadeOut()) {
        @Suppress("UNCHECKED_CAST") (last[0] as V?)?.let { content(it) }
    }
}

/** Laid out where the home screen names a title, in the same type, so the home screen can take its place without a jolt. */
@Composable
fun BriefView(b: Brief.Text, action: String, opens: Boolean = false) {
    val z = LocalDz.current
    Column {
        Box(Modifier.height(z.d(20))) { T(b.label.uppercase(), 14f, 600, .7f, .16f) }
        Box(Modifier.height(z.d(116)).widthIn(max = z.d(1130)), contentAlignment = Alignment.CenterStart) { T(b.date, 74f, 600, spacing = -.025f) }
        // The weather can come in after the brief is up, just after waking: it fades in when it does.
        Arriving(b.weather) { T(it, 26f, 400, .85f) }
        Spacer(Modifier.height(z.d(6)))
        T(b.light, 20f, 400, .6f)
        Arriving(b.notes.ifEmpty { null }) { notes ->
            Column {
                Spacer(Modifier.height(z.d(44)))
                Row(horizontalArrangement = Arrangement.spacedBy(z.d(24))) {
                    notes.forEach { n ->
                        Column(Modifier.width(z.d(276))) {
                            T(n.label.uppercase(), 13f, 600, .65f, .14f)
                            Spacer(Modifier.height(z.d(4)))
                            T(n.main, 21f, 500)
                            T(n.sub, 17f, 400, .7f)
                        }
                    }
                }
            }
        }
        b.extra?.let {
            Spacer(Modifier.height(z.d(34)))
            T(it, 20f, 500, color = WARM)
        }
        // Merge the visible text into a single button announcement.
        Spacer(Modifier.height(z.d(40)))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(z.d(24))) {
            Box(
                Modifier.semantics(mergeDescendants = true) { role = Role.Button }
                    .widthIn(max = z.d(920)).background(Color.White, RoundedCornerShape(z.d(14))).height(z.d(56)).padding(horizontal = z.d(28)),
                contentAlignment = Alignment.Center,
            ) { T(action, 21f, 600, color = Color(0xFF0B0E15)) }
            // Any key used to go home. Now that OK can open something, say how to get there instead.
            if (opens) KeyHint("Back", "Go to home")
        }
    }
}
