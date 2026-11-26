package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConfigTest {
    private val sample = """
        L_Ver:3.26,L_POWER:281,R_Ver:4.33,R_POWER:287,
        Q_Ver:0.0,Q_POWER:0,H_Ver:22.4,3,H_POWER:792,
        H_NAME:EDS GeX,
        TOTAL_CNT:12,NUM:1,PTOTECT:2,KeySwitch:12102112
        RacingMode:0,HRunCnt:753,RunTime:98,
        ErrList:0x0,0x0,0x0
        ERRCODE:0x0
        H_GEA[1]:0,H_GEA[2]:111,H_GEA[3]:246,H_GEA[10]:1122,Q_TOTAL:0,
    """.trimIndent()

    @Test
    fun parsesGexBlock() {
        val c = DeviceConfig.parse(sample)
        assertEquals("22.4,3", c.entries["H_Ver"])
        assertEquals("0x0,0x0,0x0", c.errorList)
        assertEquals("EDS GeX", c.name)
        assertEquals(12, c.totalGears)
        assertEquals(1, c.currentGear)
        assertEquals(false, c.racingMode)
        assertEquals(792, c.rearBatteryRaw)
        assertEquals(2.81, c.leftShifterVolts)
        assertEquals(mapOf(1 to 0, 2 to 111, 3 to 246, 10 to 1122), c.gearPositions)
        assertEquals(listOf(1, 2, 3, 10), c.gearPositions.keys.toList())
    }

    @Test
    fun versionsAreLabelled() {
        val v = DeviceConfig.parse(sample).versions.toMap()
        assertEquals("22.4", v["Rear derailleur"]) // sent as "22.4,3"; the official app shows 22.4
        assertEquals("3.26", v["Left shifter"])
        assertEquals("4.33", v["Right shifter"])
        assertEquals(null, v["Front derailleur"]) // Q_Ver:0.0 = not fitted
    }

    @Test
    fun buttonMapping() {
        val b = DeviceConfig.parse(sample).buttons
        assertEquals(8, b.size)
        assertEquals("ab", b[0].slot)
        assertEquals(ButtonAction.REAR_DOWN, b[0].action) // right second: smaller sprocket
        assertEquals(ButtonAction.REAR_UP, b[1].action) // right main: bigger sprocket
        assertEquals(ButtonAction.REAR_DOWN, b[2].action) // left lever
        assertEquals(ButtonAction.NONE, b[3].action)
    }

    @Test
    fun faults() {
        assertNull(describeFault("0x0"))
        assertEquals(true, describeFault("0x40")?.contains("Initial Calibration"))
    }

    @Test
    fun blobPaddingStripped() {
        assertEquals("A:1,", DeviceConfig.blobToText("A:1,".toByteArray() + ByteArray(12)))
    }
}
