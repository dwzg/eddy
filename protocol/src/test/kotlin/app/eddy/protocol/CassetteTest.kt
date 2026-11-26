package app.eddy.protocol

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CassetteTest {
    private val twelve = listOf(0, 111, 246, 365, 470, 603, 739, 866, 999, 1122, 1355, 1521)

    private fun rises(v: List<Int>) = v.zipWithNext().all { (a, b) -> b > a }

    @Test
    fun reshapeKeepsEndsAndCurve() {
        for (n in Cassette.SUPPORTED_SPEEDS) {
            val r = Cassette.reshape(twelve, n)
            assertEquals(n, r.size)
            assertEquals(0, r.first())
            assertEquals(1521, r.last())
            assertTrue(rises(r), "$n: $r")
        }
        assertEquals(twelve, Cassette.reshape(twelve, 12))
    }

    @Test
    fun evenSpacing() {
        assertEquals(listOf(0, 100, 200, 300, 400, 500, 600, 700, 800, 900, 1000), Cassette.even(0, 1000, 11))
        assertTrue(rises(Cassette.even(0, 12, 13))) // rounding never makes neighbours equal
    }

    @Test
    fun stretchKeepsRelativeSpacing() {
        assertEquals(listOf(0, 220, 400), Cassette.stretch(listOf(0, 110, 200), 0, 400))
        val wider = Cassette.stretch(twelve, 0, 1600)
        assertEquals(1600, wider.last())
        assertTrue(rises(wider))
    }

    @Test
    fun checkFindsProblems() {
        assertTrue(Cassette.check(twelve, knownTravel = 1521).let { it.ok && it.warnings.isEmpty() })
        assertTrue(Cassette.check(twelve.take(3), 1521).ok) // 3 speeds: the smallest the GeX supports
        assertFalse(Cassette.check(twelve.take(2), 1521).ok) // 2 speeds: unsupported
        assertFalse(Cassette.check(Cassette.even(0, 1600, 15), 1600).ok) // 15 speeds: unsupported
        assertTrue(Cassette.check(Cassette.even(0, 1600, 14), 1600).ok) // 14 speeds: the most
        assertFalse(Cassette.check(twelve.toMutableList().also { it[4] = 365 }, 1521).ok) // not rising
        val bit = twelve.toMutableList().also { it[11] = 1600 }
        Cassette.check(bit, 1521).let { assertTrue(it.ok); assertEquals(1, it.warnings.size) } // 79 past: warn
        val far = twelve.toMutableList().also { it[11] = 1700 }
        assertFalse(Cassette.check(far, 1521).ok) // 179 past: refuse
        assertTrue(Cassette.check(far, null).ok) // unknown travel: nothing to compare with
        val squeezed = twelve.toMutableList().also { it[5] = 480 }
        assertTrue(Cassette.check(squeezed, 1521).warnings.any { it.startsWith("Gears 5 and 6") })
    }

    @Test
    fun gearOneMustMatchCalibration() {
        assertTrue(Cassette.check(twelve, 1521, gearOne = 0).ok)
        assertFalse(Cassette.check(twelve.map { it + 10 }, 1600, gearOne = 0).ok)
    }

    @Test
    fun libraryRoundTrips() {
        val lib = CassetteLibrary(profiles = listOf(CassetteProfile("a", "SRAM XPLR 10-44", twelve, 1L)))
        assertEquals(lib, CassetteLibrary.fromJson(lib.toJson()))
    }


    @Test
    fun switchingSpeedsSetsTotalThenEveryGear() = runTest {
        val (fake, _, writer) = connected(startGear = 5)
        val eleven = Cassette.reshape(twelve, 11)
        val readBack = writer.applyCassette(eleven, currentTotal = 12, currentGear = 5, knownTravel = 1521, gearOne = 0)
        assertEquals(eleven, readBack.values.toList())
        assertEquals(eleven, fake.positions)
        val writes = fake.received.filter { it.cmd in Commands.SETTINGS_WRITES }
        assertEquals(Commands.SET_TOTAL_GEARS, writes.first().cmd)
        assertEquals("0b", writes.first().payload.hex())
        assertEquals((2..11).toList(), writes.drop(1).map { it.payload.u8(0) }) // gear 1 is the calibration anchor
        assertTrue(writes.drop(1).all { it.cmd == Commands.SET_GEAR_POSITION })
    }

    @Test
    fun growingToThirteen() = runTest {
        val (fake, _, writer) = connected(startGear = 12)
        val thirteen = Cassette.reshape(twelve, 13)
        writer.applyCassette(thirteen, 12, 12, 1521, 0)
        assertEquals(thirteen, fake.positions)
        assertTrue(fake.configText().contains("TOTAL_CNT:13"))
    }

    @Test
    fun sameSpeedsOnlyWritesPositions() = runTest {
        val (fake, _, writer) = connected(startGear = 5)
        val tweaked = twelve.map { if (it == 0) 0 else it + 5 }
        writer.applyCassette(tweaked, 12, 5, 1521, 0)
        assertTrue(fake.received.none { it.cmd == Commands.SET_TOTAL_GEARS })
        assertEquals(tweaked, fake.positions)
    }

    @Test
    fun refusedBeforeSendingAnything() = runTest {
        val (fake, _, writer) = connected(startGear = 12)
        val eleven = Cassette.reshape(twelve, 11)
        // in gear 12, which an 11-speed cassette doesn't have
        assertFailsWith<InvalidSettingException> { writer.applyCassette(eleven, 12, 12, 1521, 0) }
        // too far past the known travel
        assertFailsWith<InvalidSettingException> { writer.applyCassette(twelve.map { it * 2 }, 12, 5, 1521, 0) }
        // gear 1 differs from the calibration anchor
        assertFailsWith<InvalidSettingException> { writer.applyCassette(twelve.map { it + 10 }, 12, 5, 1600, 0) }
        assertEquals(listOf(Commands.HANDSHAKE), fake.received.map { it.cmd })
    }

    @Test
    fun rejectedSpeedChangeStopsBeforePositions() = runTest {
        val (fake, _, writer) = connected(startGear = 5)
        fake.rejectWrites = true
        assertFailsWith<WriteRejectedException> { writer.applyCassette(Cassette.reshape(twelve, 11), 12, 5, 1521, 0) }
        assertTrue(fake.received.none { it.cmd == Commands.SET_GEAR_POSITION })
        assertEquals(twelve, fake.positions)
    }
}
