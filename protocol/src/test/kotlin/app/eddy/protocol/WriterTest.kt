package app.eddy.protocol

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WriterTest {

    @Test
    fun gearPositionIsWrittenAndReadBack() = runTest {
        val (fake, link, writer) = connected()
        assertEquals(475, writer.setGearPosition(5, 475, 12))
        assertEquals(475, fake.positions[4])
        val sent = fake.received.first { it.cmd == Commands.SET_GEAR_POSITION }
        assertEquals("05 01 db", sent.payload.hex()) // u8 gear, u16 BE position
        // read back with the same chunked 0x61 requests the probe uses
        assertTrue(link.traffic.lines.any { it.contains("rear gear values 1..6") })
    }

    @Test
    fun rejectedWriteThrows() = runTest {
        val (fake, _, writer) = connected()
        fake.rejectWrites = true
        assertFailsWith<WriteRejectedException> { writer.setGearPosition(5, 475, 12) }
        assertFailsWith<WriteRejectedException> { writer.setButtons(ButtonMap.DEFAULT) }
        assertFailsWith<WriteRejectedException> { writer.setMode(racing = false, batteryPercent = 80) }
    }

    @Test
    fun invalidValuesNeverReachTheDevice() = runTest {
        val (fake, _, writer) = connected()
        assertFailsWith<InvalidSettingException> { writer.setGearPosition(13, 100, 12) }
        assertFailsWith<InvalidSettingException> { writer.setGearPosition(1, 5, 12) } // calibration anchor
        assertFailsWith<InvalidSettingException> { writer.setGearTable(mapOf(1 to 5, 2 to 120), 12) }
        assertFailsWith<InvalidSettingException> { writer.setGearPosition(0, 100, 12) }
        assertFailsWith<InvalidSettingException> { writer.setGearPosition(3, 70_000, 12) }
        assertFailsWith<InvalidSettingException> { writer.shift(up = true, currentGear = 12, totalGears = 12) }
        assertFailsWith<InvalidSettingException> { writer.shift(up = false, currentGear = 1, totalGears = 12) }
        assertFailsWith<InvalidSettingException> { writer.setMode(racing = true, batteryPercent = 25) }
        assertEquals(listOf(0x11), fake.received.map { it.cmd })
    }

    @Test
    fun keepAwakeOnItsOwn() = runTest {
        val (fake, _, writer) = connected()
        writer.setKeepAwake(true)
        assertTrue(fake.stayAwake)
        writer.setKeepAwake(false)
        assertFalse(fake.stayAwake)
        assertEquals(listOf("01", "00"), fake.received.filter { it.cmd == Commands.KEEP_AWAKE }.map { it.payload.hex() })
        assertTrue(fake.received.none { it.cmd == Commands.SET_MODE }, "the riding mode is left alone")
    }

    @Test
    fun restoreWritesEachGearInOrder() = runTest {
        val (fake, _, writer) = connected()
        val table = (2..12).associateWith { it * 100 }
        val progress = mutableListOf<Int>()
        val readBack = writer.setGearTable(table, 12) { done, _ -> progress += done }
        assertEquals(table + (1 to 0), readBack)
        assertEquals((2..12).toList(), fake.received.filter { it.cmd == Commands.SET_GEAR_POSITION }.map { it.payload.u8(0) })
        assertEquals((1..11).toList(), progress)
    }

    @Test
    fun shiftMovesOneGearAndPushes() = runTest {
        val (fake, link, writer) = connected(startGear = 5)
        val push = async { link.pushes.first { it.cmd == Commands.PUSH_GEAR_REPORT } }
        delay(1)
        writer.shift(up = true, currentGear = 5, totalGears = 12)
        assertEquals(6, GearReport.decode(push.await().payload)!!.gear)
        assertEquals(6, fake.currentGear)
        assertEquals("01", fake.received.last().payload.hex())
    }

    @Test
    fun buttonsUseTheFourByteGexPayload() = runTest {
        val (fake, _, writer) = connected()
        val swapped = ButtonMap(ab = 2, a = 1, c = 2)
        assertEquals(swapped, writer.setButtons(swapped))
        assertEquals("02 01 02 00", fake.received.last().payload.hex())
        assertEquals("212", fake.keySwitch.take(3))
        assertEquals("02112", fake.keySwitch.drop(3), "other slots untouched")
    }

    @Test
    fun modeSendsMode_thenSleepSetting() = runTest {
        val (fake, _, writer) = connected()
        writer.setMode(racing = true, batteryPercent = 80)
        assertTrue(fake.racing)
        assertTrue(fake.stayAwake)
        assertEquals(listOf(0x93 to "01", 0x63 to "01"), fake.received.drop(1).map { it.cmd to it.payload.hex() })
        writer.setMode(racing = false, batteryPercent = 80)
        assertFalse(fake.racing)
        assertFalse(fake.stayAwake)
        assertEquals(listOf(0x93 to "02", 0x63 to "00"), fake.received.takeLast(2).map { it.cmd to it.payload.hex() })
    }

    @Test
    fun configReflectsWrites() = runTest {
        val (_, link, writer) = connected()
        writer.setMode(racing = true, batteryPercent = 80)
        writer.setButtons(ButtonMap(2, 2, 1))
        val cfg = EdsReader(link).readConfig().parsed
        assertEquals(true, cfg.racingMode)
        assertEquals(ButtonMap(2, 2, 1), ButtonMap.fromKeySwitch(cfg.keySwitch))
    }

    @Test
    fun buttonMapRules() {
        assertTrue(ButtonMap.DEFAULT.canShiftBothWays)
        assertFalse(ButtonMap(1, 1, 1).canShiftBothWays)
        assertEquals(ButtonMap(1, 2, 1), ButtonMap.fromKeySwitch("12102112"))
        assertEquals(null, ButtonMap.fromKeySwitch("12"))
        assertEquals(null, ButtonMap.fromKeySwitch("130"))
    }

    @Test
    fun neighbourRange() {
        val t = mapOf(1 to 0, 2 to 111, 3 to 246)
        assertEquals(0..0, EdsWriter.allowedRange(1, t)) // gear 1: calibration only
        assertEquals(1..245, EdsWriter.allowedRange(2, t))
        assertEquals(112..0xFFFF, EdsWriter.allowedRange(3, t))
    }
}
