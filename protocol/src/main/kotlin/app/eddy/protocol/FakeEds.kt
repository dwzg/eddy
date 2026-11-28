package app.eddy.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Simulated EDS GeX, for tests and the app's demo mode.
 *
 * Behaves like the real firmware: replies use a random XOR byte,
 * frames after the handshake must carry the session key, bulk reads answer with raw 20-byte
 * packets, and the status reply is split across two notifications to exercise reassembly.
 * The defaults match a healthy 12-speed GeX (keys and values shaped like a real config block).
 */
class FakeEds(
    private val scope: CoroutineScope,
    private val password: String = DEFAULT_PASSWORD,
    gears: List<Int> = listOf(0, 111, 246, 365, 470, 603, 739, 866, 999, 1122, 1355, 1521),
    startGear: Int = 1,
    private val replyDelayMs: Long = 15,
    private val random: Random = Random.Default,
) : Transport {
    companion object {
        const val SESSION_KEY = 0x5A
        const val DEVICE_TYPE = 0x51
    }

    private var receiver: (ByteArray) -> Unit = {}
    private var authed = false
    val positions: MutableList<Int> = gears.toMutableList()
    var currentGear: Int = startGear
        private set
    /**
     * Where the derailleur physically stands. Like the real GeX, writing the current gear's
     * position (0x92) doesn't move it; the next shift into a gear or a trim does.
     */
    var standingAt: Int = positions[startGear - 1]
        private set
    var rearBatteryRaw = 804
    /** `H_NAME` in the config block, to pose as another model. */
    var modelName = "EDS GeX"
    /** Front gears (`Q_TOTAL`); above 0 the simulator reports a front derailleur. */
    var frontGears = 0
    /** KeySwitch digits; the first three are the GeX slots [ab, a, c]. */
    var keySwitch = "12102112"
        private set
    var racing = false
        private set
    var stayAwake = false
        private set
    /** When true, writes get a non-zero (failure) reply. */
    var rejectWrites = false
    /** Commands that are received but never answered, to simulate a lost reply. */
    var mute: Set<Int> = emptySet()
    /** Net calibration steps taken in gear 1. */
    var calibrationOffset = 0
        private set
    /** Set when a calibration step arrives outside gear 1. */
    var desynced = false
        private set
    /**
     * What a step outside gear 1 does. True (the model from app 2.0.13): it re-anchors gear 1
     * where the derailleur is and resets the count to 1. False: the count stays as it was.
     */
    var stepResetsCount = true
    val received = mutableListOf<Frame>()

    override fun setReceiver(receiver: (ByteArray) -> Unit) {
        this.receiver = receiver
    }

    fun configText(): String = buildString {
        append("L_Ver:3.26,L_POWER:284,R_Ver:4.33,R_POWER:286,\n")
        append("Q_Ver:${if (frontGears > 0) "3.1" else "0.0"},Q_POWER:${if (frontGears > 0) 790 else 0},H_Ver:22.4,3,H_POWER:$rearBatteryRaw,\n")
        append("H_NAME:$modelName,\n")
        append("TOTAL_CNT:${positions.size},NUM:$currentGear,PTOTECT:${if (racing) 1 else 2},KeySwitch:$keySwitch\n")
        append("RacingMode:${if (racing) 1 else 0},HRunCnt:4,RunTime:1,\n")
        append("ErrList:0x0,0x0,0x0\n")
        append("ERRCODE:0x0\n")
        positions.forEachIndexed { i, v -> append("H_GEA[${i + 1}]:$v,") }
        append("Q_TOTAL:$frontGears,Q_NUM:1,Q_PTOTECT:0,\n")
        append("ANT_Ver:6.4,Q_CODE:0x0,\n")
        append("SYSFLAG:1_0_0_0,\n")
    }

    private var configBlob = ByteArray(0)

    private fun send(raw: ByteArray, split: Boolean = false) {
        val parts = if (split && raw.size > 7) listOf(raw.copyOfRange(0, 7), raw.copyOfRange(7, raw.size)) else listOf(raw)
        scope.launch {
            for (part in parts) {
                delay(replyDelayMs)
                receiver(part)
            }
        }
    }

    private fun reply(cmd: Int, payload: ByteArray, split: Boolean = false) {
        val key = if (authed) SESSION_KEY else 0
        send(FeCodec.encode(Frame(cmd, payload, key, random.nextInt(256))), split)
    }

    /** Simulate a lever press: move one or more gears and push 0x98 like the real unit. */
    fun shift(delta: Int) {
        currentGear = (currentGear + delta).coerceIn(1, positions.size)
        standingAt = positions[currentGear - 1]
        pushGear()
    }

    /** How far one simulated trim moves the current gear (the real step is unknown). */
    var trimStep = 2

    fun pushGear() {
        val pct = Battery.percent(rearBatteryRaw)
        reply(Commands.PUSH_GEAR_REPORT, byteArrayOf(pct.toByte(), (pct ushr 8).toByte(), 28, 0, currentGear.toByte(), 0))
    }

    override suspend fun write(data: ByteArray) {
        val frame = FeCodec.decode(data)
        received += frame
        val p = frame.payload
        if (frame.cmd == Commands.HANDSHAKE) {
            if (p.toString(Charsets.US_ASCII) == password) {
                authed = true
                reply(Commands.HANDSHAKE, byteArrayOf(SESSION_KEY.toByte()))
            }
            return // wrong password: stay silent, like the real unit
        }
        if (!authed || frame.key != SESSION_KEY) return
        if (frame.cmd in mute) return
        when (frame.cmd) {
            Commands.CALIBRATION_STEP -> {
                val dir = p.u8(0)
                if (p.size != 1 || dir !in 1..4) return
                if (rejectWrites) return reply(Commands.CALIBRATION_STEP, byteArrayOf(1))
                if (dir >= 3) {
                    // trim: the current gear's position, but never gear 1 and never past a neighbour
                    if (currentGear == 1) return reply(Commands.CALIBRATION_STEP, byteArrayOf(1))
                    val i = currentGear - 1
                    val lo = positions.getOrNull(i - 1)?.plus(1) ?: 0
                    val hi = positions.getOrNull(i + 1)?.minus(1) ?: 0xFFFF
                    positions[i] = (positions[i] + if (dir == 3) trimStep else -trimStep).coerceIn(lo, hi)
                    standingAt = positions[i] // a trim moves live
                    reply(Commands.CALIBRATION_STEP, byteArrayOf(0))
                    return reply(Commands.PUSH_POSITION_REPORT, byteArrayOf(i.toByte()) + u16be(positions[i]))
                }
                if (currentGear != 1) {
                    desynced = true
                    if (stepResetsCount) currentGear = 1
                } else {
                    calibrationOffset += if (dir == 1) 1 else -1
                }
                reply(Commands.CALIBRATION_STEP, byteArrayOf(0))
            }
            Commands.STATUS -> reply(
                Commands.STATUS,
                u16be(rearBatteryRaw) + u16be(286) + byteArrayOf(currentGear.toByte(), 0) +
                    u16be(0) + u16be(284) + byteArrayOf(1, 0, if (racing) 1 else 0),
                split = true,
            )
            Commands.CURRENT_GEAR -> reply(Commands.CURRENT_GEAR, byteArrayOf(currentGear.toByte()))
            Commands.CHAIN_PROTECTION_READ -> reply(Commands.CHAIN_PROTECTION_READ, byteArrayOf(1, 0, 0, 0, 0, 0, 0, 0))
            Commands.DEVICE_MAC -> reply(
                Commands.DEVICE_MAC,
                byteArrayOf(p[0], 0xC0.toByte(), 0xFF.toByte(), 0xEE.toByte(), 0, 0, p[0]),
            )
            Commands.CONFIG_START -> {
                val text = configText().toByteArray(Charsets.UTF_8)
                configBlob = text + ByteArray((16 - text.size % 16) % 16)
                val total = configBlob.size / 16
                reply(
                    Commands.CONFIG_START,
                    u16be(total) + u16be(Crc16.modbus(configBlob)) + byteArrayOf(DEVICE_TYPE.toByte(), 0, 0, 0, 0),
                )
            }
            Commands.CONFIG_PACK -> {
                val index = p.u16(0)
                if (index * 16 < configBlob.size) {
                    send(FeCodec.encodeReadPacket(index, configBlob.copyOfRange(index * 16, index * 16 + 16)))
                }
            }
            Commands.GEAR_VALUES -> {
                val first = p.u8(1)
                val count = p.u8(2)
                val values = (first until first + count).mapNotNull { positions.getOrNull(it - 1) }
                reply(Commands.GEAR_VALUES, values.fold(ByteArray(0)) { acc, v -> acc + u16be(v) })
            }
            Commands.SET_TOTAL_GEARS -> {
                val n = p.u8(0)
                if (rejectWrites || n !in 1..14) return reply(Commands.SET_TOTAL_GEARS, byteArrayOf(1))
                // The real firmware's table for new gears is unknown; Eddy always writes a full
                // table afterwards. Here: drop extra gears, or extend with the last step.
                while (positions.size > n) positions.removeAt(positions.lastIndex)
                while (positions.size < n) {
                    val step = if (positions.size >= 2) positions[positions.lastIndex] - positions[positions.lastIndex - 1] else 100
                    positions += (positions.lastOrNull() ?: 0) + step
                }
                currentGear = currentGear.coerceAtMost(n)
                reply(Commands.SET_TOTAL_GEARS, byteArrayOf(0))
            }
            Commands.SET_GEAR_POSITION -> {
                val gear = p.u8(0)
                if (rejectWrites || gear !in 1..positions.size) return reply(Commands.SET_GEAR_POSITION, byteArrayOf(1))
                positions[gear - 1] = p.u16(1)
                reply(Commands.SET_GEAR_POSITION, byteArrayOf(0))
            }
            Commands.SHIFT -> {
                val up = p.u8(0) == 1
                if (rejectWrites) return reply(Commands.SHIFT, byteArrayOf(1))
                reply(Commands.SHIFT, byteArrayOf(0))
                if ((up && currentGear < positions.size) || (!up && currentGear > 1)) shift(if (up) 1 else -1)
            }
            Commands.BUTTON_MAP -> {
                if (rejectWrites) return reply(Commands.BUTTON_MAP, byteArrayOf(9, 9, 9, 9))
                keySwitch = "${p.u8(0)}${p.u8(1)}${p.u8(2)}" + keySwitch.drop(3)
                reply(Commands.BUTTON_MAP, p.copyOf())
            }
            Commands.SET_MODE -> {
                if (rejectWrites) return reply(Commands.SET_MODE, byteArrayOf(1))
                racing = p.u8(0) == 1
                reply(Commands.SET_MODE, byteArrayOf(0))
            }
            Commands.KEEP_AWAKE -> {
                stayAwake = p.u8(0) == 1
                reply(Commands.KEEP_AWAKE, byteArrayOf(0))
            }
            // Anything else is recorded but ignored: Eddy must never send it.
        }
    }
}
