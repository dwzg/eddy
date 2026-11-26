package app.eddy.core

import app.eddy.BackupInfo
import app.eddy.TrimResult
import app.eddy.protocol.CassetteProfile
import app.eddy.protocol.EdsWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Gear positions: nudging and saving (0x92, then shifting out of the gear and back in when
 * it's the one the derailleur is in, see [Core.reseat]), trimming (0x95 03/04), shifting (0x99), "runs
 * quietly" marks, "predict the rest", reverting and restoring a backup. Gear 1 is never
 * written: only calibration moves it.
 */
class Tuning internal constructor(private val core: Core, private val cassettes: Cassettes) {

    // ---- positions --------------------------------------------------------------------

    /** Nudge a gear's position; the write follows once the rider pauses. */
    fun nudge(gear: Int, delta: Int) {
        val base = core.now.displayedPosition(gear) ?: return
        setTarget(gear, base + delta)
    }

    fun setTarget(gear: Int, value: Int) {
        val st = core.now
        if (core.session == null || !st.connected || gear == 1) return // gear 1 is the calibration anchor
        core.touch()
        val v = value.coerceIn(EdsWriter.allowedRange(gear, st.gears))
        core.state.update { it.copy(gearDrafts = it.gearDrafts + (gear to v), quietGears = it.quietGears - gear, predictedGears = it.predictedGears - gear) }
        core.gearJobs[gear]?.cancel()
        core.gearJobs[gear] = core.launch { s ->
            delay(DEBOUNCE_MS) // one write per pause, not per tap
            withContext(NonCancellable) { commit(s, gear) }
        } ?: return
    }

    private suspend fun commit(s: Session, gear: Int) {
        val target = core.now.gearDrafts[gear] ?: return
        val total = core.now.totalGears ?: return
        if (core.now.gears[gear] == target) {
            core.state.update { it.copy(gearDrafts = it.gearDrafts - gear) }
            return
        }
        core.state.update { it.copy(savingGears = it.savingGears + gear) }
        try {
            val actual = s.writer.setGearPosition(gear, target, total)
            core.state.update {
                it.copy(
                    gears = it.gears + (gear to actual),
                    gearDrafts = if (it.gearDrafts[gear] == target) it.gearDrafts - gear else it.gearDrafts,
                )
            }
            if (actual != target) core.toast("The derailleur stored $actual for gear $gear (asked for $target)")
        } catch (e: Exception) {
            core.state.update { it.copy(gearDrafts = it.gearDrafts - gear) }
            core.toast("Gear $gear not saved: ${core.friendly(e)}")
            return
        } finally {
            core.state.update { it.copy(savingGears = it.savingGears - gear) }
        }
        // more taps are on their way: their write moves the derailleur
        if (core.now.gearDrafts[gear] != null) return
        val moved = try {
            core.reseat(s, gear)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!moved) core.toast("Gear $gear is saved, but the shift to apply it didn't register. Shift out of gear $gear and back in.")
    }

    /** Wait until every pending position write has landed (e.g. before shifting on). */
    internal suspend fun flushPending() {
        core.gearJobs.values.toList().forEach { it.join() }
    }

    /**
     * One trim step for the gear the derailleur is in (0x95 03/04), like the official app's
     * fine-tune panel. The gear is read fresh first, since the trim applies to whatever gear the
     * derailleur is in. The new position comes from the 0x68 push, or a table read if none comes.
     */
    fun trim(up: Boolean) {
        val st = core.now
        if (!st.canWrite || st.trimming || st.shifting) return
        core.launch { s ->
            core.state.update { it.copy(trimming = true) }
            core.runWrite(null) {
                val gear = core.refreshCurrentGear(s)
                val total = core.now.totalGears ?: return@runWrite
                val before = core.now.gears[gear]
                val count = core.now.positionReportCount
                s.writer.trim(up, gear)
                core.state.update { it.copy(quietGears = it.quietGears - gear, predictedGears = it.predictedGears - gear) }
                val reported = withTimeoutOrNull(Core.SHIFT_REPORT_TIMEOUT_MS) { core.state.first { it.positionReportCount > count } } != null
                val after = if (reported) {
                    core.now.gears[gear]
                } else {
                    s.reader.readGearTable(total)[gear]?.also { v -> core.state.update { it.copy(gears = it.gears + (gear to v)) } }
                }
                core.state.update { it.copy(lastTrim = TrimResult(gear, before, after, reported)) }
            }
            core.state.update { it.copy(trimming = false) }
        }
    }

    // ---- marks and prediction ------------------------------------------------------

    /** "Runs quietly": the rider confirms this gear by ear. */
    fun markQuiet(gear: Int) {
        if (gear == 1) return
        core.state.update { it.copy(quietGears = it.quietGears + gear, predictedGears = it.predictedGears - gear) }
    }

    /**
     * Write the predicted positions for [gears] (a subset of the current prediction's proposals),
     * with Undo. Recomputed here rather than taken from the screen, so a stale preview can't be applied.
     */
    fun applyPrediction(gears: Set<Int>) {
        val st = core.now
        val prediction = st.prediction
        if (!prediction.ok) {
            core.toast(prediction.problem ?: "Nothing to predict")
            return
        }
        val changes = prediction.proposals.filter { it.gear in gears }.associate { it.gear to it.to }
        if (changes.isEmpty()) return
        val before = changes.keys.associateWith { st.gears.getValue(it) }
        core.state.update { it.copy(predictedGears = it.predictedGears + changes.keys) }
        core.writeTable(changes, "Applying", done = "Predicted ${changes.size} ${if (changes.size == 1) "gear" else "gears"}") {
            core.state.update { it.copy(predictedGears = it.predictedGears - before.keys) }
            core.writeTable(before, "Undoing", done = "Prediction undone")
        }
    }

    // ---- reverting and restoring ---------------------------------------------------

    fun revert(gear: Int) {
        val original = core.now.baselineGears[gear] ?: return
        setTarget(gear, original)
    }

    /** Put every gear back to where it was when this session started. */
    fun revertAll() {
        val st = core.now
        val changes = st.baselineGears.filter { (g, v) -> g != 1 && st.gears[g] != v }
        core.writeTable(changes, "Reverting", done = "All gears are back to how they were")
    }

    fun restoreBackup(backup: BackupInfo) {
        val st = core.now
        if (backup.gears.size != st.totalGears) {
            // a different speed count goes through the cassette switch; gear 1 stays where calibration put it
            val positions = backup.gears.toSortedMap().values.toMutableList()
            st.gears[1]?.let { positions[0] = it }
            cassettes.apply(CassetteProfile("backup", "the backup from ${backup.label}", positions))
            return
        }
        val before = st.gears
        val changes = backup.gears.filter { (g, v) -> g != 1 && st.gears[g] != v && g in 1..(st.totalGears ?: 0) }
        core.writeTable(changes, "Restoring", done = "Restored gear positions from ${backup.label}") {
            core.writeTable(before.filter { (g, v) -> g != 1 && core.now.gears[g] != v }, "Undoing", done = "Restore undone")
        }
    }

    // ---- shifting ------------------------------------------------------------------

    /** One gear up (easier) or down, like tapping a lever. */
    fun shift(up: Boolean) {
        val st = core.now
        val current = st.currentGear ?: return
        val total = st.totalGears ?: return
        if (!st.connected || st.shifting) return
        core.launch { s ->
            core.state.update { it.copy(shifting = true) }
            core.runWrite(null) {
                s.writer.shift(up, current, total)
                core.awaitGearChange(s, from = current)
            }
            core.state.update { it.copy(shifting = false) }
        }
    }

    /** Shift one gear at a time until [target] is reached. */
    fun goToGear(target: Int) {
        val st = core.now
        val total = st.totalGears ?: return
        if (!st.connected || st.shifting || target !in 1..total) return
        core.launch { s ->
            core.state.update { it.copy(shifting = true) }
            core.runWrite(null) { core.shiftTo(s, target) }
            core.state.update { it.copy(shifting = false) }
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 450L
    }
}
