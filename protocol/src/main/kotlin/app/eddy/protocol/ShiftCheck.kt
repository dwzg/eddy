package app.eddy.protocol

/**
 * Automatic check after calibrating (roadmap item 5): shift 1 → n → 1 one gear at a time
 * (0x99) and confirm the derailleur reports each gear (0x98 push, or 0x97 when no push came).
 *
 * It sees only the derailleur's own count, not the chain: if every gear is a whole sprocket
 * off, the count still looks right. It catches shifts that don't register and a count that
 * skips or drifts.
 */
data class ShiftCheck(
    val total: Int,
    /** Shifts confirmed so far. */
    val done: Int = 0,
    /** Gears that were confirmed only by asking (0x97), not reported by the derailleur. */
    val notPushed: List<Int> = emptyList(),
    val failure: String? = null,
    val stopped: Boolean = false,
    /** In gear 1 and counting; before that Eddy is still shifting down to start. */
    val started: Boolean = false,
) {
    /** The gear expected after each shift: up to the top, then back down to 1. */
    val plan: List<Int> get() = (2..total).toList() + (total - 1 downTo 1).toList()

    /** The gear the next shift should reach, or null when the check is over. */
    val next: Int? get() = if (failure != null || stopped) null else plan.getOrNull(done)
    val finished: Boolean get() = next == null
    val passed: Boolean get() = failure == null && !stopped && done == plan.size

    /** Where the derailleur should be now. */
    val expectedNow: Int get() = if (done == 0) 1 else plan[done - 1]

    /**
     * One shift toward [next] finished: [reported] is the gear the derailleur reports
     * afterwards, [pushed] whether it reported it by itself (0x98).
     */
    fun arrived(reported: Int?, pushed: Boolean): ShiftCheck {
        val expected = next ?: return this
        val from = expectedNow
        return when (reported) {
            expected -> copy(done = done + 1, notPushed = if (pushed) notPushed else notPushed + expected)
            null, from -> copy(failure = "The shift to gear $expected didn't register: the derailleur still reports gear $from.")
            else -> copy(failure = "After shifting from gear $from toward gear $expected, the derailleur reports gear $reported. Its gear count is off.")
        }
    }

    fun fail(why: String): ShiftCheck = if (finished) this else copy(failure = why)
    fun stop(): ShiftCheck = if (finished) this else copy(stopped = true)
}
