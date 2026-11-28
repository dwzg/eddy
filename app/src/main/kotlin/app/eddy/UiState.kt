package app.eddy

import app.eddy.ble.ScanHit
import app.eddy.protocol.ButtonMap
import app.eddy.protocol.CassetteProfile
import app.eddy.protocol.KnownSetup
import app.eddy.protocol.ModelCheck
import app.eddy.protocol.Predict
import app.eddy.protocol.Prediction
import app.eddy.protocol.ReadProgress
import app.eddy.protocol.SetupChange
import app.eddy.protocol.ShiftCheck
import app.eddy.protocol.Snapshot
import app.eddy.protocol.StepSize
import app.eddy.protocol.Sweep

/* Everything the screens show, as one immutable value (see EddyViewModel.state). */

enum class Phase { Scan, Connecting, Main }

data class KnownDevice(val name: String, val address: String)

data class BackupInfo(val file: String, val label: String, val summary: String, val gears: Map<Int, Int>)

/** A snackbar message, optionally with one action such as Undo. */
data class UiMessage(val text: String, val actionLabel: String? = null, val action: (() -> Unit)? = null, val id: Long = System.nanoTime())

/**
 * Net calibration steps sent since the calibration screen opened. [uncertain] is set when a
 * step got no reply, so it may or may not have happened.
 */
data class CalibrationState(
    val netSteps: Int = 0,
    val uncertain: Boolean = false,
    val stepping: Boolean = false,
    val mode: CalibrationMode = CalibrationMode.Normal,
    /** Most net steps allowed in either direction (the step-size measurement caps it), or null. */
    val limit: Int? = null,
)

/** Where the chain is compared with what the derailleur counts, chosen by the rider. */
enum class CalibrationMode {
    /** Counts gear 1, chain on the smallest sprocket: just line it up. */
    Normal,
    /** Counts gear 1, chain on a bigger sprocket: step toward the smaller sprockets until it drops. */
    ChainHigher,
    /** Chain on the smallest sprocket, count says higher: one step should reset the count to 1. */
    CountHigher,
}

/**
 * A guided sweep in progress (Tune → Check all gears). [startPositions] is the table when it
 * began, for the summary and Undo. [moving] while Eddy shifts to the next stop; [stalled]
 * when a shift didn't register and the rider has to retry.
 */
data class SweepState(
    val sweep: Sweep,
    val startPositions: Map<Int, Int>,
    val moving: Boolean = false,
    val stalled: String? = null,
    /** A second look at the gears an earlier sweep flagged; [startPositions] are still from that sweep. */
    val recheck: Boolean = false,
) {
    /** Gears whose position differs from when the sweep began. */
    fun changes(now: Map<Int, Int>): Map<Int, Pair<Int, Int>> =
        startPositions.mapNotNull { (g, was) -> now[g]?.takeIf { it != was }?.let { g to (was to it) } }.toMap()
}

/** Differences found on connect between what Eddy last saw ([previous]) and the bike now. */
data class OutsideChanges(val previous: KnownSetup, val changes: List<SetupChange>) {
    val restorable: Boolean get() = changes.any { it.restorable }
}

/** How many 0x68 reports Eddy keeps for the Device tab. */
const val MAX_POSITION_LOG = 20

/** A 0x68 report as received: when, which gear, which stored position. */
data class PositionLog(val at: Long, val gear: Int, val position: Int)

/** What the last trim did: [before] → [after] for [gear]; [reported] if a 0x68 push said so. */
data class TrimResult(val gear: Int, val before: Int?, val after: Int?, val reported: Boolean)

data class UiState(
    val phase: Phase = Phase.Scan,
    val scanning: Boolean = false,
    val hits: List<ScanHit> = emptyList(),
    val knownDevice: KnownDevice? = null,
    val deviceName: String? = null,
    val demo: Boolean = false,
    val connected: Boolean = false,
    val reading: Boolean = false,
    val progress: ReadProgress? = null,
    val snapshot: Snapshot? = null,
    val liveGear: Int? = null,
    /** Whether the derailleur last shifted into its gear from the smaller sprockets; null until it shifts. */
    val arrivedFromSmaller: Boolean? = null,
    val liveBatteryPercent: Int? = null,
    /** Gear positions as the derailleur reports them now (after any writes). */
    val gears: Map<Int, Int> = emptyMap(),
    /** Gear positions when this session started: the backup point for "revert". */
    val baselineGears: Map<Int, Int> = emptyMap(),
    /** Positions the rider has dialled in that are not yet confirmed by the derailleur. */
    val gearDrafts: Map<Int, Int> = emptyMap(),
    val savingGears: Set<Int> = emptySet(),
    val buttons: ButtonMap? = null,
    val racing: Boolean? = null,
    /** Label of a running multi-step write, e.g. "Restoring gear 4 of 12". */
    val writing: String? = null,
    val shifting: Boolean = false,
    /** Gear Eddy is shifting out of and back into, so the derailleur takes up a newly written position. */
    val reseating: Int? = null,
    val backups: List<BackupInfo> = emptyList(),
    /** Eddy has asked the derailleur to stay awake for tuning in a stand (0x63 01). */
    val stayingAwake: Boolean = false,
    /** Initial calibration in progress (the guided screen is open), or null. */
    val calibration: CalibrationState? = null,
    /** Guided sweep through all gears, or null. */
    val sweep: SweepState? = null,
    /** 0x68 reports received this session, newest first (at most [MAX_POSITION_LOG]). */
    val positionReports: List<PositionLog> = emptyList(),
    /** How many 0x68 reports arrived this session (the list above is capped). */
    val positionReportCount: Int = 0,
    val trimming: Boolean = false,
    val lastTrim: TrimResult? = null,
    /** Settings changed outside Eddy since the last connection, until the rider deals with them. */
    val outsideChanges: OutsideChanges? = null,
    /** How far one calibration step moves this derailleur, if it has been measured. */
    val stepSize: StepSize? = null,
    /** Automatic shift check after calibrating, or null. */
    val shiftCheck: ShiftCheck? = null,
    /** Gears the rider marked "Runs quietly" this session (cleared again by a nudge). */
    val quietGears: Set<Int> = emptySet(),
    /** Gears last set by "Predict the rest" and not touched by the rider since. */
    val predictedGears: Set<Int> = emptySet(),
    /** The rider's saved cassette profiles, newest first. */
    val cassettes: List<CassetteProfile> = emptyList(),
    /** Which model this is and whether Eddy may change it, from the first read. */
    val modelCheck: ModelCheck? = null,
    val error: String? = null,
    val message: UiMessage? = null,
) {
    /** The same state with [gear] as the derailleur's gear, remembering which side it came from. */
    fun withLiveGear(gear: Int): UiState {
        val from = currentGear
        return copy(liveGear = gear, arrivedFromSmaller = if (from != null && from != gear) gear > from else arrivedFromSmaller)
    }

    val totalGears: Int? get() = snapshot?.config?.parsed?.totalGears ?: gears.size.takeIf { it > 0 }
    val currentGear: Int? get() = liveGear ?: snapshot?.currentGear
    val batteryPercent: Int? get() = liveBatteryPercent ?: snapshot?.status?.rearBatteryPercent
    /** Null until the first read; see [ModelCheck]. */
    val readOnly: Boolean get() = modelCheck?.writable != true
    /** Connected to a derailleur Eddy may change (whether or not something is running now). */
    val canChange: Boolean get() = connected && !readOnly
    val canRead: Boolean get() = connected && !reading && writing == null
    val canWrite: Boolean get() = canRead && !readOnly
    fun displayedPosition(gear: Int): Int? = gearDrafts[gear] ?: gears[gear]
    /** Gears changed since connecting. Gear 1 only changes by calibration, which has no revert. */
    val changedGears: Set<Int> get() = gears.filter { (g, v) -> g != 1 && baselineGears[g] != null && baselineGears[g] != v }.keys

    /** Gear positions on the bike now, gear 1 first. */
    val positions: List<Int> get() = gears.toSortedMap().values.toList()

    /**
     * The furthest position this derailleur has used this session. A cassette profile may go
     * only a little past it (see Cassette.TRAVEL_MARGIN); Tune can go further step by step.
     */
    val knownTravel: Int? get() = listOfNotNull(gears.values.maxOrNull(), baselineGears.values.maxOrNull()).maxOrNull()

    /** Gears the rider has tuned or confirmed by ear: what "Predict the rest" learns from. */
    val tunedGears: Set<Int> get() = (changedGears + quietGears) - predictedGears - 1

    /** "Predict the rest" from the tuned gears, against the table at the start of the session. */
    val prediction: Prediction get() = Predict.fit(baselineGears, gears, tunedGears)

    /** What the bike holds now, as Eddy sees it (null until the gear table is known). */
    val knownSetup: KnownSetup? get() = gears.takeIf { it.isNotEmpty() }?.let { KnownSetup(it, buttons?.digits, racing) }

    /** The saved profile that matches the bike exactly, if any. */
    val matchingCassette: CassetteProfile? get() = positions.takeIf { it.isNotEmpty() }?.let { p -> cassettes.firstOrNull { it.positions == p } }
}
