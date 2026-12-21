package com.firesky.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

private const val SECOND = 1_000_000_000L

/** One uninterrupted run of Home motion. All times come from Choreographer, in nanoseconds. */
internal class MotionTiming(private val refreshHz: Float, pictureFps: Int) {
    // At 59.94 Hz an exact 30 Hz timer eventually presents two frames one refresh apart.
    private fun interval(rate: Int): Long {
        if (refreshHz in 20f..240f) {
            val ticks = (refreshHz / rate).roundToInt()
            if (abs(ticks * rate - refreshHz) < .5f) return (SECOND.toDouble() * ticks / refreshHz).toLong()
        }
        return SECOND / rate
    }

    // Use a whole number of TV refreshes per blend. Start conservatively and try a faster
    // cadence only once per run, after two seconds with room to spare.
    private val faster = when (refreshHz) {
        in 59f..61f, in 89f..91f, in 119f..121f -> 30
        in 49f..51f, in 99f..101f -> 25
        else -> 20
    }
    var fps = 20
        private set
    private var spare = 0
    private var late = 0
    private var nextTick = -1L
    private var lastShow = -1L
    private var step = interval(fps)
    private val period = interval(pictureFps)
    private var nextPicture = -1L
    private var lastPicture = -1L
    var elapsedMs = 0L
        private set

    // Follow the original deadline through jitter. After a stall, skip missed work.
    private fun advance(due: Long, now: Long, step: Long) =
        if (due < 0 || now - due >= step) now + step else due + step

    fun tick(now: Long): Boolean {
        if (now + 500_000 < nextTick) return false
        nextTick = advance(nextTick, now, step)
        return true
    }

    fun picture(now: Long): Boolean {
        if (now + 500_000 < nextPicture) return false
        nextPicture = advance(nextPicture, now, period)
        elapsedMs = if (lastPicture < 0) 0 else ((now - lastPicture + 500_000) / 1_000_000).coerceIn(0, 500)
        lastPicture = now
        return true
    }

    /** Include work queued before the callback and time waiting for swap. Never wait on the GPU to measure it. */
    fun presented(now: Long, elapsedNs: Long) {
        val missed = lastShow >= 0 && now - lastShow > step + 12_000_000
        lastShow = now
        if (faster == 20 || late >= 2) return
        val previous = fps
        if (fps == 20) {
            spare = if (!missed && elapsedNs < SECOND / faster * 3 / 4) spare + 1 else 0
            if (spare >= 40) fps = faster
        } else if (missed || elapsedNs > step) {
            if (++late == 2) fps = 20
        }
        if (fps != previous) {
            step = interval(fps)
            nextTick = now + step
        }
    }
}

/** The still fades over a continuous blend of *completed* pictures. A partial picture never shows. */
internal class MotionBlend {
    private var start = -1L
    private var latest = -1L
    val ready get() = start >= 0
    var from = 0
        private set
    var to = 0
        private set
    val next get() = if (ready) 1 - to else 0

    fun complete(now: Long) {
        from = to
        to = next
        if (!ready) start = now
        latest = now
    }

    fun mix(now: Long, pictureFps: Int) = if (from == to) 0f else ((now - latest) * pictureFps / 1e9f).coerceIn(0f, 1f)
    fun still(now: Long) = (1f - (now - start) / 1_200_000_000f).coerceIn(0f, 1f)
}
