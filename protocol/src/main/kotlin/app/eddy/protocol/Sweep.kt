package app.eddy.protocol

/** One stop of a guided sweep: [gear], reached by one shift from the smaller or the bigger side. */
data class SweepStop(val gear: Int, val fromSmaller: Boolean)

/** What happened at a stop: the net nudge made there, and whether the rider marked it quiet. */
data class StopResult(val adjusted: Int, val quiet: Boolean)

/**
 * A guided sweep through the gears (roadmap item 3). Eddy shifts into each stop with one
 * lever-style shift (0x99), the rider listens and answers like in "Tune by what you hear"
 * ([Listen]), and "Runs quietly" moves on to the next stop.
 *
 * The GeX keeps one position per gear (0x92 / 0x61, no separate up- and down-shift tables),
 * so a gear that needs a change from one side after sounding good from the other is a
 * compromise; [flagged] lists those gears so they can be checked again.
 */
data class Sweep(
    val stops: List<SweepStop>,
    val index: Int = 0,
    val listen: Listen = Listen(),
    /** Net nudge at the current stop so far. */
    val adjusted: Int = 0,
    val results: List<StopResult> = emptyList(),
    /** Stopped early by the rider. */
    val stopped: Boolean = false,
) {
    val current: SweepStop? get() = if (stopped) null else stops.getOrNull(index)
    val finished: Boolean get() = stopped || index >= stops.size

    /** The rider heard a symptom; returns the sweep and the nudge to apply to the current gear. */
    fun heard(towardBigger: Boolean): Pair<Sweep, Int> {
        val (next, delta) = listen.next(towardBigger)
        return copy(listen = next, adjusted = adjusted + delta) to delta
    }

    /** A manual nudge (±1 button or volume key) at the current stop. */
    fun nudged(delta: Int): Sweep = copy(adjusted = adjusted + delta, listen = listen.copy(message = null))

    /** "Runs quietly": record it and go to the next stop. */
    fun quiet(): Sweep = advance(quiet = true)

    /** Move on without marking the gear quiet. */
    fun skip(): Sweep = advance(quiet = false)

    fun stop(): Sweep = if (finished) this else copy(stopped = true)

    private fun advance(quiet: Boolean): Sweep {
        if (finished) return this
        return copy(index = index + 1, listen = Listen(), adjusted = 0, results = results + StopResult(adjusted, quiet))
    }

    /** Gears whose most recent stop was marked quiet. */
    val quietGears: Set<Int>
        get() = results.indices.groupBy { stops[it].gear }.filterValues { results[it.last()].quiet }.keys

    /**
     * Gears that sounded good from one side but needed a change at a later stop: the later
     * change may have spoiled the earlier side.
     */
    val flagged: List<Int>
        get() = results.indices.groupBy { stops[it].gear }.filter { (_, idx) ->
            val firstQuiet = idx.firstOrNull { results[it].quiet } ?: return@filter false
            idx.any { it > firstQuiet && results[it].adjusted != 0 }
        }.keys.sorted()

    companion object {
        /**
         * Up through every tunable gear (2..total, each reached from the smaller side), then back
         * down (total-1..2, each from the bigger side). Gear 1 is the calibration anchor and
         * can't be tuned, so it isn't a stop; it is only passed through to start.
         */
        fun plan(total: Int): List<SweepStop> {
            if (total < 2) return emptyList()
            return (2..total).map { SweepStop(it, fromSmaller = true) } +
                (total - 1 downTo 2).map { SweepStop(it, fromSmaller = false) }
        }

        /** Check [gears] again from both sides (the top gear can only be reached from below). */
        fun recheck(gears: Collection<Int>, total: Int): List<SweepStop> =
            gears.filter { it in 2..total }.sorted().distinct().flatMap { g ->
                listOfNotNull(SweepStop(g, fromSmaller = true), SweepStop(g, fromSmaller = false).takeIf { g < total })
            }

        /** The gear to be in just before shifting into [stop]. */
        fun approach(stop: SweepStop): Int = if (stop.fromSmaller) stop.gear - 1 else stop.gear + 1
    }
}
