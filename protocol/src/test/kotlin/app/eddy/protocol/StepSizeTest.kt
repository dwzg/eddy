package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StepSizeTest {
    private val table = mapOf(1 to 0, 2 to 111, 3 to 246)

    @Test
    fun unitsPerStepFromTheFirstGap() {
        val s = StepSize.measure(37, table, plusTowardBigger = true)!!
        assertEquals(3.0, s.unitsPerStep)
        assertEquals(15, s.unitsTowardBigger(5))
        assertEquals(-6, s.unitsTowardBigger(-2))
    }

    @Test
    fun invertedPlusFlipsTheSign() {
        val s = StepSize.measure(37, table, plusTowardBigger = false)!!
        assertEquals(-15, s.unitsTowardBigger(5)) // "+" moved toward the smaller sprockets
    }

    @Test
    fun noResultWithoutStepsOrGap() {
        assertNull(StepSize.measure(0, table, true))
        assertNull(StepSize.measure(-4, table, true))
        assertNull(StepSize.measure(10, mapOf(1 to 100, 2 to 100), true))
        assertNull(StepSize.measure(10, mapOf(1 to 0), true))
    }

    @Test
    fun jsonRoundTrip() {
        val s = StepSize(12, 111, plusTowardBigger = false, measuredAt = 42)
        assertEquals(s, StepSize.fromJson(s.toJson()))
        assertNull(StepSize.fromJson("""{"steps":0,"gap":111,"plusTowardBigger":true}"""))
        assertNull(StepSize.fromJson("nonsense"))
    }
}
