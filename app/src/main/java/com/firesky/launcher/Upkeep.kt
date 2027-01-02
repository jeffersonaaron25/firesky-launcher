package com.firesky.launcher

import android.content.Context
import org.json.JSONObject

/**
 * TMDB lets an application keep what it says for six months at most. Nearly everything is asked for
 * again within days anyway. This lets go of what no longer is, such as the facts of a title you
 * watched long ago, and asks again about the titles you've saved, hidden or rated yourself, which
 * would otherwise stay as they were for good.
 */
internal object Upkeep {
    private const val DAY_MS = 86_400_000L
    const val KEEP_MS = 180 * DAY_MS
    /** Asked about again from here on, which leaves a month to find the TV online. */
    const val RENEW_MS = 150 * DAY_MS
    /** At most this many questions a day, so a long list never holds up the day's picks. */
    const val A_DAY = 20

    /** What TMDB says now about a title you chose to keep. */
    class Renewed(val title: String, val backdrop: String?, val minutes: Int)

    /** Everything kept longer than allowed, out of every store. Off the main thread, whether or not there's a key. */
    fun sweep(ctx: Context, now: Long = System.currentTimeMillis()) {
        val before = now - KEEP_MS
        Details.expire(ctx, before)
        Facts.expire(ctx, before)
        Shows.expire(ctx, before)
        Tmdb.expire(ctx, before)
        Picks.expire(ctx, before)
    }

    /** Takes out of [o] every answer given before [before]. True when that changed it. */
    fun expire(o: JSONObject, before: Long): Boolean {
        val old = o.keys().asSequence().filter { (o.optJSONObject(it)?.optLong("at") ?: 0L) < before }.toList()
        old.forEach(o::remove)
        return old.isNotEmpty()
    }

    private fun dates(ctx: Context) = ctx.getSharedPreferences("kept", Context.MODE_PRIVATE)

    /**
     * Goes through the [mine] titles, oldest first. [ask] gives null when TMDB couldn't be asked. One that
     * has been out of reach for the whole six months is handed on with nothing, for [take] to let its words
     * go: the choice itself is yours and stays. Off the main thread.
     */
    fun renew(
        ctx: Context, mine: Set<String>, now: Long = System.currentTimeMillis(),
        ask: (String) -> Renewed? = ::ask, take: (String, Renewed?) -> Unit,
    ) {
        val p = dates(ctx)
        val edit = p.edit()
        p.all.keys.filter { it !in mine }.forEach(edit::remove)
        // When each was last heard about wasn't written down before 2.0. Their six months start now.
        mine.filter { !p.contains(it) }.forEach { edit.putLong(it, now) }
        var left = A_DAY
        for (key in mine.filter { now - p.getLong(it, now) >= RENEW_MS }.sortedBy { p.getLong(it, now) }) {
            val got = if (left-- > 0) ask(key) else null
            if (got != null) edit.putLong(key, now)
            if (got != null || now - p.getLong(key, now) >= KEEP_MS) take(key, got)
        }
        edit.apply()
    }

    private fun ask(key: String): Renewed? = runCatching {
        if (!Tmdb.on) return null
        val film = key.startsWith("title:m")
        val j = Tmdb.api((if (film) "movie/" else "tv/") + key.drop(7), "language" to Prefs.language)
        Renewed(j.getString(if (film) "title" else "name").let(::plain), j.optString("backdrop_path").takeIf { it.startsWith("/") }, if (film) j.optInt("runtime") else 0)
    }.getOrNull()
}
