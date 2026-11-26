package app.eddy.protocol

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TrimTest {


    @Test
    fun decodesThePositionReport() {
        assertEquals(PositionReport(gear = 5, position = 470), PositionReport.decode(byteArrayOf(4, 0x01, 0xD6.toByte())))
        assertNull(PositionReport.decode(byteArrayOf(4, 1)))
    }

    @Test
    fun trimSendsThreeOrFourAndTheDerailleurReportsTheNewPosition() = runTest {
        val (fake, link, writer) = connected(startGear = 5)
        val before = fake.positions[4]
        val pushed = async(start = CoroutineStart.UNDISPATCHED) { link.pushes.first { it.cmd == Commands.PUSH_POSITION_REPORT } }
        writer.trim(increase = true, currentGear = 5)
        val report = PositionReport.decode(pushed.await().payload)
        assertEquals(PositionReport(5, before + fake.trimStep), report)
        writer.trim(increase = false, currentGear = 5)
        assertEquals(listOf("03", "04"), fake.sent(Commands.CALIBRATION_STEP).map { it.payload.hex() })
        assertEquals(before, fake.positions[4])
        assertFalse(fake.desynced) // a trim isn't a calibration step
        assertEquals(0, fake.calibrationOffset)
    }

    @Test
    fun gearOneAndUnknownGearAreRefusedBeforeSending() = runTest {
        val (fake, _, writer) = connected(startGear = 1)
        assertFailsWith<InvalidSettingException> { writer.trim(true, currentGear = 1) }
        assertFailsWith<InvalidSettingException> { writer.trim(true, currentGear = null) }
        assertTrue(fake.sent(Commands.CALIBRATION_STEP).isEmpty())
    }

    @Test
    fun aTrimIsNeverRetried() = runTest {
        val (fake, _, writer) = connected(startGear = 4)
        fake.mute = setOf(Commands.CALIBRATION_STEP)
        assertFailsWith<NoReplyException> { writer.trim(true, 4) }
        assertEquals(1, fake.sent(Commands.CALIBRATION_STEP).size)
    }
}
