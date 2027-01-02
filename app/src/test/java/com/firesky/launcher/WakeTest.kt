package com.firesky.launcher

import android.os.Handler
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class WakeTest {
    @Test fun homeOnTheHomeScreenWaitsToBeCoveredAndThenMovesTheTaskInsteadOfStartingAgain() {
        assertEquals(WayBack.WAIT, wayBack(1, front = true, moved = false))
        assertEquals(WayBack.MOVE, wayBack(1, front = false, moved = false))
        // The wait ran out, or the first try had nothing to move: still a move before a held-back start.
        assertEquals(WayBack.MOVE, wayBack(2, front = false, moved = false))
        // Moved without an answer, or never covered at all: a start.
        assertEquals(WayBack.START, wayBack(2, front = false, moved = true))
        assertEquals(WayBack.START, wayBack(2, front = true, moved = false))
    }

    @Test fun aResumedAppAloneNeverOwnsTheWake() {
        fun skip(reason: String, started: Boolean = false) =
            skipWake(wakeSource("Waking up from sleep (uid=1000, reason=$reason)..."), started)
        assertFalse(skip("WAKE_REASON_POWER_BUTTON", true))
        assertFalse(skip("application", true))
        assertFalse(skip("unrecognised"))
        assertTrue(skip("WAKE_REASON_HDMI"))
        assertTrue(skip("android.policy:HDMI_CEC"))
        assertTrue(skip("cast"))
        assertFalse(skip("voice"))
        assertTrue(skip("VOICE", true))
        assertFalse(skip("broadcast"))
    }

    /** The first line is a real one, from a TV running Fire OS 7. HDMI's comes from the same Android version. */
    @Test fun fireOsSaysWhoAskedBeforeItSaysWhy() {
        fun source(asked: String) = wakeSource("I/PowerManagerService( 3230): Waking up from sleep (uid=1000 reason=$asked)...")
        assertEquals(WakeSource.REMOTE, source("android.policy:KEY"))
        assertEquals(WakeSource.REMOTE, source("android.policy:POWER"))
        assertEquals(WakeSource.HDMI, source("android.server.hdmi:WAKE"))
        assertEquals(WakeSource.UNKNOWN, source("android.server.power:WAKE"))
        assertEquals(WakeSource.UNKNOWN, source("com.example.hdmi:WAKE"))
        assertEquals(WakeSource.HDMI, wakeSource("Waking up from Asleep (uid=1000, reason=WAKE_REASON_HDMI, details=android.server.hdmi:WAKE)..."))
    }

    @Test fun aLateSignalCancelsPendingRiseAndTheSecondReportDoesNotReclaimIt() {
        val wake = WakeCycle()
        assertTrue(wake.claim())
        wake.ask()
        wake.skip()
        assertFalse(wake.take())
        assertFalse(wake.claim())
        assertTrue(wake.skipped)
        wake.home()
        assertFalse(wake.skipped)
    }

    private val ctx = RuntimeEnvironment.getApplication()
    private val loop = Looper.getMainLooper()
    private fun advance(ms: Long) = shadowOf(loop).idleFor(ms, TimeUnit.MILLISECONDS)
    private var tries = 0
    private var lifted = 0
    private val arrival = Arrival(Handler(loop), { Guard.mayTry(ctx) }, { tries++ }, { lifted++ })

    @Test fun anExternalWakeCanStillYieldAfterTheBriefHasDrawn() {
        val wake = WakeCycle()
        var shown = 0
        wake.claim()
        wake.whenConfirmed(Handler(loop)) { shown++ }
        advance(2000)
        wake.skip()
        wake.home()
        advance(3200)
        assertEquals(0, shown)
        assertTrue(wake.claim())
        wake.whenConfirmed(Handler(loop)) { shown++ }
        advance(5100)
        assertEquals(1, shown)
    }

    @Test fun leavingWhileTheActivityStartsRemovesTheCoverRightAway() {
        arrival.begin()
        arrival.starting()
        arrival.paused()
        assertEquals(1, lifted)
        advance(6000)
        assertEquals(1, tries)
    }

    @Test fun successOnSecondAttemptStopsTheTimer() {
        arrival.begin()
        advance(1100)
        assertEquals(2, tries)
        arrival.finish()
        advance(6000)
        assertEquals(2, tries)
        assertEquals(0, lifted)
    }

    @Test fun aSilentStartGivesUpWithinThreeSecondsAndHomeStillWorks() {
        arrival.begin()
        advance(3000)
        assertEquals(3, tries)
        assertEquals(1, lifted)
        // Three requests, but one attempt to open: the Home button isn't refused straight after.
        assertTrue(Guard.mayTry(ctx))
        advance(8000)
        assertEquals(3, tries)
    }

    @Test fun aSlowActivityThatsReallyStartingGetsTimeWithoutDuplicateLaunches() {
        arrival.begin()
        arrival.starting()
        advance(3400)
        assertEquals(1, tries)
        assertEquals(0, lifted)
        advance(2000)
        assertEquals(1, lifted)
    }

    @Test fun leavingOrALateExternalSignalCancelsEvenBeforeTheFirstRetry() {
        arrival.begin()
        arrival.cancel()
        advance(8000)
        assertEquals(1, tries)
        assertEquals(1, lifted)
    }

    @Test fun theGuardCanDeclineEvenTheInitialRequest() {
        repeat(3) {
            // Looking doesn't count as trying.
            assertFalse(Guard.blocked(ctx))
            assertTrue(Guard.mayTry(ctx))
        }
        assertTrue(Guard.blocked(ctx))
        arrival.begin()
        advance(5000)
        assertEquals(0, tries)
        assertEquals(1, lifted)
    }

    /** Newer Fire TVs keep the log that says what woke them from apps. */
    @Test fun aWakeWithoutAReasonLeavesAConsolesPictureAlone() {
        assertEquals(QuietWake.CONSOLE, quietWake(inputs = true, sinceInput = 400))
        assertEquals(QuietWake.LOOK, quietWake(inputs = true, sinceInput = 60_000))
        // A stick has no inputs, so there's nothing to wait for.
        assertEquals(QuietWake.GO, quietWake(inputs = false, sinceInput = 60_000))
    }
}
