package app.eddy.protocol

import kotlinx.serialization.Serializable

/** Battery percent table from the vendor app's `batteryToPercent`. */
object Battery {
    private val TABLE = listOf(
        820 to 100, 816 to 95, 812 to 90, 808 to 85, 800 to 80, 792 to 75,
        780 to 70, 776 to 65, 770 to 60, 766 to 55, 760 to 50, 750 to 40,
        746 to 35, 740 to 30, 736 to 25, 730 to 20, 710 to 10, 690 to 5,
    )

    /** Rear-derailleur battery raw value (0x60 `power`, config `H_POWER`) to percent. */
    fun percent(raw: Int): Int = TABLE.firstOrNull { raw >= it.first }?.second ?: 0
}

/** 0x60 reply. Field meanings as observed on a real GeX. */
@Serializable
data class Status(
    val raw: String,
    val rearBatteryRaw: Int,
    val rearBatteryPercent: Int,
    val rightShifterVolts: Double,
    /** Byte 4. Matches 0x97 on the GeX [inferred]; use [EdsReader.readCurrentGear] for the gear. */
    val byte4: Int,
    val byte5: Int,
    val frontBatteryRaw: Int,
    val leftShifterVolts: Double,
    val byte10: Int,
    val byte11: Int,
    /** Last byte: racingMode on the GeX (≠0 = on). */
    val byte12: Int?,
) {
    companion object {
        fun decode(p: ByteArray): Status {
            if (p.size < 12) throw ProtocolException("status reply too short: ${p.hex()}")
            return Status(
                raw = p.hex(),
                rearBatteryRaw = p.u16(0),
                rearBatteryPercent = Battery.percent(p.u16(0)),
                rightShifterVolts = p.u16(2) / 100.0,
                byte4 = p.u8(4),
                byte5 = p.u8(5),
                frontBatteryRaw = p.u16(6),
                leftShifterVolts = p.u16(8) / 100.0,
                byte10 = p.u8(10),
                byte11 = p.u8(11),
                byte12 = if (p.size >= 13) p.u8(12) else null,
            )
        }
    }
}

/**
 * 0x98 push, sent on every gear change. [verified] on a GeX: the first two fields are
 * little-endian (the vendor app decodes them big-endian but never uses them).
 */
data class GearReport(val batteryPercent: Int, val field2: Int, val gear: Int, val state: Int) {
    companion object {
        fun decode(p: ByteArray): GearReport? =
            if (p.size < 6) null else GearReport(p.u16le(0), p.u16le(2), p.u8(4), p.u8(5))
    }
}

/**
 * 0x68 push (`backGearFineInfo`): the current gear (0-based on the wire, 1-based here) and the
 * position the derailleur has stored for it. Nothing enables it; the official app only
 * listens, and uses it on its fine-tune panel after a trim (0x95 03/04).
 */
data class PositionReport(val gear: Int, val position: Int) {
    companion object {
        fun decode(p: ByteArray): PositionReport? = if (p.size < 3) null else PositionReport(p.u8(0) + 1, p.u16(1))
    }
}

/** What a button slot does (0x9C / `KeySwitch` digits). */
enum class ButtonAction(val code: Int, val label: String) {
    NONE(0, "Nothing"),
    REAR_DOWN(1, "Smaller sprocket (harder)"),
    REAR_UP(2, "Bigger sprocket (easier)"),
    FRONT_TOGGLE(3, "Front toggle"),
    FRONT_UP(4, "Front up"),
    FRONT_DOWN(5, "Front down");

    companion object {
        fun of(code: Int): ButtonAction? = entries.firstOrNull { it.code == code }
    }
}

data class ButtonSlot(val slot: String, val button: String, val action: ButtonAction?, val digit: Char)

/**
 * The text config block from 0xFA/0xFB, plus typed accessors for the keys a GeX sends.
 */
class DeviceConfig(val entries: Map<String, String>) {
    val name: String? get() = entries["H_NAME"]
    val totalGears: Int? get() = entries["TOTAL_CNT"]?.toIntOrNull()
    val currentGear: Int? get() = entries["NUM"]?.toIntOrNull()
    val keySwitch: String? get() = entries["KeySwitch"]
    val racingMode: Boolean? get() = (entries["RacingMode"] ?: entries["RACINGMODE"])?.toIntOrNull()?.let { it != 0 }
    val errorCode: String? get() = entries["ERRCODE"]
    val errorList: String? get() = entries["ErrList"]
    val rearBatteryRaw: Int? get() = entries["H_POWER"]?.toIntOrNull()
    val leftShifterVolts: Double? get() = entries["L_POWER"]?.toIntOrNull()?.div(100.0)
    val rightShifterVolts: Double? get() = entries["R_POWER"]?.toIntOrNull()?.div(100.0)

    /** True when a front derailleur reports in: gears in `Q_TOTAL`, or a front firmware version. */
    val hasFrontDerailleur: Boolean
        get() = (entries["Q_TOTAL"]?.toIntOrNull() ?: 0) > 0 ||
            entries["Q_Ver"]?.substringBefore(',')?.let { it.isNotBlank() && it.toDoubleOrNull() != 0.0 } == true

    /** Rear positions by gear (1-based), from `H_GEA[n]` or the MTB `GEARS[n]`. */
    val gearPositions: Map<Int, Int>
        get() = entries.mapNotNull { (k, v) ->
            GEAR_KEY.matchEntire(k)?.let { m -> v.toIntOrNull()?.let { m.groupValues[1].toInt() to it } }
        }.sortedBy { it.first }.toMap()

    /**
     * Firmware versions, labelled. "0.0" means the component is absent (e.g. no front derailleur
     * on 1×). Only the part before a comma counts: the GeX sends `H_Ver:22.4,3`, and the official
     * app splits the block on commas, so it shows (and checks updates against) 22.4 and drops the
     * `3`, whose meaning is unknown. The raw value stays in [entries].
     */
    val versions: List<Pair<String, String>>
        get() = entries.filter { (k, v) -> (k.endsWith("_V") || k.endsWith("_Ver")) && v != "0.0" }
            .map { (k, v) -> (VERSION_LABELS[k] ?: k) to v.substringBefore(',') }

    /**
     * The GeX's 8 KeySwitch digits are in the TXTT order [ab, a, c, b, d, e, f, g]. The vendor
     * app's GeX screen only exposes the first three; the rest are reported as unknown slots.
     */
    val buttons: List<ButtonSlot>
        get() {
            val digits = keySwitch ?: return emptyList()
            return digits.mapIndexedNotNull { i, ch ->
                val (slot, button) = BUTTON_SLOTS.getOrNull(i) ?: return@mapIndexedNotNull null
                ButtonSlot(slot, button, ButtonAction.of(ch.digitToIntOrNull() ?: -1), ch)
            }
        }

    companion object {
        private val GEAR_KEY = Regex("""(?:H_GEA|GEARS)\[(\d+)]""")
        private val BUTTON_SLOTS = listOf(
            "ab" to "Right lever, second button",
            "a" to "Right lever, main button",
            "c" to "Left lever",
            "b" to "Unknown slot b",
            "d" to "Unknown slot d",
            "e" to "Unknown slot e",
            "f" to "Unknown slot f",
            "g" to "Unknown slot g",
        )
        private val VERSION_LABELS = mapOf(
            "H_Ver" to "Rear derailleur",
            "GEARS_V" to "Rear derailleur",
            "Q_Ver" to "Front derailleur",
            "L_Ver" to "Left shifter",
            "R_Ver" to "Right shifter",
            "REMOTE_V" to "Shifter",
            "ANT_Ver" to "ANT+",
        )

        /**
         * KEY:VALUE items separated by ',' or newlines. Some values contain commas themselves
         * ("H_Ver:22.4,3", "ErrList:0x0,0x0,0x0"), so an item without ':' continues the previous value.
         */
        fun parse(text: String): DeviceConfig {
            val out = LinkedHashMap<String, String>()
            var last: String? = null
            for (rawItem in text.replace("\r", "\n").replace(",", "\n").split("\n")) {
                val item = rawItem.trim()
                if (item.isEmpty()) continue
                val sep = item.indexOf(':')
                if (sep >= 0) {
                    last = item.substring(0, sep).trim()
                    out[last] = item.substring(sep + 1).trim()
                } else if (last != null) {
                    out[last] = out[last] + "," + item
                }
            }
            return DeviceConfig(out)
        }

        /** Strip the zero padding of a reassembled config blob and decode it. */
        fun blobToText(blob: ByteArray): String {
            var end = blob.size
            while (end > 0 && blob[end - 1] == 0.toByte()) end--
            return blob.copyOfRange(0, end).toString(Charsets.UTF_8)
        }
    }
}

/** What a fault code means. Only 0x40 has a local description in the vendor app. */
fun describeFault(code: String?): String? = when (code?.lowercase()) {
    null -> null
    "0x0", "0", "0x00" -> null
    "0x40" -> "Gear data abnormal. Run Initial Calibration (chain on the smallest sprocket)."
    else -> "Fault $code. The vendor only publishes descriptions in its cloud."
}

/** Component codes for 0x64. */
enum class Component(val code: Int, val label: String) {
    LEFT_SHIFTER(0x36, "Left shifter"),
    RIGHT_SHIFTER(0x38, "Right shifter"),
    FRONT_DERAILLEUR(0x39, "Front derailleur"),
}
