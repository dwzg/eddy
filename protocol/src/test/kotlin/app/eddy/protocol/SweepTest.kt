package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SweepTest {
    @Test
    fun planGoesUpThenDownAndSkipsGearOne() {
        val stops = Sweep.plan(4)
        assertEquals(
            listOf(SweepStop(2, true), SweepStop(3, true), SweepStop(4, true), SweepStop(3, false), SweepStop(2, false)),
            stops,
        )
        // consecutive stops are one shift apart, so the sweep never jumps
        for ((a, b) in stops.zipWithNext()) assertEquals(a.gear, Sweep.approach(b))
        assertEquals(1, Sweep.approach(stops.first()))
        assertEquals(21, Sweep.plan(12).size)
    }

    @Test
    fun recheckCoversBothSidesExceptTopGear() {
        assertEquals(
            listOf(SweepStop(3, true), SweepStop(3, false), SweepStop(12, true)),
            Sweep.recheck(listOf(12, 3, 1, 3), total = 12),
        )
    }

    @Test
    fun answersMoveTheGearAndQuietAdvances() {
        var sweep = Sweep(Sweep.plan(3))
        val (afterTick, d1) = sweep.heard(towardBigger = false)
        assertEquals(-10, d1)
        val (afterRattle, d2) = afterTick.heard(towardBigger = true)
        assertEquals(5, d2)
        sweep = afterRattle.nudged(1).quiet()
        assertEquals(1, sweep.index)
        assertEquals(StopResult(-4, quiet = true), sweep.results.single())
        assertEquals(Listen(), sweep.listen) // fresh step size at the next stop
        assertEquals(SweepStop(3, true), sweep.current)
    }

    @Test
    fun finishesAfterLastStopAndStopsEarly() {
        var sweep = Sweep(Sweep.plan(3)) // 2↑ 3↑ 2↓
        repeat(3) { sweep = sweep.quiet() }
        assertTrue(sweep.finished)
        assertNull(sweep.current)
        assertEquals(sweep, sweep.quiet()) // nothing after the end

        val early = Sweep(Sweep.plan(3)).quiet().stop()
        assertTrue(early.finished)
        assertNull(early.current)
        assertEquals(1, early.results.size)
    }

    @Test
    fun flagsGearsChangedAfterSoundingGoodFromTheOtherSide() {
        // 2↑ 3↑ 4↑ 3↓ 2↓
        var sweep = Sweep(Sweep.plan(4))
        sweep = sweep.quiet() // 2↑ fine as is
        sweep = sweep.heard(false).first.quiet() // 3↑ needed a change, then quiet
        sweep = sweep.skip() // 4↑ skipped
        sweep = sweep.heard(true).first.quiet() // 3↓ needed another change: flagged
        sweep = sweep.quiet() // 2↓ fine
        assertEquals(listOf(3), sweep.flagged)
        assertEquals(setOf(2, 3), sweep.quietGears)
    }

    @Test
    fun changeBeforeTheFirstQuietIsNotFlagged() {
        // 2↑ 3↑ 2↓: gear 2 skipped going up, tuned going down
        var sweep = Sweep(Sweep.plan(3))
        sweep = sweep.heard(false).first.skip()
        sweep = sweep.quiet()
        sweep = sweep.heard(true).first.quiet()
        assertEquals(emptyList(), sweep.flagged)
    }
}
