package app.eddy.protocol

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class CodecTest {
    @Test
    fun crcCheckValue() {
        assertEquals(0x4B37, Crc16.modbus("123456789".toByteArray()))
    }

    @Test
    fun roundTrip() {
        val rnd = Random(42)
        repeat(1000) {
            val f = Frame(rnd.nextInt(256), rnd.nextBytes(rnd.nextInt(14)), rnd.nextInt(256), rnd.nextInt(256))
            assertEquals(f, FeCodec.decode(FeCodec.encode(f)))
        }
    }

    @Test
    fun defaultHandshakeFrameMatchesSpec() {
        val frame = FeCodec.encode(Frame(Commands.HANDSHAKE, DEFAULT_PASSWORD.toByteArray()))
        assertEquals("fe 32 00 11 08 79 4f 54 6d 4b 35 30 7a 1d 90", frame.hex())
    }

    // Frames captured from a real GeX (capture_known_good.txt).
    @Test
    fun decodesRealReplies() {
        val hs = FeCodec.decode(hexBytes("fe fb 00 d8 c8 00 ea 27"))
        assertEquals(0x11, hs.cmd)
        assertEquals("c9", hs.payload.hex())

        val status = FeCodec.decode(hexBytes("fe 0f 14 bd d0 de c5 dc c2 dc dd dd dd dc c4 dc dd dd 06 0c"))
        assertEquals(0x60, status.cmd)
        assertEquals("03 18 01 1f 01 00 00 00 01 19 01 00 00", status.payload.hex())

        val table = FeCodec.decode(hexBytes("fe 4f d4 7c 11 1d 1d 1d 72 1d eb 1c 70 1c cb 1f 46 fb 39"))
        assertEquals("00 00 00 6f 00 f6 01 6d 01 d6 02 5b", table.payload.hex())
    }

    @Test
    fun encodesLikeTheProbe() {
        assertEquals("fe 32 c9 60 02 00 0c 08 63", FeCodec.encode(Frame(0x60, byteArrayOf(0, 12), 0xC9)).hex())
        assertEquals("fe 32 c9 fb 03 00 00 51 f5 e8", FeCodec.encode(Frame(0xFB, hexBytes("00 00 51"), 0xC9)).hex())
    }

    @Test
    fun rejectsCorruptFrames() {
        val good = hexBytes("fe 23 38 66 f0 f0 39 79")
        val bad = good.copyOf().also { it[5] = (it[5] + 1).toByte() }
        assertFailsWith<ProtocolException> { FeCodec.decode(bad) }
        assertFailsWith<ProtocolException> { FeCodec.decode(hexBytes("fe 32 00")) }
    }

    @Test
    fun readPacket() {
        val pkt = hexBytes("8c 67 00 00 4c 5f 56 65 72 3a 33 2e 32 36 2c 4c 5f 50 4f 57")
        val p = FeCodec.decodeReadPacket(pkt)
        assertEquals(0, p.index)
        assertEquals("L_Ver:3.26,L_POW", p.data.toString(Charsets.UTF_8))
        assertContentEquals(pkt, FeCodec.encodeReadPacket(0, p.data))
    }

    @Test
    fun assemblerReassemblesSplitFramesAndSkipsJunk() {
        val frames = mutableListOf<Frame>()
        val packets = mutableListOf<ReadPacket>()
        val a = FrameAssembler({ frames += it }, { packets += it })
        val status = hexBytes("fe 0f 14 bd d0 de c5 dc c2 dc dd dd dd dc c4 dc dd dd 06 0c")
        val gear = hexBytes("fe 23 38 66 f0 f0 39 79")
        a.accept(byteArrayOf(0x01, 0x02) + status.copyOfRange(0, 6))
        a.accept(status.copyOfRange(6, status.size) + gear)
        a.accept(hexBytes("8c 67 00 00 4c 5f 56 65 72 3a 33 2e 32 36 2c 4c 5f 50 4f 57"))
        assertEquals(listOf(0x60, 0x97), frames.map { it.cmd })
        assertEquals(listOf(0), packets.map { it.index })
    }

    @Test
    fun statusDecode() {
        val s = Status.decode(hexBytes("03 24 01 1e 0c 00 00 00 01 1c 01 00 00"))
        assertEquals(804, s.rearBatteryRaw)
        assertEquals(80, s.rearBatteryPercent)
        assertEquals(2.86, s.rightShifterVolts)
        assertEquals(2.84, s.leftShifterVolts)
        assertEquals(12, s.byte4)
        assertEquals(0, s.byte12)
    }

    @Test
    fun gearReportDecode() {
        assertEquals(GearReport(80, 28, 10, 0), GearReport.decode(hexBytes("50 00 1c 00 0a 00")))
        assertNull(GearReport.decode(hexBytes("50 00")))
    }

    @Test
    fun battery() {
        assertEquals(100, Battery.percent(830))
        assertEquals(30, Battery.percent(745))
        assertEquals(0, Battery.percent(600))
        assertEquals(75, Battery.percent(792))
    }
}
