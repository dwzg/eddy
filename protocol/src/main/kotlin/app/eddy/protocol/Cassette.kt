package app.eddy.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * A cassette profile: how many speeds the cassette has and where the derailleur sits for each
 * sprocket. Gear 1 is the smallest sprocket; positions are in the derailleur's own units,
 * counted from its calibration zero, and rise strictly towards the largest sprocket.
 *
 * Profiles live only on the phone. The official app downloads its presets from Wheeltop's
 * cloud; Eddy instead keeps the user's own, saved from the bike or designed from scratch.
 */
@Serializable
data class CassetteProfile(
    val id: String,
    val name: String,
    val positions: List<Int>,
    val createdAt: Long = 0,
) {
    val speeds: Int get() = positions.size
    val table: Map<Int, Int> get() = positions.withIndex().associate { (i, v) -> i + 1 to v }
}

@Serializable
data class CassetteLibrary(val format: Int = 1, val profiles: List<CassetteProfile> = emptyList()) {
    fun toJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        fun fromJson(text: String): CassetteLibrary = json.decodeFromString(text)
    }
}

object Cassette {
    /** Speed counts Eddy offers: Wheeltop specifies the GeX for 3 to 14 speeds. */
    val SUPPORTED_SPEEDS = 3..14

    /** The usual gravel cassettes, offered as quick picks. */
    val COMMON_SPEEDS = 10..13

    /**
     * How far past the furthest position this derailleur has been used at a profile may go.
     * Beyond that the cage could reach the spokes, so Eddy refuses; up to it, it warns.
     */
    const val TRAVEL_MARGIN = 150

    data class Check(val errors: List<String>, val warnings: List<String>) {
        val ok: Boolean get() = errors.isEmpty()
    }

    /**
     * Everything that is wrong (blocks applying) or unusual (asks for care) about a table.
     * [knownTravel] is the furthest position this bike is known to use safely, or null if unknown.
     */
    fun check(positions: List<Int>, knownTravel: Int?, gearOne: Int? = null): Check {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (positions.size !in SUPPORTED_SPEEDS) {
            errors += "Eddy supports ${SUPPORTED_SPEEDS.first} to ${SUPPORTED_SPEEDS.last} speeds, not ${positions.size}"
            return Check(errors, warnings)
        }
        positions.forEachIndexed { i, v ->
            if (v !in 0..0xFFFF) errors += "Gear ${i + 1}: position $v is out of range"
        }
        if (gearOne != null && positions.first() != gearOne) {
            errors += "Gear 1 must stay at $gearOne, where Initial calibration put it (this profile has ${positions.first()})."
        }
        for (i in 1 until positions.size) {
            if (positions[i] <= positions[i - 1]) {
                errors += "Gear ${i + 1} must be higher than gear $i (${positions[i]} ≤ ${positions[i - 1]})"
            }
        }
        val top = positions.last()
        if (knownTravel != null && top > knownTravel) {
            val over = top - knownTravel
            if (over > TRAVEL_MARGIN) {
                errors += "Gear ${positions.size} is $over past the furthest position this derailleur has used ($knownTravel). " +
                    "Eddy allows at most $TRAVEL_MARGIN more; go further a step at a time in Tune."
            } else {
                warnings += "Gear ${positions.size} goes $over past the furthest position this derailleur has used ($knownTravel)."
            }
        }
        if (errors.isEmpty()) {
            val steps = (1 until positions.size).map { positions[it] - positions[it - 1] }
            val median = steps.sorted()[steps.size / 2]
            steps.forEachIndexed { i, s ->
                if (s * 2 < median) warnings += "Gears ${i + 1} and ${i + 2} are only $s apart (most steps are about $median)."
            }
        }
        return Check(errors, warnings)
    }

    /**
     * The same curve as [source], resampled to [speeds] gears: first and last positions stay
     * where they are, and the uneven spacing the derailleur's geometry needs is kept.
     */
    fun reshape(source: List<Int>, speeds: Int): List<Int> {
        require(source.size >= 2 && speeds >= 2)
        val raw = List(speeds) { i ->
            val s = i.toDouble() * (source.size - 1) / (speeds - 1)
            val lo = s.toInt().coerceAtMost(source.size - 2)
            val f = s - lo
            source[lo] + (source[lo + 1] - source[lo]) * f
        }
        return rising(raw.map { it.roundToInt() })
    }

    /** Evenly spaced from [first] to [last]. */
    fun even(first: Int, last: Int, speeds: Int): List<Int> {
        require(speeds >= 2 && last > first)
        return rising(List(speeds) { i -> (first + (last - first).toDouble() * i / (speeds - 1)).roundToInt() })
    }

    /** Scale [values] so they run from [first] to [last], keeping the relative spacing (and any hand edits). */
    fun stretch(values: List<Int>, first: Int, last: Int): List<Int> {
        require(values.size >= 2 && last > first)
        val a = values.first()
        val span = (values.last() - a).toDouble()
        if (span <= 0) return even(first, last, values.size)
        return rising(values.map { (first + (it - a) * (last - first) / span).roundToInt() })
    }

    /** Rounding can make neighbours equal; push them apart by one so the table stays strictly rising. */
    private fun rising(values: List<Int>): List<Int> {
        val out = values.toMutableList()
        for (i in 1 until out.size) if (out[i] <= out[i - 1]) out[i] = out[i - 1] + 1
        return out
    }
}
