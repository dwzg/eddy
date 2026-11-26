package app.eddy.protocol

import kotlin.math.abs
import kotlin.math.roundToInt

/** A proposed new position for one gear the rider hasn't tuned. */
data class Proposal(val gear: Int, val from: Int, val to: Int, val extrapolated: Boolean) {
    val delta: Int get() = to - from
}

/**
 * "Tune three, predict the rest" (roadmap item 4). The corrections the rider made relative to
 * [Prediction.reference] are fitted as `delta = offset + scale × position` (a cable or hanger
 * that is a little off tends to shift and stretch the whole cassette), and the fit is used to
 * propose the gears that weren't tuned. If the tuned gears don't follow one pattern, [problem]
 * says why and there are no proposals.
 */
data class Prediction(
    val offset: Double,
    val scale: Double,
    /** Tuned gears used for the fit: gear → correction. */
    val points: Map<Int, Int>,
    /** How far the fit misses each tuned gear, in position units. */
    val misses: Map<Int, Int>,
    val proposals: List<Proposal>,
    val problem: String? = null,
) {
    val ok: Boolean get() = problem == null && proposals.isNotEmpty()
    val worstMiss: Int get() = misses.values.maxOfOrNull { abs(it) } ?: 0
}

object Predict {
    /** The fit needs at least this many tuned gears; with two it would always fit exactly. */
    const val MIN_POINTS = 3
    /** Tuned gears this many gears apart at least, so the stretch is measured, not guessed. */
    const val MIN_SPAN = 3
    /** A tuned gear the fit misses by more than this means there's no common pattern. */
    const val TOLERANCE = 8
    /** Smaller predicted changes aren't worth a write. */
    const val MIN_CHANGE = 2

    /**
     * [reference] is the table before tuning (gear → position), [now] the table on the bike,
     * [tuned] the gears the rider has corrected or confirmed by ear. Gear 1 is the calibration
     * anchor: never a point, never proposed.
     */
    fun fit(reference: Map<Int, Int>, now: Map<Int, Int>, tuned: Set<Int>): Prediction {
        val points = tuned.filter { it != 1 && reference[it] != null && now[it] != null }
            .associateWith { now.getValue(it) - reference.getValue(it) }.toSortedMap()
        fun fail(why: String) = Prediction(0.0, 0.0, points, emptyMap(), emptyList(), why)

        if (points.size < MIN_POINTS) {
            return fail("Tune at least $MIN_POINTS gears first (changed, or marked as running quietly), spread across the cassette.")
        }
        if (points.lastKey() - points.firstKey() < MIN_SPAN) {
            return fail("The tuned gears are too close together to tell how the whole cassette is off. Tune one further away too.")
        }

        val (offset, scale) = line(points, reference)
        fun predicted(gear: Int): Int = (offset + scale * reference.getValue(gear)).roundToInt()

        val misses = points.mapValues { (g, d) -> d - predicted(g) }
        if (misses.values.any { abs(it) > TOLERANCE }) {
            return Prediction(offset, scale, points, misses, emptyList(), noPattern(points, reference))
        }

        val proposals = reference.keys.sorted()
            .filter { it != 1 && it !in points && now[it] != null }
            .map { g ->
                val from = now.getValue(g)
                Proposal(g, from, reference.getValue(g) + predicted(g), extrapolated = g < points.firstKey() || g > points.lastKey())
            }
            .filter { abs(it.delta) >= MIN_CHANGE }

        if (proposals.isEmpty()) {
            return Prediction(offset, scale, points, misses, emptyList(), "The pattern says the other gears are already where they should be.")
        }

        // every gear must stay between its neighbours
        val result = now + proposals.associate { it.gear to it.to }
        val bad = result.toSortedMap().entries.zipWithNext().firstOrNull { (a, b) -> b.value <= a.value }
        if (bad != null) {
            return Prediction(offset, scale, points, misses, emptyList(),
                "The prediction would put gear ${bad.second.key} at or below gear ${bad.first.key}. Tune the rest by ear.")
        }
        return Prediction(offset, scale, points, misses, proposals)
    }

    /** Least squares: delta = offset + scale × reference position. */
    private fun line(points: Map<Int, Int>, reference: Map<Int, Int>): Pair<Double, Double> {
        val xs = points.keys.map { reference.getValue(it).toDouble() }
        val ys = points.values.map { it.toDouble() }
        val mx = xs.average()
        val my = ys.average()
        val sxx = xs.sumOf { (it - mx) * (it - mx) }
        val scale = if (sxx == 0.0) 0.0 else xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / sxx
        return (my - scale * mx) to scale
    }

    /**
     * Why there's no pattern. A least-squares fit spreads one bad gear's error over all of
     * them, so the gear it misses most isn't necessarily the odd one out. With four or more
     * tuned gears, leave each out in turn: if the others then agree, that one is the outlier.
     * With three there's no telling which one is off.
     */
    private fun noPattern(points: Map<Int, Int>, reference: Map<Int, Int>): String {
        if (points.size > MIN_POINTS) {
            val outliers = points.keys.mapNotNull { g ->
                val rest = points - g
                val (o, s) = line(rest, reference)
                val restFits = rest.all { (h, d) -> abs(d - (o + s * reference.getValue(h))) <= TOLERANCE }
                val miss = abs(points.getValue(g) - (o + s * reference.getValue(g))).roundToInt()
                if (restFits) Triple(g, miss, rest.keys) else null
            }
            val odd = outliers.maxByOrNull { it.second }
            if (odd != null) {
                return "Gear ${odd.first} doesn't fit the others: it's ${odd.second} away from what gears " +
                    "${odd.third.joinToString()} suggest. Check it again, or tune the rest by ear."
            }
        }
        return "Gears ${points.keys.joinToString()} don't follow one pattern. They seem to be off for different " +
            "reasons, so tune the rest by ear."
    }
}
