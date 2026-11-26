package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class ListenTest {
    @Test
    fun keepsStepWhileSameDirectionAndHalvesOnReversal() {
        var l = Listen()
        val deltas = mutableListOf<Int>()
        // ticks (move toward smaller) twice, then rattles (toward bigger), ticks, rattles, rattles
        for (towardBigger in listOf(false, false, true, false, true, true)) {
            val (n, d) = l.next(towardBigger)
            l = n
            deltas += d
        }
        assertEquals(listOf(-10, -10, 5, -2, 1, 1), deltas)
    }

    @Test
    fun neverBelowOne() {
        var l = Listen(step = 1, lastTowardBigger = true)
        val (n, d) = l.next(false)
        assertEquals(-1, d)
        assertEquals(1, n.step)
    }
}
