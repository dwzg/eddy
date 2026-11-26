package app.eddy.core

import app.eddy.SweepState
import app.eddy.protocol.Sweep
import app.eddy.protocol.SweepStop
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.update

/**
 * "Check all gears" (roadmap item 3): Eddy shifts into each stop (0x99), the rider answers
 * like in "tune by what you hear", and "runs quietly" moves on. See [Sweep].
 */
class GuidedSweep internal constructor(private val core: Core, private val tuning: Tuning) {
    private var job: Job? = null

    /** Up through every gear, then back down, asking at each stop. */
    fun start() {
        begin(Sweep.plan(core.now.totalGears ?: return))
    }

    /** Check the gears the last sweep flagged again, from both sides. */
    fun recheckFlagged() {
        val st = core.now
        val flagged = st.sweep?.sweep?.flagged ?: return
        begin(Sweep.recheck(flagged, st.totalGears ?: return), recheck = true)
    }

    private fun begin(stops: List<SweepStop>, recheck: Boolean = false) {
        val st = core.now
        if (stops.isEmpty() || !st.canWrite || st.sweep?.moving == true) return
        // a recheck keeps the first sweep's starting point, so the summary and Undo cover both
        val start = st.sweep?.startPositions?.takeIf { recheck } ?: st.gears
        core.state.update { it.copy(sweep = SweepState(Sweep(stops), startPositions = start, recheck = recheck)) }
        moveToStop()
    }

    /** Shift into the current stop: to the gear next to it first, then one shift in. */
    private fun moveToStop() {
        val stop = core.now.sweep?.sweep?.current ?: return
        job?.cancel()
        // moving at once, so the screen never offers the new stop before the derailleur is there
        core.state.update { it.copy(shifting = true, sweep = it.sweep?.copy(moving = true, stalled = null)) }
        job = core.launch { s ->
            var problem: String? = null
            try {
                core.touch()
                tuning.flushPending() // let pending position writes land before the derailleur moves on
                val ok = core.shiftTo(s, Sweep.approach(stop)) && core.shiftTo(s, stop.gear)
                if (!ok) problem = "The derailleur didn't report the shift to gear ${stop.gear}. Keep turning the crank and try again."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = core.friendly(e)
            } finally {
                core.state.update { it.copy(shifting = false, sweep = it.sweep?.copy(moving = false, stalled = problem)) }
            }
        }
    }

    fun retry() = moveToStop()

    /** The gear the rider can work on now: none while moving or stalled. */
    private fun readyGear(): Int? = core.now.sweep?.takeIf { !it.moving && it.stalled == null }?.sweep?.current?.gear

    fun heard(towardBigger: Boolean) {
        val gear = readyGear() ?: return
        val (next, delta) = core.now.sweep!!.sweep.heard(towardBigger)
        core.state.update { it.copy(sweep = it.sweep?.copy(sweep = next)) }
        tuning.nudge(gear, delta)
    }

    fun nudge(delta: Int) {
        val gear = readyGear() ?: return
        core.state.update { st -> st.copy(sweep = st.sweep?.let { it.copy(sweep = it.sweep.nudged(delta)) }) }
        tuning.nudge(gear, delta)
    }

    fun quiet() {
        val gear = readyGear() ?: return
        tuning.markQuiet(gear)
        advance { it.quiet() }
    }

    fun skip() = advance { it.skip() }

    private fun advance(step: (Sweep) -> Sweep) {
        val sw = core.now.sweep ?: return
        if (sw.moving || sw.sweep.finished) return
        val next = step(sw.sweep)
        core.state.update { it.copy(sweep = sw.copy(sweep = next, stalled = null)) }
        if (!next.finished) moveToStop()
    }

    fun stop() {
        job?.cancel()
        core.state.update { it.copy(shifting = false, sweep = it.sweep?.let { sw -> sw.copy(sweep = sw.sweep.stop(), moving = false, stalled = null) }) }
    }

    fun close() {
        job?.cancel()
        core.state.update { it.copy(sweep = null) }
    }

    /** Put every gear the sweep changed back where it was, then close the sweep. */
    fun undo() {
        val st = core.now
        val sw = st.sweep ?: return
        val back = sw.changes(st.gears).filterKeys { it != 1 }.mapValues { (_, v) -> v.first }
        close()
        core.writeTable(back, "Undoing", done = "Sweep changes undone")
    }

    /** The session is ending. */
    internal fun cancel() {
        job?.cancel()
    }
}
