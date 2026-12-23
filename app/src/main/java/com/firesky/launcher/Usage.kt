package com.firesky.launcher

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Process
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** What the TV already records about which apps you open. Nothing leaves the TV. */
object Usage {
    private const val DAY = 86_400_000L

    class Usual(val pkg: String, val whenText: String, val strong: Boolean = false)

    /** [approx]: really used at some point, but before the log begins, so the date isn't known. */
    class LastUse(val at: Long, val approx: Boolean = false)

    /** Real sessions from the TV's event log, which only reaches back about ten days. */
    class History(val sessions: List<Session>, val from: Long)

    fun granted(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) ==
            AppOpsManager.MODE_ALLOWED
    }

    /**
     * The log as read so far. Asking the TV for all four weeks costs more the more there is, and
     * this is asked on every return to the home screen. So only what's new since the last look is
     * asked for, and all of it again a few times a day in case anything was missed.
     */
    private val log = ArrayList<Sessions.Ev>()
    private var allAt = 0L
    private const val ALL_AGAIN_MS = 6 * 3_600_000L

    /** Starts over, as a fresh start of the app would. */
    @Synchronized
    internal fun forget() { log.clear(); allAt = 0; yearly = emptyList(); yearlyAt = 0 }

    @Synchronized
    fun history(ctx: Context): History? {
        if (!granted(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val last = log.lastOrNull()?.time
        // A clock that has gone backwards makes the times kept here meaningless.
        val all = last == null || now - allAt > ALL_AGAIN_MS || now < last || now < allAt
        if (all) { log.clear(); allAt = now }
        val raw = usm.queryEvents(if (last == null || all) now - 28 * DAY else last + 1, now)
        val e = UsageEvents.Event()
        while (raw.hasNextEvent()) {
            raw.getNextEvent(e)
            when (e.eventType) {
                Sessions.FOREGROUND, Sessions.BACKGROUND, Sessions.SCREEN_ON, Sessions.SCREEN_OFF ->
                    log += Sessions.Ev(e.timeStamp, e.eventType, e.packageName?.let(Resume::alias))
            }
        }
        return History(Sessions.from(log, now), log.firstOrNull()?.time ?: now)
    }

    /** Minutes really spent in each app, as far back as the log goes. */
    fun minutes(h: History?): Map<String, Double> {
        val out = HashMap<String, Double>()
        h?.sessions?.forEach { out[it.pkg] = (out[it.pkg] ?: 0.0) + (it.end - it.start) / 60_000.0 }
        return out
    }

    /**
     * When each app was last really on screen. Not UsageStats.lastTimeUsed: that moves whenever an
     * app posts a notification, which Netflix does in bursts as the TV wakes. Kept in our own
     * storage, because the TV's log forgets after about ten days.
     */
    /** The year's totals for each app, which change slowly and are slow to ask for: package, last used, time in front. */
    private var yearly: List<Triple<String, Long, Long>> = emptyList()
    private var yearlyAt = 0L

    @Synchronized
    fun lastUsed(ctx: Context, h: History?): Map<String, LastUse> {
        if (h == null) return emptyMap()
        val prefs = ctx.getSharedPreferences("lastUse", Context.MODE_PRIVATE)
        val seen = HashMap<String, Long>()
        prefs.all.forEach { (k, v) -> if (v is Long) seen[k] = v }
        h.sessions.forEach { seen[it.pkg] = max(seen[it.pkg] ?: 0L, it.end) }
        prefs.edit().apply { seen.forEach { (k, v) -> putLong(k, v) } }.apply()

        val out = HashMap<String, LastUse>()
        seen.forEach { (k, v) -> out[k] = LastUse(v) }

        // Apps not seen in the log: the yearly totals say whether they were ever really used.
        val now = System.currentTimeMillis()
        if (yearlyAt == 0L || now - yearlyAt > ALL_AGAIN_MS || now < yearlyAt) {
            val usm = ctx.getSystemService(UsageStatsManager::class.java)
            yearly = usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 400 * DAY, now).orEmpty()
                .sortedByDescending { it.lastTimeUsed }
                .map { Triple(Resume.alias(it.packageName), it.lastTimeUsed, it.totalTimeInForeground) }
            yearlyAt = now
        }
        for ((pkg, lastTimeUsed, inFront) in yearly) {
            if (pkg in out || inFront < Sessions.MIN_MS || lastTimeUsed <= 0) continue
            // The log shows no real use since it began, so anything later was a notification.
            out[pkg] = if (lastTimeUsed < h.from) LastUse(lastTimeUsed) else LastUse(h.from, approx = true)
        }
        return out
    }

    /**
     * The app you most often have open around this time, within an hour and a half of now, across
     * the days the log covers. Count distinct days and minutes first. For weaker suggestions
     * keep the original weekday weighting and 45-minute threshold.
     */
    fun usual(h: History?, candidates: Set<String>, now: Long = System.currentTimeMillis()): Usual? {
        if (h == null) return null
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val nowDow = cal.get(Calendar.DAY_OF_WEEK)
        val nowH = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0
        val time = HashMap<String, Long>()
        val days = HashMap<String, MutableSet<Long>>()
        val zone = java.time.ZoneId.systemDefault()
        val clock = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
        val score = HashMap<String, Double>()
        val sameDay = HashMap<String, Double>()
        for (s in h.sessions) {
            if (s.pkg !in candidates) continue
            // Credit only the overlap with this local time of day. A window straddling
            // midnight still counts once, and a long session can start before the window.
            var day = java.time.Instant.ofEpochMilli(s.start).atZone(zone).toLocalDate().minusDays(1)
            while (true) {
                val center = day.atTime(clock).atZone(zone).toInstant().toEpochMilli()
                val start = center - 90 * 60_000L
                if (start >= s.end) break
                val used = minOf(s.end, center + 90 * 60_000L) - maxOf(s.start, start)
                if (used > 0) {
                    time[s.pkg] = (time[s.pkg] ?: 0L) + used
                    days.getOrPut(s.pkg) { HashSet() }.add(day.toEpochDay())
                }
                day = day.plusDays(1)
            }
            val mins = ((s.end - s.start) / 60_000.0).coerceAtMost(240.0)
            if (mins < 2) continue
            cal.timeInMillis = s.start
            val hr = cal.get(Calendar.HOUR_OF_DAY) + cal.get(Calendar.MINUTE) / 60.0
            var dh = abs(hr - nowH)
            if (dh > 12) dh = 24 - dh
            if (dh > 1.5) continue
            val same = cal.get(Calendar.DAY_OF_WEEK) == nowDow
            score[s.pkg] = (score[s.pkg] ?: 0.0) + mins * (if (same) 1.0 else .35)
            if (same) sameDay[s.pkg] = (sameDay[s.pkg] ?: 0.0) + mins
        }
        val period = when (nowH.toInt()) {
            in 5..11 -> "mornings"; in 12..16 -> "afternoons"; in 17..21 -> "evenings"; else -> "nights"
        }
        val top = time.maxByOrNull { it.value }
        if (top != null && days.getValue(top.key).size >= 3 &&
            time.all { (pkg, ms) -> pkg == top.key || top.value >= 2 * ms }) {
            return Usual(top.key, "Most $period", strong = true)
        }
        // Keep the weekday-weighted fallback for less certain patterns.
        val best = score.maxByOrNull { it.value } ?: return null
        if (best.value < 45) return null
        val day = SimpleDateFormat("EEEE", Locale.getDefault()).format(Date(now))
        val text = if ((sameDay[best.key] ?: 0.0) >= best.value * .6) "$day $period" else "Most $period"
        return Usual(best.key, text)
    }
}
