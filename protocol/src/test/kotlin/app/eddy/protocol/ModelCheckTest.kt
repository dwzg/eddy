package app.eddy.protocol

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCheckTest {
    private fun config(name: String? = "EDS GeX", qTotal: Int = 0, qVer: String = "0.0") = DeviceConfig.parse(
        buildString {
            append("Q_Ver:$qVer,H_Ver:22.4,3,")
            name?.let { append("H_NAME:$it,") }
            append("TOTAL_CNT:12,Q_TOTAL:$qTotal,")
        },
    )

    @Test
    fun namesMapToModels() {
        assertEquals(EdsModel.GEX, EdsModel.fromName("EDS GeX"))
        assertEquals(EdsModel.TX, EdsModel.fromName("EDS TX"))
        assertEquals(EdsModel.TXR, EdsModel.fromName("EDS TXR"))
        assertEquals(EdsModel.TXTT, EdsModel.fromName("EDS TXTT"))
        assertEquals(EdsModel.OX2, EdsModel.fromName("EDS OX2.0"))
        assertEquals(EdsModel.OX, EdsModel.fromName("eds ox"))
        assertNull(EdsModel.fromName("Omni Gears"))
        assertNull(EdsModel.fromName(null))
    }

    @Test
    fun aOneByGexMayBeChanged() {
        val gex = ModelCheck.of(config(), "EDS GeX")
        assertTrue(gex.writable)
        assertEquals(EdsModel.GEX, gex.model)
        assertNull(gex.reason)
    }

    @Test
    fun otherModelsAreReadOnly() {
        for (name in listOf("EDS TX", "EDS TXR", "EDS TXTT", "EDS OX2.0", "EDS OX")) {
            val check = ModelCheck.of(config(name), name)
            assertFalse(check.writable, name)
            assertNotNull(check.reason)
        }
    }

    @Test
    fun theConfigNameWinsOverTheBluetoothName() {
        // a renamed or spoofed advertisement doesn't unlock writes
        assertFalse(ModelCheck.of(config("EDS TX"), "EDS GeX").writable)
        assertFalse(ModelCheck.of(config(name = null), "EDS GeX").writable)
        assertFalse(ModelCheck.of(config("Omni Gears"), "EDS GeX").writable)
    }

    @Test
    fun aGexWithAFrontDerailleurIsReadOnly() {
        assertFalse(ModelCheck.of(config(qTotal = 2), "EDS GeX").writable)
        assertFalse(ModelCheck.of(config(qVer = "3.1"), "EDS GeX").writable)
    }

    @Test
    fun withoutAConfigNothingIsWritable() {
        val check = ModelCheck.of(null, "EDS GeX")
        assertFalse(check.writable)
        assertEquals(EdsModel.GEX, check.model)
    }

    @Test
    fun aReadOnlyLinkRefusesWritesUntilAllowed() = runTest {
        val fake = FakeEds(backgroundScope, startGear = 5)
        val link = EdsLink(fake, writable = false)
        val reader = EdsReader(link)
        reader.handshake()
        assertNotNull(reader.readStatus())
        assertFailsWith<RefusedCommandException> { EdsWriter(link).setGearPosition(3, 250, 12) }
        assertFailsWith<RefusedCommandException> { EdsWriter(link).shift(true, 5, 12) }
        assertTrue(fake.sent(Commands.SET_GEAR_POSITION).isEmpty() && fake.sent(Commands.SHIFT).isEmpty())

        link.allowWrites()
        EdsWriter(link).setGearPosition(3, 250, 12)
        assertEquals(250, fake.positions[2])
    }
}
