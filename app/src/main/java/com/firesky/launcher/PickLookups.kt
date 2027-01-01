package com.firesky.launcher

import android.content.Context

/** The refresh can re-run after feedback or a restart. Cache hits are free, but
 * charge each attempted title search or detail request before it leaves the TV.
 * One that never reached TMDB is given back: a TV often wakes before its network does,
 * and would otherwise spend the whole day's lookups in its first second. */
internal class PickLookups(ctx: Context, private val day: Long = Passed.today()) {
    private val prefs = ctx.getSharedPreferences("pick-lookups", Context.MODE_PRIVATE)
    val remaining: Int get() = if (prefs.getLong("day", -1L) == day) prefs.getInt("left", 70) else 70

    fun take(): Boolean = synchronized(PickLookups::class.java) {
        val left = remaining
        if (left <= 0) return false
        prefs.edit().putLong("day", day).putInt("left", left - 1).apply()
        true
    }

    private var unreached = 0
    /** TMDB couldn't be reached a few times running, so nothing more is asked in this refresh. */
    val offline get() = unreached >= 3

    fun <T> ask(look: (failed: (Throwable) -> Unit) -> T?): T? {
        if (offline || !take()) return null
        var missed = false
        val got = look { if (Tmdb.unreached(it)) missed = true }
        if (missed) { unreached++; giveBack() } else unreached = 0
        return got
    }

    private fun giveBack() = synchronized(PickLookups::class.java) {
        prefs.edit().putLong("day", day).putInt("left", remaining + 1).apply()
    }
}
