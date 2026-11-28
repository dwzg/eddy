package app.eddy.core

import app.eddy.KnownDevice
import app.eddy.MAX_POSITION_LOG
import app.eddy.Phase
import app.eddy.PositionLog
import app.eddy.UiState
import app.eddy.protocol.Commands
import app.eddy.protocol.EdsLink
import app.eddy.protocol.EdsReader
import app.eddy.protocol.EdsWriter
import app.eddy.protocol.FakeEds
import app.eddy.protocol.GearReport
import app.eddy.protocol.PositionReport
import app.eddy.protocol.ReadProgress
import app.eddy.protocol.Transport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.random.Random

/**
 * An open transport to a derailleur. [lost] returns when the connection drops (null: it
 * doesn't, like the demo); [close] releases it.
 */
class Connection(val transport: Transport, val lost: (suspend () -> Unit)? = null, val close: () -> Unit = {})

/**
 * Everything Eddy does with a derailleur, without Android: the session lifecycle plus one
 * object per feature. [EddyViewModel][app.eddy.EddyViewModel] adds Bluetooth, preferences and
 * file export around it; tests drive it against [FakeEds].
 */
class Eddy(
    scope: CoroutineScope,
    store: KeyValueStore,
    filesDir: File,
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    internal val core = Core(scope, store, BackupStore(File(filesDir, "backups"), io), io)
    val state: StateFlow<UiState> = core.state.asStateFlow()

    val stand = StandMode(core)
    val cassettes = Cassettes(core, File(filesDir, "cassettes.json"))
    val tuning = Tuning(core, cassettes)
    val settings = Settings(core, stand)
    val calibration = Calibration(core)
    val sweep = GuidedSweep(core, tuning)
    val setupWatch = SetupWatch(core, stand)

    private var sessionJob: Job? = null

    init {
        core.state.update { it.copy(knownDevice = loadKnownDevice(), cassettes = cassettes.load()) }
    }

    /** For the Android shell: scan results and other state it owns. */
    internal fun update(f: (UiState) -> UiState) = core.state.update(f)

    fun consumeMessage(id: Long) = core.state.update { if (it.message?.id == id) it.copy(message = null) else it }
    fun clearError() = core.state.update { it.copy(error = null) }

    // ---- known device ----------------------------------------------------------------

    private fun loadKnownDevice(): KnownDevice? {
        val address = core.store.getString(PREF_ADDRESS) ?: return null
        return KnownDevice(core.store.getString(PREF_NAME) ?: "EDS", address)
    }

    private fun rememberDevice(name: String, address: String) {
        core.store.putString(PREF_ADDRESS, address)
        core.store.putString(PREF_NAME, name)
        core.state.update { it.copy(knownDevice = KnownDevice(name, address)) }
    }

    fun forgetKnownDevice() {
        core.store.remove(PREF_ADDRESS, PREF_NAME)
        core.state.update { it.copy(knownDevice = null) }
    }

    // ---- sessions --------------------------------------------------------------------

    /** A simulated GeX that shifts by itself now and then, for trying the app without the bike. */
    fun connectDemo() {
        connect("EDS GeX", null, demo = true) { scope ->
            val fake = FakeEds(scope, startGear = 5)
            scope.launch {
                var dir = 1
                while (true) {
                    delay(6_000 + Random.nextLong(4_000))
                    // stay still while the rider is tuning, calibrating or sweeping
                    if (System.currentTimeMillis() - core.lastUserAction < 20_000) continue
                    if (core.now.calibration != null || core.now.sweep != null) continue
                    if (fake.currentGear == fake.positions.size) dir = -1
                    if (fake.currentGear == 1) dir = 1
                    fake.shift(dir)
                }
            }
            Connection(fake)
        }
    }

    /** Open a session: handshake, read everything, then keep it until [disconnect] or the link drops. */
    fun connect(name: String, address: String?, demo: Boolean, open: suspend (CoroutineScope) -> Connection) {
        val previous = sessionJob
        core.state.update { resetForNewSession(it, name, demo) }
        sessionJob = core.scope.launch {
            previous?.cancelAndJoin() // let the old session release its connection first
            var connection: Connection? = null
            var mine: Session? = null
            try {
                connection = open(this)
                // read-only until readEverything confirms a supported model
                val link = EdsLink(connection.transport, writable = false)
                mine = Session(this, link, EdsReader(link), EdsWriter(link), name, address, demo)
                core.session = mine
                core.state.update { it.copy(connected = true) }

                connection.lost?.let { lost ->
                    launch {
                        lost()
                        link.close("Bluetooth connection lost")
                        stand.forget()
                        core.state.update { it.copy(connected = false, reading = false, writing = null, shifting = false, stayingAwake = false) }
                    }
                }
                launch { link.pushes.collect { frame -> onPush(frame.cmd, frame.payload) } }

                core.state.update { it.copy(progress = ReadProgress("Saying hello", 0f)) }
                mine.reader.handshake()
                core.readEverything(mine, firstRead = true)
                if (!demo && address != null) rememberDevice(name, address)
                core.state.update { it.copy(stepSize = calibration.loadStepSize(mine)) }
                setupWatch.startWatching(mine)
                stand.forget()
                if (link.writable) {
                    stand.cleanUpAfterUncleanExit(mine)
                    stand.apply()
                }
                awaitCancellation()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = core.friendly(e)
                core.state.update {
                    if (it.phase == Phase.Main) it.copy(connected = false, reading = false, writing = null, error = msg)
                    else it.copy(phase = Phase.Scan, connected = false, error = msg)
                }
            } finally {
                connection?.close?.invoke()
                if (core.session === mine) core.session = null
            }
        }
    }

    private fun resetForNewSession(st: UiState, name: String, demo: Boolean): UiState = UiState(
        // kept across sessions
        knownDevice = st.knownDevice, cassettes = st.cassettes, hits = st.hits,
        // the new session
        phase = Phase.Connecting, deviceName = name, demo = demo, progress = ReadProgress("Connecting", 0f),
    )

    /** Unsolicited frames: 0x98 gear reports and 0x68 position reports. */
    private fun onPush(cmd: Int, payload: ByteArray) {
        when (cmd) {
            Commands.PUSH_GEAR_REPORT -> GearReport.decode(payload)?.let { r ->
                core.state.update { it.withLiveGear(r.gear).copy(liveBatteryPercent = r.batteryPercent) }
            }
            Commands.PUSH_POSITION_REPORT -> PositionReport.decode(payload)?.let { r ->
                val entry = PositionLog(System.currentTimeMillis(), r.gear, r.position)
                core.state.update {
                    it.copy(
                        positionReports = (listOf(entry) + it.positionReports).take(MAX_POSITION_LOG),
                        positionReportCount = it.positionReportCount + 1,
                        // the derailleur's own word on what it stored for that gear
                        gears = if (r.gear in it.gears) it.gears + (r.gear to r.position) else it.gears,
                    )
                }
            }
        }
    }

    fun refresh() {
        if (!core.now.canRead) return
        core.launch { s ->
            core.runWrite(null) {
                core.readEverything(s, firstRead = false)
                core.toast("Read again")
            }
        }
    }

    fun disconnect() {
        val job = sessionJob
        val s = core.session
        sessionJob = null
        core.gearJobs.clear()
        sweep.cancel()
        core.state.update { it.copy(phase = Phase.Scan, connected = false, reading = false, writing = null, snapshot = null, stayingAwake = false, sweep = null) }
        if (s != null && stand.holdsAwake && job != null) {
            // let it sleep again before hanging up; give up after a moment
            core.scope.launch {
                withTimeoutOrNull(1_500) { stand.release(s) }
                job.cancel()
            }
        } else {
            job?.cancel()
        }
        stand.forget()
    }

    private companion object {
        const val PREF_ADDRESS = "address"
        const val PREF_NAME = "name"
    }
}
