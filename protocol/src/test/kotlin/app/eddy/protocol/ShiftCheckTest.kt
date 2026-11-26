package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ShiftCheckTest {
    @Test
    fun planGoesToTheTopAndBackToGearOne() {
        assertEquals(listOf(2, 3, 4, 3, 2, 1), ShiftCheck(4).plan)
        assertEquals(22, ShiftCheck(12).plan.size)
    }

    @Test
    fun passesWhenEveryShiftIsReported() {
        var c = ShiftCheck(4)
        for (g in c.plan) c = c.arrived(g, pushed = g != 3)
        assertTrue(c.passed)
        assertNull(c.next)
        assertEquals(listOf(3, 3), c.notPushed) // found only by asking, both times
        assertEquals(1, c.expectedNow)
    }

    @Test
    fun failsOnAShiftThatDidNotRegister() {
        val c = ShiftCheck(4).arrived(2, true).arrived(2, false)
        assertFalse(c.passed)
        assertTrue(c.finished)
        assertEquals("The shift to gear 3 didn't register: the derailleur still reports gear 2.", c.failure)
        assertEquals(c, c.arrived(3, true)) // nothing more after a failure
    }

    @Test
    fun failsWhenTheCountSkips() {
        val c = ShiftCheck(12).arrived(3, true)
        assertTrue(c.failure!!.contains("reports gear 3"))
    }

    @Test
    fun stoppingEndsWithoutPassing() {
        val c = ShiftCheck(4).arrived(2, true).stop()
        assertTrue(c.finished)
        assertFalse(c.passed)
        assertNull(c.failure)
    }
}
