package app.eddy.protocol

import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Something that carries raw notify/write bytes: Android GATT, or the simulator. */
interface Transport {
    /** Install the callback for every notification. May be called from any thread. */
    fun setReceiver(receiver: (ByteArray) -> Unit)

    suspend fun write(data: ByteArray)
}

object Commands {
    const val HANDSHAKE = 0x11
    const val STATUS = 0x60
    const val GEAR_VALUES = 0x61
    const val DEVICE_MAC = 0x64
    const val CHAIN_PROTECTION_READ = 0x67
    const val CURRENT_GEAR = 0x97
    const val CONFIG_START = 0xFA
    const val CONFIG_PACK = 0xFB

    const val PUSH_GEAR_REPORT = 0x98
    /** Pushed by the derailleur, apparently after a trim: the current gear's stored position. */
    const val PUSH_POSITION_REPORT = 0x68

    // Settings writes, as the official app 2.0.13 sends them for the GeX.
    /** `u8 speeds`: number of rear gears (cassette change). Followed by a full 0x92 table. */
    const val SET_TOTAL_GEARS = 0x91
    /** `u8 gear, u16 position`: absolute position of one rear gear. */
    const val SET_GEAR_POSITION = 0x92
    /** `u8`: 1 = Racing, 2 = Standard. */
    const val SET_MODE = 0x93
    /** `u8`: 1 = stay awake, 0 = sleep allowed. Sent after every mode change. */
    const val KEEP_AWAKE = 0x63
    /** `u8 ab, u8 a, u8 c, u8 b`: button map; the GeX app sends b = 0. */
    const val BUTTON_MAP = 0x9C
    /** `u8`: 1 = one gear up (bigger sprocket), 2 = one gear down. Same as a lever tap. */
    const val SHIFT = 0x99
    /**
     * `u8`: one initial-calibration step on the GeX, 1 = "+" (increase), 2 = "−" (decrease).
     * Re-anchors gear 1, so it is only valid with the chain on the smallest sprocket.
     * The official app's live trim (`03`/`04`) uses the same command and is refused.
     */
    const val CALIBRATION_STEP = 0x95

    /**
     * Commands that only read state. Same set as the read-only probe used to capture real traffic.
     */
    val READ_ONLY: Set<Int> = setOf(
        HANDSHAKE, STATUS, GEAR_VALUES, DEVICE_MAC, CHAIN_PROTECTION_READ,
        CURRENT_GEAR, CONFIG_START, CONFIG_PACK,
    )

    /** The writes Eddy understands well enough to offer. */
    val SETTINGS_WRITES: Set<Int> = setOf(CALIBRATION_STEP, SET_TOTAL_GEARS, SET_GEAR_POSITION, SET_MODE, KEEP_AWAKE, BUTTON_MAP, SHIFT)

    /**
     * Everything Eddy may send. 0x95 is allowed only with the payloads in
     * [PAYLOAD_RULES] (calibration step or trim). Deliberately absent: 0x94 (set current gear), 0x62 (continuous shift), 0xBA (factory reset), 0x90 (shutdown), 0x65 (pairing),
     * 0x66 (chain protection), firmware upgrade and all front-derailleur commands.
     */
    val ALLOWED: Set<Int> = READ_ONLY + SETTINGS_WRITES

    /** Commands that are allowed only with particular payloads. */
    val PAYLOAD_RULES: Map<Int, (ByteArray) -> Boolean> = mapOf(
        // 01/02 = calibration step, 03/04 = trim of the current gear; nothing else
        CALIBRATION_STEP to { p -> p.size == 1 && p[0].toInt() in 1..4 },
    )
}

class RefusedCommandException(cmd: Int, why: String = "not in Eddy's allowlist") :
    EdsException("refusing to send command ${cmd.hex2()}: $why")

class NoReplyException(cmd: Int, tries: Int) : EdsException("no reply to ${cmd.hex2()} after $tries tries")
class DisconnectedException(reason: String) : EdsException(reason)

/** Timestamped record of every byte sent and received. Thread-safe. */
class TrafficLog(private val clock: () -> Long = System::nanoTime) {
    private val t0 = clock()
    private val _lines = ArrayList<String>()
    val lines: List<String> get() = synchronized(_lines) { _lines.toList() }

    private fun stamp() = "%9.3f".format(Locale.US, (clock() - t0) / 1e9)
    private fun add(line: String) = synchronized(_lines) { _lines += line }

    fun tx(data: ByteArray, note: String = "") = add("${stamp()} TX ${data.hex()}" + if (note.isEmpty()) "" else "   # $note")
    fun rx(data: ByteArray) = add("${stamp()} RX ${data.hex()}")
    fun note(text: String) = add("${stamp()} -- $text")
}

/**
 * Request/response layer over a [Transport]: frames each request with the session key,
 * matches replies by command byte, and forwards everything unrequested as a push.
 * One request is in flight at a time.
 */
class EdsLink(
    private val transport: Transport,
    val traffic: TrafficLog = TrafficLog(),
    private val allowed: Set<Int> = Commands.ALLOWED,
    writable: Boolean = true,
) {
    @Volatile var key: Int = 0

    /**
     * When false, only [Commands.READ_ONLY] commands go out, whatever [allowed] says. Eddy opens
     * every session read-only and calls [allowWrites] once it has confirmed a supported model.
     */
    @Volatile var writable: Boolean = writable
        private set

    fun allowWrites() {
        writable = true
        traffic.note("writes allowed")
    }

    private val lock = Any()
    private val pending = HashMap<Int, CompletableDeferred<Frame>>()
    private val readPackets = Channel<ReadPacket>(Channel.UNLIMITED)
    private val _pushes = MutableSharedFlow<Frame>(extraBufferCapacity = 64)
    private val requestMutex = Mutex()
    @Volatile private var closedReason: String? = null

    /** Unsolicited frames, e.g. 0x98 gear reports. */
    val pushes: SharedFlow<Frame> = _pushes.asSharedFlow()

    private val assembler = FrameAssembler(::dispatch, { readPackets.trySend(it) }, traffic::note)

    init {
        transport.setReceiver { data ->
            traffic.rx(data)
            synchronized(lock) { assembler.accept(data) }
        }
    }

    private fun dispatch(frame: Frame) {
        // called with `lock` held
        traffic.note("frame cmd=${frame.cmd.hex2()} payload=${frame.payload.hex()}")
        val waiter = pending.remove(frame.cmd)
        if (waiter != null && !waiter.isCompleted) waiter.complete(frame) else _pushes.tryEmit(frame)
    }

    /** Fail every waiting request, e.g. when the BLE connection drops. */
    fun close(reason: String) {
        closedReason = reason
        traffic.note(reason)
        synchronized(lock) {
            pending.values.forEach { it.completeExceptionally(DisconnectedException(reason)) }
            pending.clear()
        }
    }

    private fun check(cmd: Int) {
        if (cmd !in allowed) throw RefusedCommandException(cmd)
        if (!writable && cmd !in Commands.READ_ONLY) throw RefusedCommandException(cmd, "this session is read-only")
    }

    private suspend fun send(cmd: Int, payload: ByteArray, note: String) {
        check(cmd)
        Commands.PAYLOAD_RULES[cmd]?.let { ok -> if (!ok(payload)) throw RefusedCommandException(cmd, "payload ${payload.hex()} is not allowed") }
        closedReason?.let { throw DisconnectedException(it) }
        val raw = FeCodec.encode(Frame(cmd, payload, key))
        traffic.tx(raw, note)
        transport.write(raw)
    }

    suspend fun request(
        cmd: Int,
        payload: ByteArray = ByteArray(0),
        timeoutMs: Long = 1000,
        retries: Int = 2,
        note: String = "",
    ): Frame = requestMutex.withLock {
        check(cmd)
        for (attempt in 0..retries) {
            val waiter = CompletableDeferred<Frame>()
            synchronized(lock) { pending[cmd] = waiter }
            val reply = try {
                send(cmd, payload, if (attempt > 0) "$note (retry $attempt)" else note)
                withTimeoutOrNull(timeoutMs) { waiter.await() }
            } finally {
                // on timeout or cancellation, a late reply must not complete a newer request
                synchronized(lock) { if (pending[cmd] === waiter) pending.remove(cmd) }
            }
            if (reply != null) return@withLock reply
        }
        throw NoReplyException(cmd, retries + 1)
    }

    /** One bulk-read packet of the config block (0xFB). */
    suspend fun readPack(index: Int, deviceType: Int, timeoutMs: Long = 1000, retries: Int = 5): ByteArray =
        requestMutex.withLock {
            for (attempt in 0..retries) {
                while (readPackets.tryReceive().isSuccess) Unit // discard stale packets
                send(
                    Commands.CONFIG_PACK, u16be(index) + byteArrayOf(deviceType.toByte()),
                    "read pack $index" + if (attempt > 0) " (retry $attempt)" else "",
                )
                val data = withTimeoutOrNull(timeoutMs) { awaitPack(index) }
                if (data != null) return@withLock data
            }
            throw EdsException("config pack $index not received")
        }

    private suspend fun awaitPack(index: Int): ByteArray {
        while (true) {
            val p = readPackets.receive()
            if (p.index == index) return p.data
            traffic.note("expected pack $index, got ${p.index}")
        }
    }
}
