package app.eddy.protocol

import java.util.Locale

/**
 * Wheeltop EDS "FE frame" codec.
 *
 * Wire format (multi-byte values big-endian):
 *
 *     FE | R+0x32 | key^R | cmd^R | len^R | payload[i]^R ... | CRC16 hi | CRC16 lo
 *
 * R is a per-frame random byte. The app always sends R = 0; the device replies with a
 * random R. The CRC is CRC-16/MODBUS over every preceding byte, after the XOR step.
 */

open class EdsException(message: String, cause: Throwable? = null) : Exception(message, cause)
class ProtocolException(message: String) : EdsException(message)

object Crc16 {
    /** CRC-16/MODBUS over data[from until to]. */
    fun modbus(data: ByteArray, from: Int = 0, to: Int = data.size): Int {
        var crc = 0xFFFF
        for (i in from until to) {
            crc = crc xor (data[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }
}

class Frame(val cmd: Int, val payload: ByteArray = ByteArray(0), val key: Int = 0, val rand: Int = 0) {
    override fun equals(other: Any?): Boolean =
        other is Frame && cmd == other.cmd && key == other.key && rand == other.rand &&
            payload.contentEquals(other.payload)

    override fun hashCode(): Int = ((cmd * 31 + key) * 31 + rand) * 31 + payload.contentHashCode()
    override fun toString(): String = "Frame(cmd=${cmd.hex2()}, key=${key.hex2()}, payload=${payload.hex()})"
}

/** A bulk config-read reply (to 0xFB): raw 20 bytes, not an FE frame. */
class ReadPacket(val index: Int, val data: ByteArray)

object FeCodec {
    const val PREFIX = 0xFE

    /** The device accepts at most 13 payload bytes, so a frame is at most 20 bytes. */
    const val MAX_PAYLOAD = 13

    fun encode(frame: Frame): ByteArray {
        require(frame.payload.size <= 255) { "payload too long" }
        val r = frame.rand and 0xFF
        val n = frame.payload.size
        val out = ByteArray(5 + n + 2)
        out[0] = PREFIX.toByte()
        out[1] = (r + 50).toByte()
        out[2] = (frame.key xor r).toByte()
        out[3] = (frame.cmd xor r).toByte()
        out[4] = (n xor r).toByte()
        for (i in 0 until n) out[5 + i] = ((frame.payload[i].toInt() and 0xFF) xor r).toByte()
        val crc = Crc16.modbus(out, 0, out.size - 2)
        out[out.size - 2] = (crc ushr 8).toByte()
        out[out.size - 1] = crc.toByte()
        return out
    }

    fun decode(buf: ByteArray): Frame {
        if (buf.size < 7 || buf.u8(0) != PREFIX) throw ProtocolException("not an FE frame")
        if (Crc16.modbus(buf, 0, buf.size - 2) != buf.u16(buf.size - 2)) throw ProtocolException("CRC mismatch")
        val r = (buf.u8(1) - 50) and 0xFF
        val key = buf.u8(2) xor r
        val cmd = buf.u8(3) xor r
        val length = buf.u8(4) xor r
        if (5 + length + 2 != buf.size) throw ProtocolException("length field $length does not match frame size ${buf.size}")
        val payload = ByteArray(length) { ((buf.u8(5 + it)) xor r).toByte() }
        return Frame(cmd, payload, key, r)
    }

    /** True if [buf] is exactly one valid FE frame. */
    fun isFrame(buf: ByteArray): Boolean = try {
        decode(buf); true
    } catch (_: ProtocolException) {
        false
    }

    /** `CRC16 BE (over bytes 2..19) | u16 pack index | 16 data bytes`. */
    fun decodeReadPacket(buf: ByteArray): ReadPacket {
        if (buf.size != 20) throw ProtocolException("read packet must be 20 bytes")
        if (Crc16.modbus(buf, 2, 20) != buf.u16(0)) throw ProtocolException("CRC mismatch")
        return ReadPacket(buf.u16(2), buf.copyOfRange(4, 20))
    }

    fun encodeReadPacket(index: Int, data: ByteArray): ByteArray {
        require(data.size == 16)
        val body = byteArrayOf((index ushr 8).toByte(), index.toByte()) + data
        val crc = Crc16.modbus(body)
        return byteArrayOf((crc ushr 8).toByte(), crc.toByte()) + body
    }
}

/**
 * Splits the notify stream into FE frames and bulk-read packets.
 *
 * A 20-byte notification that is not a valid FE frame but has a valid leading CRC is a
 * bulk-read packet. Everything else is appended to a stream buffer and cut into FE frames
 * (replies may arrive split across notifications). Not thread-safe: callers serialise.
 */
class FrameAssembler(
    private val onFrame: (Frame) -> Unit,
    private val onReadPacket: (ReadPacket) -> Unit,
    private val onNote: (String) -> Unit = {},
) {
    private var stream = ByteArray(0)

    fun accept(data: ByteArray) {
        if (data.size == 20 && !FeCodec.isFrame(data)) {
            try {
                onReadPacket(FeCodec.decodeReadPacket(data))
                return
            } catch (_: ProtocolException) {
                // not a read packet either: treat as stream data
            }
        }
        stream += data
        drain()
    }

    private fun drain() {
        while (stream.isNotEmpty()) {
            if (stream.u8(0) != FeCodec.PREFIX) {
                val start = stream.indexOfFirst { (it.toInt() and 0xFF) == FeCodec.PREFIX }
                val cut = if (start < 0) stream.size else start
                onNote("dropped $cut unframed bytes: ${stream.copyOfRange(0, cut).hex()}")
                stream = stream.copyOfRange(cut, stream.size)
                continue
            }
            if (stream.size < 5) return
            val r = (stream.u8(1) - 50) and 0xFF
            val length = stream.u8(4) xor r
            if (length > FeCodec.MAX_PAYLOAD) {
                stream = stream.copyOfRange(1, stream.size)
                continue
            }
            val total = length + 7
            if (stream.size < total) return
            val raw = stream.copyOfRange(0, total)
            val frame = try {
                FeCodec.decode(raw)
            } catch (e: ProtocolException) {
                onNote("bad frame (${e.message}): ${raw.hex()}")
                stream = stream.copyOfRange(1, stream.size)
                continue
            }
            stream = stream.copyOfRange(total, stream.size)
            onFrame(frame)
        }
    }
}

// ---- byte helpers -----------------------------------------------------------

fun ByteArray.u8(i: Int): Int = this[i].toInt() and 0xFF
fun ByteArray.u16(i: Int): Int = (u8(i) shl 8) or u8(i + 1)
fun ByteArray.u16le(i: Int): Int = u8(i) or (u8(i + 1) shl 8)
fun ByteArray.hex(): String = joinToString(" ") { "%02x".format(Locale.US, it.toInt() and 0xFF) }
fun Int.hex2(): String = "0x%02X".format(Locale.US, this)

/** Parses "fe 32 00 11" (spaces optional) into bytes. */
fun hexBytes(s: String): ByteArray {
    val clean = s.filter { !it.isWhitespace() }
    require(clean.length % 2 == 0) { "odd hex length" }
    return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}

fun u16be(v: Int): ByteArray = byteArrayOf((v ushr 8).toByte(), v.toByte())
