package app.eddy.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.roundToInt

/**
 * How far one Initial-calibration step (0x95) moves the derailleur, measured on the bike
 * (roadmap item 6): the rider stepped from the smallest sprocket until the guide pulley lined
 * up under the second one. That took [steps] steps, and the gear table puts gear 2 [gap]
 * position units above gear 1, so one step ≈ gap / steps units.
 *
 * It's a rough figure: it assumes gear 2 is tuned well and the rider lined up by eye.
 */
@Serializable
data class StepSize(
    val steps: Int,
    val gap: Int,
    /** Whether `0x95 01` ("+") moved the derailleur toward the bigger sprockets. */
    val plusTowardBigger: Boolean,
    val measuredAt: Long = 0,
) {
    val unitsPerStep: Double get() = gap.toDouble() / steps

    /** Net "+" steps (the calibration counter) as position units toward the bigger sprockets. */
    fun unitsTowardBigger(netPlusSteps: Int): Int = ((if (plusTowardBigger) netPlusSteps else -netPlusSteps) * unitsPerStep).roundToInt()

    fun toJson(): String = json.encodeToString(serializer(), this)

    companion object {
        /** The measurement stops here, whatever happens: a sprocket is far less than this. */
        const val MAX_STEPS = 300

        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): StepSize? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
            ?.takeIf { it.steps > 0 && it.gap > 0 }

        /**
         * The result of a measurement, or null if it can't be one: no steps toward the bigger
         * sprockets, or a table without a sensible gear 1 → 2 gap.
         */
        fun measure(stepsTowardBigger: Int, table: Map<Int, Int>, plusTowardBigger: Boolean, at: Long = 0): StepSize? {
            val gap = (table[2] ?: return null) - (table[1] ?: return null)
            if (stepsTowardBigger <= 0 || gap <= 0) return null
            return StepSize(stepsTowardBigger, gap, plusTowardBigger, at)
        }
    }
}
