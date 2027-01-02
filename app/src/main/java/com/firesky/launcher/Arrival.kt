package com.firesky.launcher

import android.os.Handler
import android.os.SystemClock

internal enum class WakeSource { UNKNOWN, REMOTE, HDMI, CAST, VOICE }

// Fire OS 7 names who asked, then what for: "android.server.hdmi:WAKE" for a console over HDMI, and
// "android.policy:KEY" for the remote. Fire OS 8 names the reason itself. Accept explicit names only,
// never guess from a numeric reason, a package resuming or a substring such as "broadcast".
private val reasonName = Regex("""(?i)(?:reason|details)\s*[=:]\s*["']?([\w.:-]+)""")
internal fun wakeSource(line: String): WakeSource {
    for (match in reasonName.findAll(line)) {
        val asked = match.groupValues[1].substringBeforeLast(':', "").lowercase()
        if (asked == "android.server.hdmi" || asked.startsWith("android.server.hdmi.")) return WakeSource.HDMI
        val value = match.groupValues[1].substringAfterLast(':').uppercase().removePrefix("WAKE_REASON_")
        if (asked == "android.policy" && (value == "KEY" || value == "POWER")) return WakeSource.REMOTE
        when (value) {
            "HDMI", "HDMI_CEC", "HDMI-CEC" -> return WakeSource.HDMI
            "CAST", "CASTING" -> return WakeSource.CAST
            "VOICE", "VOICE_ASSISTANT", "ALEXA" -> return WakeSource.VOICE
            "REMOTE", "POWER_BUTTON", "WAKE_KEY" -> return WakeSource.REMOTE
        }
    }
    return WakeSource.UNKNOWN
}

/** A voice wake needs evidence that an app was actually opened. A resumed window isn't a start. */
internal fun skipWake(source: WakeSource, appStarted: Boolean) =
    source == WakeSource.HDMI || source == WakeSource.CAST || (source == WakeSource.VOICE && appStarted)

internal enum class QuietWake { CONSOLE, LOOK, GO }

/** A wake on a TV that won't say why. An input's picture that has just come up is a console. Otherwise, where
 * there are inputs, it's worth a moment's look: a picture left alone for a second beats one covered by mistake. */
internal fun quietWake(inputs: Boolean, sinceInput: Long) = when {
    sinceInput in 0..3000 -> QuietWake.CONSOLE
    inputs -> QuietWake.LOOK
    else -> QuietWake.GO
}

internal enum class WayBack { WAIT, MOVE, START }

/**
 * How to bring the home screen back. Android holds a new start back for five seconds after Home, but
 * moves a task that's already there at once, so that comes first. Pressed on the home screen itself,
 * Home is heard before Amazon's home has covered it, and there's nothing to move until it has.
 */
internal fun wayBack(attempt: Int, front: Boolean, moved: Boolean) = when {
    moved -> WayBack.START
    front -> if (attempt == 1) WayBack.WAIT else WayBack.START
    else -> WayBack.MOVE
}

/** One request on the main looper. A successful binder call alone doesn't mean an activity started.
 * The deadline is measured from the first request and never extended by retries. [allowed] is asked
 * once: retries are the same attempt to open, so one slow wake can't use up the guard and leave the
 * Home button doing nothing for the next few minutes. */
internal class Arrival(
    private val handler: Handler,
    private val allowed: () -> Boolean,
    private val request: (Int) -> Unit,
    private val giveUp: () -> Unit,
) {
    private var at = 0L
    private var attempts = 0
    var active = false
        private set
    private var started = false
    private val check = Runnable { step() }

    fun begin() {
        finish()
        at = SystemClock.uptimeMillis()
        attempts = 0
        started = false
        active = true
        step()
    }

    private fun step() {
        if (!active) return
        val now = SystemClock.uptimeMillis()
        val deadline = at + if (started) 5000 else 3000
        if (now >= deadline) return cancel()
        if (!started && attempts < 3) {
            if (attempts == 0 && !allowed()) return cancel()
            request(++attempts)
        }
        if (active) handler.postAtTime(check, if (!started && attempts < 3) at + attempts * 950L else deadline)
    }

    fun starting() { if (active) started = true }

    fun paused() { if (started) cancel() }

    fun finish() {
        active = false
        handler.removeCallbacks(check)
    }

    fun cancel() {
        if (!active) return
        finish()
        giveUp()
    }
}
