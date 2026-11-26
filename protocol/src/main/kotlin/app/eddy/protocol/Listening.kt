package app.eddy.protocol

/**
 * "Tune by what you hear" for one gear. The rider reports a symptom; Eddy picks the direction
 * and the size of the next nudge, halving it whenever the rider's answer flips (they went past
 * the quiet spot), like a binary search.
 *
 * Symptoms map to directions as on any derailleur: ticking against, or climbing to, the bigger
 * sprocket means the derailleur sits too far toward it, so move toward the smaller one; a
 * rattle or a drop toward the smaller sprocket means the opposite.
 */
data class Listen(
    val step: Int = START_STEP,
    val lastTowardBigger: Boolean? = null,
    val message: String? = null,
) {
    /** The state after moving [towardBigger], and the position change to apply. */
    fun next(towardBigger: Boolean): Pair<Listen, Int> {
        val reversed = lastTowardBigger != null && lastTowardBigger != towardBigger
        val size = if (reversed) (step / 2).coerceAtLeast(1) else step
        val where = if (towardBigger) "bigger" else "smaller"
        val text = (if (reversed) "Went past it, so a smaller step: " else "") +
            "moved $size toward the $where sprocket. Listen again."
        return Listen(size, towardBigger, text) to (if (towardBigger) size else -size)
    }

    companion object {
        /** First nudge, in position units: roughly a tenth of a sprocket on the GeX. */
        const val START_STEP = 10
    }
}
