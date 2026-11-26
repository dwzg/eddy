package app.eddy.protocol

import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PredictTest {
    private val ref = listOf(0, 111, 246, 365, 470, 603, 739, 866, 999, 1122, 1355, 1521)
        .withIndex().associate { (i, v) -> i + 1 to v }

    /** The bike's table if every gear were off by [offset] + [scale] × position. */
    private fun skewed(offset: Double, scale: Double) =
        ref.mapValues { (g, v) -> if (g == 1) v else v + (offset + scale * v).roundToInt() }

    @Test
    fun recoversShiftAndStretchFromThreeGears() {
        val truth = skewed(4.0, 0.01)
        val now = ref + listOf(3, 7, 11).associateWith { truth.getValue(it) }
        val p = Predict.fit(ref, now, setOf(3, 7, 11))
        assertTrue(p.ok, p.problem)
        assertTrue(p.worstMiss <= 1)
        val proposed = p.proposals.associate { it.gear to it.to }
        for ((g, v) in proposed) assertTrue(kotlin.math.abs(v - truth.getValue(g)) <= 1, "gear $g: $v vs ${truth[g]}")
        assertFalse(1 in proposed) // gear 1 is never proposed
        // gears below 3 and above 11 are outside the tuned range
        assertEquals(setOf(2, 12), p.proposals.filter { it.extrapolated }.map { it.gear }.toSet())
    }

    @Test
    fun refusesWhenOneGearBreaksThePattern() {
        // gears 3 and 11 sounded right as they were (quiet, no change), gear 7 needed +30:
        // no shift-and-stretch explains that, so Eddy proposes nothing
        val now = ref + (7 to ref.getValue(7) + 30)
        val p = Predict.fit(ref, now, setOf(3, 7, 11))
        assertFalse(p.ok)
        // with three gears there's no telling which one is off
        assertTrue(p.problem!!.startsWith("Gears 3, 7, 11 don't follow one pattern"), p.problem)
        assertTrue(p.proposals.isEmpty())
    }

    @Test
    fun namesTheOddGearOutWhenTheOthersAgree() {
        // 3, 7, 11 follow a pattern; gear 5 is 30 off it. The plain fit misses 7 by more than 5,
        // but leaving 5 out makes the others agree, so 5 is the one named.
        val truth = skewed(2.0, 0.01)
        val now = ref + listOf(3, 7, 11).associateWith { truth.getValue(it) } + (5 to truth.getValue(5) + 30)
        val p = Predict.fit(ref, now, setOf(3, 5, 7, 11))
        assertFalse(p.ok)
        assertTrue(p.problem!!.startsWith("Gear 5 doesn't fit the others"), p.problem)
        assertTrue(p.problem!!.contains("from what gears 3, 7, 11 suggest"), p.problem)
    }

    @Test
    fun needsEnoughGearsSpreadOut() {
        val now = ref + (2..12).associateWith { ref.getValue(it) + 5 }.filterKeys { it in setOf(3, 4, 5, 6, 7) }
        assertFalse(Predict.fit(ref, now, setOf(3, 7)).ok)
        assertFalse(Predict.fit(ref, now, setOf(4, 5, 6)).ok) // too close together
        assertFalse(Predict.fit(ref, now, setOf(1, 4, 5, 6)).ok) // gear 1 doesn't count
        assertTrue(Predict.fit(ref, now, setOf(4, 5, 7)).ok)
    }

    @Test
    fun nothingToDoWhenTunedGearsDidNotMove() {
        val p = Predict.fit(ref, ref, setOf(3, 7, 11))
        assertFalse(p.ok)
        assertTrue(p.proposals.isEmpty())
        assertTrue(p.problem!!.contains("already"))
    }

    @Test
    fun refusesAProposalThatCrossesANeighbour() {
        // gears 2 and 3 only 2 apart; the fit (within tolerance) would put gear 3 below gear 2
        val tight = mapOf(1 to 0, 2 to 100, 3 to 102, 4 to 200, 5 to 300)
        val now = tight + (2 to 120)
        val p = Predict.fit(tight, now, setOf(2, 4, 5))
        assertFalse(p.ok)
        assertTrue(p.problem!!.contains("gear 3 at or below gear 2"), p.problem)
    }
}
