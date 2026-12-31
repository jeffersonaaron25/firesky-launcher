package com.firesky.launcher

import android.content.Context

/** The refresh can re-run after feedback or a restart. Cache hits are free, but
 * charge each attempted title search or detail request before it leaves the TV. */
internal class PickLookups(ctx: Context, private val day: Long = Passed.today()) {
    private val prefs = ctx.getSharedPreferences("pick-lookups", Context.MODE_PRIVATE)
    val remaining: Int get() = if (prefs.getLong("day", -1L) == day) prefs.getInt("left", 70) else 70

    fun take(): Boolean = synchronized(PickLookups::class.java) {
        val left = remaining
        if (left <= 0) return false
        prefs.edit().putLong("day", day).putInt("left", left - 1).apply()
        true
    }
}
