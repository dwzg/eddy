package app.eddy.core

import app.eddy.CalibrationMode
import app.eddy.CalibrationState
import app.eddy.protocol.InvalidSettingException
import app.eddy.protocol.NoReplyException
import app.eddy.protocol.ShiftCheck
import app.eddy.protocol.StepSize
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

/**
 * Initial calibration (0x95 01/02), the automatic shift check after it (roadmap item 5) and
 * the measured step size (item 6). Steps only go out in gear 1, are never retried, and a lost
 * reply marks the net count as uncertain.
 */
class Calibration internal constructor(private val core: Core) {
    private var job: Job? = null
    private var backedUp = false
    /** True while a step button is held down. */
    private val holding = MutableStateFlow(false)
    private var checkJob: Job? = null

    /** Open the guided calibration: read the current gear fresh, since everything depends on it. */
    fun begin(limit: Int? = null) {
        backedUp = false
        core.state.update { it.copy(calibration = CalibrationState(limit = limit), shiftCheck = null) }
        core.launch { s -> core.runWrite(null) { core.refreshCurrentGear(s) } }
    }

    fun setMode(mode: CalibrationMode) =
        core.state.update { st -> st.copy(calibration = st.calibration?.copy(mode = mode)) }

    fun end() {
        holding.value = false
        job?.cancel()
        checkJob?.cancel()
        core.state.update { it.copy(calibration = null, shiftCheck = null, shifting = false) }
    }

    /**
     * Step while the button is held: one step at once (so a quick tap is exactly one step),
     * then one every 500 ms like the official app. Each step waits for the previous reply and
     * is never cut off halfway. Stops on release, on any error, at the step limit, or as soon
     * as the derailleur reports a gear other than 1.
     */
    fun startHold(increase: Boolean) {
        holding.value = true
        if (core.now.calibration == null || job?.isActive == true || !core.now.canWrite) return
        job = core.launch { s ->
            core.state.update { st -> st.copy(calibration = st.calibration?.copy(stepping = true)) }
            core.runWrite(null) {
                val gear = core.refreshCurrentGear(s)
                if (!backedUp) {
                    core.backupNow(s)
                    backedUp = true
                }
                if (core.now.calibration?.mode == CalibrationMode.CountHigher && gear != 1) {
                    recoverCount(s, increase)
                    return@runWrite
                }
                if (gear != 1) throw InvalidSettingException("The derailleur is in gear $gear. Shift to gear 1 first.")
                if (!underLimit(increase)) throw InvalidSettingException("That's ${StepSize.MAX_STEPS} steps, the most Eddy sends here. Step back to the start.")
                do {
                    withContext(NonCancellable) { step(s, increase) }
                    // wait for the next tick, or stop early when the button is let go
                    val released = withTimeoutOrNull(STEP_INTERVAL_MS) { holding.first { !it } } != null
                } while (!released && holding.value && underLimit(increase))
            }
            core.state.update { st -> st.copy(calibration = st.calibration?.copy(stepping = false)) }
        }
    }

    fun stopHold() {
        holding.value = false
    }

    /** Count too high, chain on the smallest sprocket: exactly one step, then the count must read 1. */
    private suspend fun recoverCount(s: Session, increase: Boolean) {
        withContext(NonCancellable) { step(s, increase, countIsWrong = true) }
        val after = core.refreshCurrentGear(s)
        if (after != 1) {
            throw InvalidSettingException(
                "The derailleur still counts gear $after after a calibration step, so it didn't re-anchor. " +
                    "Eddy stopped there. Use the official app's Initial calibration.",
            )
        }
        setMode(CalibrationMode.Normal)
        core.toast("The count is back to gear 1. Now line up the smallest sprocket.")
    }

    /** Whether one more step [increase]-wards stays within the limit; stepping back toward the start always does. */
    private fun underLimit(increase: Boolean): Boolean {
        val c = core.now.calibration ?: return false
        val limit = c.limit ?: return true
        val away = if (increase) c.netSteps >= 0 else c.netSteps <= 0
        return !away || abs(c.netSteps) < limit
    }

    private suspend fun step(s: Session, increase: Boolean, countIsWrong: Boolean = false) {
        core.touch()
        try {
            s.writer.calibrationStep(increase, core.now.currentGear, countIsWrong)
        } catch (e: NoReplyException) {
            core.state.update { st -> st.copy(calibration = st.calibration?.copy(uncertain = true)) }
            throw e
        }
        core.state.update { st -> st.copy(calibration = st.calibration?.let { c -> c.copy(netSteps = c.netSteps + if (increase) 1 else -1) }) }
    }

    /** Send the net steps back the other way, one every 500 ms. */
    fun undoSteps() {
        val net = core.now.calibration?.netSteps ?: return
        if (net == 0 || job?.isActive == true) return
        job = core.launch { s ->
            core.runWrite("Stepping back to the start") {
                if (core.refreshCurrentGear(s) != 1) {
                    throw InvalidSettingException("The derailleur is in gear ${core.now.currentGear}. Shift to gear 1 first.")
                }
                repeat(abs(net)) { i ->
                    core.state.update { it.copy(writing = "Stepping back: ${i + 1} of ${abs(net)}") }
                    withContext(NonCancellable) { step(s, increase = net < 0) }
                    delay(STEP_INTERVAL_MS)
                }
                core.toast("Back where you started")
            }
        }
    }

    /** Read everything again after calibrating, for the check step. */
    fun finish() {
        job?.cancel()
        core.launch { s -> core.runWrite(null) { core.readEverything(s, firstRead = false) } }
    }

    // ---- automatic shift check (item 5) ------------------------------------------------

    /**
     * Shift 1 → n → 1, one gear at a time, and confirm the derailleur reports each gear.
     * Stops at the first shift that doesn't register or lands on the wrong count.
     */
    fun startShiftCheck() {
        val total = core.now.totalGears ?: return
        if (checkJob?.isActive == true || !core.now.canWrite || core.now.shifting || core.session == null) return
        core.state.update { it.copy(shiftCheck = ShiftCheck(total), shifting = true) }
        checkJob = core.launch { s ->
            fun update(f: (ShiftCheck) -> ShiftCheck) = core.state.update { st -> st.copy(shiftCheck = st.shiftCheck?.let(f)) }
            try {
                // start in gear 1 (after a stopped check it may be anywhere); these shifts don't count
                if (core.refreshCurrentGear(s) != 1 && !core.shiftTo(s, 1)) {
                    update { it.fail("Couldn't get back to gear 1 to start: the derailleur reports gear ${core.now.currentGear}.") }
                    return@launch
                }
                update { it.copy(started = true) }
                while (true) {
                    val target = core.now.shiftCheck?.next ?: break
                    val from = core.now.currentGear ?: break
                    core.touch()
                    s.writer.shift(target > from, from, total)
                    val pushed = withTimeoutOrNull(Core.SHIFT_REPORT_TIMEOUT_MS) { core.state.first { it.liveGear != from } } != null
                    val now = if (pushed) core.now.liveGear else core.refreshCurrentGear(s)
                    update { it.arrived(now?.takeIf { g -> g != from }, pushed) }
                    delay(SETTLE_MS) // let the derailleur settle before the next shift
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update { it.fail(core.friendly(e)) }
            } finally {
                core.state.update { it.copy(shifting = false) }
            }
        }
    }

    fun stopShiftCheck() {
        checkJob?.cancel()
        core.state.update { st -> st.copy(shiftCheck = st.shiftCheck?.stop(), shifting = false) }
    }

    // ---- step size (item 6) --------------------------------------------------------------

    internal fun loadStepSize(s: Session): StepSize? =
        if (s.demo || s.address == null) null else core.store.getString(stepSizeKey(s.address))?.let(StepSize::fromJson)

    /** Keep a measured step size for this derailleur (in memory only for the demo). */
    fun saveStepSize(size: StepSize) {
        val s = core.session
        if (s != null && !s.demo && s.address != null) core.store.putString(stepSizeKey(s.address), size.toJson())
        core.state.update { it.copy(stepSize = size) }
        core.toast("Saved: one step ≈ ${"%.1f".format(Locale.US, size.unitsPerStep)} units")
    }

    private fun stepSizeKey(address: String) = "stepSize:$address"

    private companion object {
        /** The official app sends one step per 500 ms tick while an arrow is held. */
        const val STEP_INTERVAL_MS = 500L
        const val SETTLE_MS = 300L
    }
}
