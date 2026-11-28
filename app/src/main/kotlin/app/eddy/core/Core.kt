package app.eddy.core

import app.eddy.UiMessage
import app.eddy.UiState
import app.eddy.protocol.DisconnectedException
import app.eddy.protocol.EdsLink
import app.eddy.protocol.EdsReader
import app.eddy.protocol.ModelCheck
import app.eddy.protocol.EdsWriter
import app.eddy.protocol.HandshakeFailedException
import app.eddy.protocol.ButtonMap
import app.eddy.Phase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/** Persistent settings: SharedPreferences on the phone, a map in tests. */
interface KeyValueStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun getBoolean(key: String): Boolean
    fun putBoolean(key: String, value: Boolean)
    fun remove(vararg keys: String)
}

/** An in-memory [KeyValueStore], for tests. */
class MemoryStore : KeyValueStore {
    val values = HashMap<String, Any>()
    override fun getString(key: String) = values[key] as? String
    override fun putString(key: String, value: String) { values[key] = value }
    override fun getBoolean(key: String) = values[key] as? Boolean ?: false
    override fun putBoolean(key: String, value: Boolean) { values[key] = value }
    override fun remove(vararg keys: String) { keys.forEach { values.remove(it) } }
}

/** One connection to a derailleur: lives as long as [scope]. */
internal class Session(
    val scope: CoroutineScope,
    val link: EdsLink,
    val reader: EdsReader,
    val writer: EdsWriter,
    val name: String,
    val address: String?,
    val demo: Boolean,
) {
    /** Key for what Eddy remembers about this derailleur (the demo shares one). */
    val storeKey: String get() = if (demo || address == null) "demo" else address
}

/**
 * What every feature shares: the state, the current session, storage, and the helpers for
 * running a device operation, shifting, reading everything and writing several positions.
 * No Android classes here, so the features can be tested on the JVM against [app.eddy.protocol.FakeEds].
 */
internal class Core(
    val scope: CoroutineScope,
    val store: KeyValueStore,
    val backups: BackupStore,
    val io: CoroutineDispatcher,
) {
    val state = MutableStateFlow(UiState())
    val now: UiState get() = state.value

    var session: Session? = null

    /** Debounced position writes, one per gear (see Tuning). */
    val gearJobs = HashMap<Int, Job>()

    /** Last time the rider did something; the demo derailleur stays still for a while after it. */
    @Volatile var lastUserAction = 0L
    fun touch() { lastUserAction = System.currentTimeMillis() }

    /** Run [block] in the current session's scope, if there is one. */
    fun launch(block: suspend CoroutineScope.(Session) -> Unit): Job? {
        val s = session ?: return null
        return s.scope.launch { block(s) }
    }

    fun toast(text: String, actionLabel: String? = null, action: (() -> Unit)? = null) =
        state.update { it.copy(message = UiMessage(text, actionLabel, action)) }

    fun friendly(e: Exception): String = when (e) {
        is HandshakeFailedException -> e.message ?: "Handshake failed"
        is DisconnectedException -> "Connection lost. Is the bike still awake and in range?"
        else -> e.message ?: e.toString()
    }

    /** Runs a device operation, turning failures into a message instead of ending the session. */
    suspend fun runWrite(label: String?, block: suspend () -> Unit) {
        touch()
        if (label != null) state.update { it.copy(writing = label) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            toast(friendly(e))
        } finally {
            if (label != null) state.update { it.copy(writing = null) }
            state.update { it.copy(reading = false) }
        }
    }

    // ---- reading ---------------------------------------------------------------------

    suspend fun refreshCurrentGear(s: Session): Int {
        val gear = s.reader.readCurrentGear()
        state.update { it.withLiveGear(gear) }
        return gear
    }

    /** Read the whole derailleur, back it up (not for the demo) and show it. */
    suspend fun readEverything(s: Session, firstRead: Boolean, newBaseline: Boolean = firstRead) {
        state.update { it.copy(reading = true) }
        val snap = s.reader.readAll(s.name, s.address) { p -> state.update { it.copy(progress = p) } }
        val table = snap.gearTable.ifEmpty { snap.config?.parsed?.gearPositions.orEmpty() }
        val cfg = snap.config?.parsed
        if (!s.demo) backups.save(snap)
        // the model decides whether this session may write; once confirmed, a later read can't undo it
        val check = ModelCheck.of(cfg, s.name).takeIf { it.writable || !s.link.writable } ?: now.modelCheck
        if (check?.writable == true && !s.link.writable) s.link.allowWrites()
        state.update {
            it.copy(
                phase = Phase.Main, reading = false, snapshot = snap, modelCheck = check,
                liveGear = snap.currentGear ?: it.liveGear,
                liveBatteryPercent = snap.status?.rearBatteryPercent ?: it.liveBatteryPercent,
                gears = table,
                baselineGears = if (newBaseline || it.baselineGears.isEmpty()) table else it.baselineGears,
                // marks belong to the old starting point
                quietGears = if (newBaseline) emptySet() else it.quietGears,
                predictedGears = if (newBaseline) emptySet() else it.predictedGears,
                gearDrafts = emptyMap(),
                buttons = ButtonMap.fromKeySwitch(cfg?.keySwitch),
                racing = cfg?.racingMode ?: snap.status?.byte12?.let { b -> b != 0 },
            )
        }
        state.update { it.copy(backups = backups.list()) }
    }

    /** Back up what the derailleur holds now, before a bigger change (not for the demo). */
    suspend fun backupNow(s: Session) {
        if (s.demo) return
        val st = now
        val snap = st.snapshot ?: return
        backups.save(snap.copy(takenAt = Instant.now().toString(), gearTable = st.gears))
        state.update { it.copy(backups = backups.list()) }
    }

    // ---- writing several positions ------------------------------------------------------

    /** Write [changes] (gear → position) one after the other, then show the read-back, with optional Undo. */
    fun writeTable(changes: Map<Int, Int>, verb: String, done: String, undo: (() -> Unit)? = null) {
        if (session == null) return
        if (changes.isEmpty()) {
            toast("Nothing to change")
            return
        }
        val total = now.totalGears ?: return
        launch { s ->
            runWrite("$verb…") {
                val readBack = s.writer.setGearTable(changes, total) { n, of ->
                    state.update { it.copy(writing = "$verb gear $n of $of") }
                }
                state.update { it.copy(gears = readBack, gearDrafts = emptyMap()) }
                // the derailleur only takes up its own gear's new position on the next shift into it
                val inGear = now.currentGear?.takeIf { it in changes }
                val moved = inGear == null || try {
                    reseat(s, inGear)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                val text = if (moved) done else "$done. Shift out of gear $inGear and back in to apply it there."
                toast(text, if (undo != null) "Undo" else null, undo)
            }
        }
    }

    // ---- shifting -------------------------------------------------------------------

    /** Wait for the 0x98 push after a shift; fall back to reading 0x97. */
    suspend fun awaitGearChange(s: Session, from: Int): Boolean {
        val pushed = withTimeoutOrNull(SHIFT_REPORT_TIMEOUT_MS) { state.first { it.liveGear != from } }
        if (pushed != null) return true
        return refreshCurrentGear(s) != from
    }

    /** One shift at a time toward [target]. False if a shift didn't register. */
    suspend fun shiftTo(s: Session, target: Int): Boolean {
        val total = now.totalGears ?: return false
        repeat(total) {
            val current = now.currentGear ?: return false
            if (current == target) return true
            s.writer.shift(target > current, current, total)
            if (!awaitGearChange(s, from = current)) return false
        }
        return now.currentGear == target
    }

    private val reseatLock = Mutex()

    /**
     * A `0x92` write only changes the stored table: the derailleur keeps standing where it is
     * until it next shifts into the gear [verified by the owner, 2026-11-26]. So after writing
     * the gear the derailleur is in, shift out of it and straight back in, from the side it
     * last arrived from (so a sweep's approach direction is kept), and it moves to the new
     * position. Uses only ordinary shifts (`0x99`). One at a time; false if a shift didn't register.
     */
    suspend fun reseat(s: Session, gear: Int): Boolean = reseatLock.withLock {
        val st = now
        val total = st.totalGears ?: return false
        // gear 1 is never written; a moving sweep is about to shift anyway
        if (gear == 1 || st.currentGear != gear || total < 2 || st.sweep?.moving == true) return true
        val fromSmaller = if (gear == total) true else st.arrivedFromSmaller ?: true
        state.update { it.copy(shifting = true, reseating = gear) }
        try {
            shiftTo(s, if (fromSmaller) gear - 1 else gear + 1) && shiftTo(s, gear)
        } finally {
            state.update { it.copy(shifting = false, reseating = null) }
        }
    }

    companion object {
        /** How long to wait for the derailleur's own report after a shift or trim. */
        const val SHIFT_REPORT_TIMEOUT_MS = 1_500L
    }
}
