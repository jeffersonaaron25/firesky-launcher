package com.firesky.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTimingTest {
    private val ms = 1_000_000L

    @Test fun latePicturesStillMoveTheWaterWithoutCountingTimeAway() {
        val waves = CloudDrift(CloudDrift.WAVES)
        waves.step(1000, 1f, 0)
        assertEquals(.25f, waves.step(1250, 1f, 250), .0001f)
        assertEquals(.55f, waves.step(1550, 1f, 300), .0001f)
        assertEquals(.55f, waves.step(80_000, 1f, 0), .0001f)
        assertEquals(.75f, waves.step(80_200, 1f, 200), .0001f)
    }

    @Test fun aSlowDisplayKeepsTheOriginalCadenceWithoutDriftOrCatchUpBursts() {
        val clock = MotionTiming(60f, 5)
        val frames = mutableListOf<Int>()
        val pictures = mutableListOf<Int>()
        for (v in 0 until 600) {
            val now = v * 1_000_000_000L / 60
            if (!clock.tick(now)) continue
            frames += v
            if (clock.picture(now)) pictures += v
            clock.presented(now, 37 * ms)
        }
        assertEquals((0 until 600 step 3).toList(), frames)
        assertEquals((0 until 600 step 12).toList(), pictures)
        val afterStall = 12_000 * ms
        assertTrue(clock.tick(afterStall))
        assertTrue(clock.picture(afterStall))
        assertTrue(clock.elapsedMs in 1..500)
        assertFalse(clock.tick(afterStall + 17 * ms))
        assertFalse(clock.picture(afterStall + 17 * ms))
    }

    @Test fun spareTimeCanRaiseOnlyTheBlendRateAndOverrunsBackItOff() {
        for ((refresh, target) in listOf(60f to 30, 59.94f to 30, 50f to 25)) {
            val clock = MotionTiming(refresh, 5)
            var pictures = 0
            for (v in 0 until refresh.toInt() * 6) {
                val now = (v * 1e9 / refresh).toLong()
                if (!clock.tick(now)) continue
                if (clock.picture(now)) pictures++
                clock.presented(now, 8 * ms)
            }
            assertEquals(target, clock.fps)
            assertEquals(30, pictures)
            for (v in 360..480) {
                val now = (v * 1e9 / refresh).toLong()
                if (clock.tick(now)) clock.presented(now, 47 * ms)
            }
            assertEquals(20, clock.fps)
        }
    }

    @Test fun aFractionalRefreshRateDoesNotCreateAnExtraShortTickOrAFalseOverrun() {
        val clock = MotionTiming(59.94f, 5)
        val fastFrames = mutableListOf<Int>()
        for (v in 0..3600) {
            val now = (v * 1e9 / 59.94).toLong()
            if (clock.tick(now)) {
                if (clock.fps == 30) fastFrames += v
                clock.presented(now, 8 * ms)
            }
        }
        assertTrue(fastFrames.size > 1600)
        assertTrue(fastFrames.zipWithNext().all { (a, b) -> b - a == 2 })
        // One genuinely slow tick is tolerated. The second drops back for this run.
        clock.presented(60_093 * ms, 47 * ms)
        assertEquals(30, clock.fps)
        clock.presented(60_127 * ms, 47 * ms)
        assertEquals(20, clock.fps)
        repeat(100) { clock.presented((60_177L + 50 * it) * ms, 8 * ms) }
        assertEquals(20, clock.fps)
    }

    @Test fun theFirstPictureLivesOnlyInOneSlotAndRestartNeverReadsOldSlots() {
        repeat(3) {
            val blend = MotionBlend()
            assertEquals(0, blend.next)
            for (i in 0..32) {
                val slot = blend.next
                val time = (i + 1) * 200 * ms
                blend.complete(time)
                assertEquals(slot, blend.to)
                assertEquals(1 - slot, blend.next)
                assertEquals(if (i == 0) 0 else 1 - slot, blend.from)
                assertEquals(if (i == 0) 0f else .5f, blend.mix(time + 100 * ms, 5), .0001f)
            }
        }
    }

    @Test fun aMissedTickDoesNotShiftEveryFollowingPictureOrCarryOverToANewRun() {
        val clock = MotionTiming(60f, 5)
        assertTrue(clock.picture(100 * ms))
        assertEquals(0L, clock.elapsedMs)
        assertTrue(clock.picture(350 * ms))
        assertEquals(250L, clock.elapsedMs)
        assertTrue(clock.picture(500 * ms))
        assertEquals(150L, clock.elapsedMs)
        assertFalse(clock.picture(699 * ms))
        assertTrue(clock.picture(700 * ms))
        assertEquals(0L, MotionTiming(60f, 5).elapsedMs)
    }

    @Test fun openingFadeBlendsTheMovingPicturesEvenBeforeTheStillDisappears() {
        val blend = MotionBlend()
        assertFalse(blend.ready)
        blend.complete(100 * ms)
        assertEquals(0, blend.from)
        assertEquals(0, blend.to)
        assertEquals(1f, blend.still(100 * ms), 0f)
        blend.complete(300 * ms)
        assertEquals(0, blend.from)
        assertEquals(1, blend.to)
        assertEquals(.5f, blend.mix(400 * ms, 5), .001f)
        assertEquals(.75f, blend.still(400 * ms), .001f)
        assertEquals(1f, blend.mix(510 * ms, 5), 0f)
        blend.complete(510 * ms)
        assertEquals(1, blend.from)
        assertEquals(0, blend.to)
        assertEquals(0f, blend.mix(510 * ms, 5), 0f)
        assertEquals(0f, blend.still(1300 * ms), 0f)
    }
}
