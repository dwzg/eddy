package app.eddy.protocol

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CalibrationTest {


    @Test
    fun stepsInGearOne() = runTest {
        val (fake, _, writer) = connected(startGear = 1)
        writer.calibrationStep(increase = true, currentGear = 1)
        writer.calibrationStep(increase = true, currentGear = 1)
        writer.calibrationStep(increase = false, currentGear = 1)
        assertEquals(listOf("01", "01", "02"), fake.sent(Commands.CALIBRATION_STEP).map { it.payload.hex() })
        assertEquals(1, fake.calibrationOffset)
        assertFalse(fake.desynced)
    }

    @Test
    fun refusedOutsideGearOne() = runTest {
        val (fake, _, writer) = connected(startGear = 5)
        assertFailsWith<InvalidSettingException> { writer.calibrationStep(true, currentGear = 5) }
        assertFailsWith<InvalidSettingException> { writer.calibrationStep(true, currentGear = null) }
        assertTrue(fake.sent(Commands.CALIBRATION_STEP).isEmpty())
        assertFalse(fake.desynced)
    }

    @Test
    fun recoveryStepOutsideGearOneOnlyWhenConfirmed() = runTest {
        val (fake, link, writer) = connected(startGear = 2)
        // the rider says the chain is on the smallest sprocket although the count says 2
        writer.calibrationStep(increase = false, currentGear = 2, countIsWrong = true)
        assertEquals(1, fake.sent(Commands.CALIBRATION_STEP).size)
        assertEquals(1, EdsReader(link).readCurrentGear(), "the step re-anchored gear 1")
        assertFailsWith<InvalidSettingException> { writer.calibrationStep(true, currentGear = null, countIsWrong = true) }
    }

    @Test
    fun otherPayloadsNeverLeave() = runTest {
        val (fake, link, _) = connected(startGear = 1)
        for (p in listOf(byteArrayOf(5), byteArrayOf(0), byteArrayOf(-1), byteArrayOf(), byteArrayOf(1, 1), byteArrayOf(3, 3))) {
            assertFailsWith<RefusedCommandException> { link.request(Commands.CALIBRATION_STEP, p) }
        }
        assertTrue(fake.sent(Commands.CALIBRATION_STEP).isEmpty())
    }

    @Test
    fun relativeCommandsAreNeverRetried() = runTest {
        val (fake, _, writer) = connected(startGear = 1)
        fake.mute = setOf(Commands.CALIBRATION_STEP, Commands.SHIFT)
        assertFailsWith<NoReplyException> { writer.calibrationStep(true, 1) }
        assertFailsWith<NoReplyException> { writer.shift(up = true, currentGear = 1, totalGears = 12) }
        assertEquals(1, fake.sent(Commands.CALIBRATION_STEP).size, "one step, not three")
        assertEquals(1, fake.sent(Commands.SHIFT).size, "one shift, not three")
    }
}
