package app.eddy.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What Eddy last saw on a derailleur: gear positions, button digits and riding mode
 * (roadmap item 7). Kept up to date while connected, including Eddy's own writes, so on the
 * next connect any difference was made somewhere else (the official app, a reset, a mechanic).
 */
@Serializable
data class KnownSetup(
    val gears: Map<Int, Int>,
    /** The first three `KeySwitch` digits (ab, a, c), as [ButtonMap.digits]. */
    val buttons: String? = null,
    val racing: Boolean? = null,
    val at: Long = 0,
) {
    fun toJson(): String = json.encodeToString(serializer(), this)

    /** Same settings, whenever they were seen. */
    fun sameAs(other: KnownSetup): Boolean = gears == other.gears && buttons == other.buttons && racing == other.racing

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromJson(text: String): KnownSetup? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()

        /** What changed from [was] to [now]. Unknown values (null) never count as a change. */
        fun diff(was: KnownSetup, now: KnownSetup): List<SetupChange> = buildList {
            if (was.gears.isNotEmpty() && now.gears.isNotEmpty()) {
                if (was.gears.size != now.gears.size) {
                    add(SetupChange.Speeds(was.gears.size, now.gears.size))
                } else {
                    for (g in now.gears.keys.sorted()) {
                        val a = was.gears[g] ?: continue
                        val b = now.gears.getValue(g)
                        if (a != b) add(if (g == 1) SetupChange.GearOne(a, b) else SetupChange.Gear(g, a, b))
                    }
                }
                if (was.gears.size != now.gears.size) {
                    val a = was.gears[1]
                    val b = now.gears[1]
                    if (a != null && b != null && a != b) add(SetupChange.GearOne(a, b))
                }
            }
            if (was.buttons != null && now.buttons != null && was.buttons != now.buttons) add(SetupChange.Buttons(was.buttons, now.buttons))
            if (was.racing != null && now.racing != null && was.racing != now.racing) add(SetupChange.Mode(was.racing, now.racing))
        }
    }
}

/** One difference between what Eddy last saw and the derailleur now. */
sealed class SetupChange {
    /** Can "Put it back" restore it? Gear 1 only moves by calibration. */
    open val restorable: Boolean get() = true

    data class Speeds(val was: Int, val now: Int) : SetupChange()
    data class Gear(val gear: Int, val was: Int, val now: Int) : SetupChange()
    data class GearOne(val was: Int, val now: Int) : SetupChange() {
        override val restorable: Boolean get() = false
    }
    data class Buttons(val was: String, val now: String) : SetupChange()
    data class Mode(val wasRacing: Boolean, val nowRacing: Boolean) : SetupChange()
}
