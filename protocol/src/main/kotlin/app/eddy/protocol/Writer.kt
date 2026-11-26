package app.eddy.protocol

/** The derailleur answered a write with something other than OK. */
class WriteRejectedException(what: String, reply: ByteArray) : EdsException("$what was rejected by the derailleur (reply ${reply.hex()})")

/** A write that Eddy refuses before sending, because the value is unsafe or meaningless. */
class InvalidSettingException(message: String) : EdsException(message)

/** GeX button slots as the vendor app names them. */
data class ButtonMap(val ab: Int, val a: Int, val c: Int) {
    init {
        require(ab in VALID && a in VALID && c in VALID) { "GeX buttons can only shift the rear derailleur (1 or 2)" }
    }

    /** At least one button shifts each way; otherwise the rider is stuck in one direction. */
    val canShiftBothWays: Boolean get() = listOf(ab, a, c).let { 1 in it && 2 in it }

    /** The digits the config block reports for these slots (`KeySwitch` starts with them). */
    val digits: String get() = "$ab$a$c"

    companion object {
        private val VALID = setOf(1, 2)
        /** Factory default (vendor app's "restore"): right main = easier, right second and left = harder. */
        val DEFAULT = ButtonMap(ab = 1, a = 2, c = 1)

        fun fromKeySwitch(digits: String?): ButtonMap? {
            if (digits == null || digits.length < 3) return null
            val v = digits.take(3).map { it.digitToIntOrNull() ?: return null }
            return runCatching { ButtonMap(v[0], v[1], v[2]) }.getOrNull()
        }
    }
}

/**
 * Settings writes, modelled on what the official app 2.0.13 sends for the GeX. Each method waits for the device's reply and checks it; gear
 * positions are additionally read back.
 */
class EdsWriter(private val link: EdsLink) {
    private val reader = EdsReader(link)

    private fun checkOk(what: String, reply: Frame) {
        // Generic OK reply: one byte, 00 = success.
        if (reply.payload.isEmpty() || reply.payload[0] != 0.toByte()) throw WriteRejectedException(what, reply.payload)
    }

    /**
     * Write one gear's absolute position (0x92), then read the table back and return the
     * position the derailleur now reports for that gear.
     */
    suspend fun setGearPosition(gear: Int, position: Int, totalGears: Int): Int {
        if (gear !in 1..totalGears) throw InvalidSettingException("Gear $gear does not exist")
        if (gear == 1) throw InvalidSettingException(GEAR_ONE_LOCKED)
        if (position !in 0..0xFFFF) throw InvalidSettingException("Position $position is out of range")
        val reply = link.request(
            Commands.SET_GEAR_POSITION,
            byteArrayOf(gear.toByte()) + u16be(position),
            note = "set gear $gear position $position",
        )
        checkOk("Gear $gear position", reply)
        return reader.readGearTable(totalGears)[gear]
            ?: throw ProtocolException("gear $gear missing from read-back")
    }

    /** Write several positions, one after the other, each after the previous reply (like the vendor's restore). */
    suspend fun setGearTable(positions: Map<Int, Int>, totalGears: Int, onProgress: (Int, Int) -> Unit = { _, _ -> }): Map<Int, Int> {
        validateTable(positions, totalGears)
        if (1 in positions) throw InvalidSettingException(GEAR_ONE_LOCKED)
        var done = 0
        for ((gear, value) in positions.toSortedMap()) {
            val reply = link.request(
                Commands.SET_GEAR_POSITION,
                byteArrayOf(gear.toByte()) + u16be(value),
                note = "restore gear $gear position $value",
            )
            checkOk("Gear $gear position", reply)
            onProgress(++done, positions.size)
        }
        return reader.readGearTable(totalGears)
    }

    /**
     * Switch to another cassette: the number of speeds (0x91, only if it changes), then
     * every gear's position (0x92, gear 1 first), as the official app's cassette replacement
     * does. The speed count and the whole table are read back and must match.
     *
     * Refused before anything is sent if the table fails [Cassette.check], or if the bike is in
     * a gear the new cassette won't have.
     */
    suspend fun applyCassette(
        positions: List<Int>,
        currentTotal: Int,
        currentGear: Int?,
        knownTravel: Int?,
        gearOne: Int?,
        onProgress: (String) -> Unit = {},
    ): Map<Int, Int> {
        val check = Cassette.check(positions, knownTravel, gearOne)
        if (!check.ok) throw InvalidSettingException(check.errors.first())
        val speeds = positions.size
        if (currentGear != null && currentGear > speeds) {
            throw InvalidSettingException("You're in gear $currentGear. Shift to gear $speeds or lower first.")
        }
        if (speeds != currentTotal) {
            onProgress("Setting $speeds speeds")
            checkOk("Number of speeds", link.request(Commands.SET_TOTAL_GEARS, byteArrayOf(speeds.toByte()), note = "total gears $speeds"))
            val reported = reader.readConfig().parsed.totalGears
            if (reported != speeds) throw ProtocolException("the derailleur reports $reported speeds after setting $speeds")
        }
        val table = positions.withIndex().associate { (i, v) -> i + 1 to v }
        // gear 1 is the calibration anchor and already matches (checked above): write 2..n
        val readBack = setGearTable(table - 1, speeds) { done, total -> onProgress("Writing gear $done of $total") }
        val wrong = table.entries.firstOrNull { (g, v) -> readBack[g] != v }
        if (wrong != null) {
            throw ProtocolException("gear ${wrong.key} reads back as ${readBack[wrong.key]}, expected ${wrong.value}")
        }
        return readBack
    }

    /** One gear up (bigger sprocket, easier) or down, like a single lever tap (0x99). */
    suspend fun shift(up: Boolean, currentGear: Int, totalGears: Int) {
        if (up && currentGear >= totalGears) throw InvalidSettingException("Already in the easiest gear")
        if (!up && currentGear <= 1) throw InvalidSettingException("Already in the hardest gear")
        // never retried: if only the reply was lost, a retry would shift twice
        checkOk("Shift", link.request(Commands.SHIFT, byteArrayOf(if (up) 1 else 2), retries = 0, note = if (up) "shift up" else "shift down"))
    }

    /**
     * One initial-calibration step (0x95), like one 500 ms tick of the official app's arrows:
     * [increase] = "+" (`01`), otherwise "−" (`02`). Calibration re-anchors gear 1, so it is
     * refused unless the derailleur is in gear 1 (the official app only asks). Never retried:
     * a lost reply must not turn into two steps.
     *
     * [countIsWrong] is for recovery only: the rider has confirmed the chain is on the smallest
     * sprocket although the derailleur counts a higher gear. A step is then expected to
     * re-anchor gear 1 here and reset the count to 1; the caller must read the gear back and
     * stop if it didn't.
     */
    suspend fun calibrationStep(increase: Boolean, currentGear: Int?, countIsWrong: Boolean = false) {
        if (currentGear == null || (currentGear != 1 && !countIsWrong)) {
            throw InvalidSettingException("Calibration only works in gear 1, with the chain on the smallest sprocket. Shift there first.")
        }
        checkOk(
            "Calibration step",
            link.request(Commands.CALIBRATION_STEP, byteArrayOf(if (increase) 1 else 2), retries = 0, note = if (increase) "calibrate +" else "calibrate -"),
        )
    }

    /**
     * One trim step for the gear the derailleur is in (0x95 03 = +, 04 = −), like a tap on the
     * official app's fine-tune panel. [increase] moves the gear's position up, toward the bigger
     * sprockets [inferred: the app shows it as +, with no GeX inversion]. The derailleur stores
     * the new position itself and reports it with a 0x68 push.
     *
     * Refused in gear 1 (the firmware rejects it there too: gear 1 is the calibration anchor)
     * and when the current gear is unknown. Never retried: a lost reply must not become two
     * trims. Unlike 01/02 this doesn't re-anchor anything.
     */
    suspend fun trim(increase: Boolean, currentGear: Int?) {
        if (currentGear == null) throw InvalidSettingException("Eddy doesn't know which gear the derailleur is in. Read again first.")
        if (currentGear == 1) throw InvalidSettingException(GEAR_ONE_LOCKED)
        checkOk("Trim", link.request(Commands.CALIBRATION_STEP, byteArrayOf(if (increase) 3 else 4), retries = 0, note = if (increase) "trim +" else "trim -"))
    }

    /** Button mapping (0x9C). The reply echoes the mapping; it must match what was sent. */
    suspend fun setButtons(map: ButtonMap): ButtonMap {
        val reply = link.request(
            Commands.BUTTON_MAP,
            byteArrayOf(map.ab.toByte(), map.a.toByte(), map.c.toByte(), 0),
            note = "button map ${map.digits}",
        ).payload
        if (reply.size < 3) throw WriteRejectedException("Button mapping", reply)
        val echoed = ButtonMap.fromKeySwitch("${reply.u8(0)}${reply.u8(1)}${reply.u8(2)}")
        if (echoed != map) throw WriteRejectedException("Button mapping", reply)
        return echoed
    }

    /**
     * Riding mode: 0x93 (1 = Racing, 2 = Standard), then 0x63 so the derailleur stays awake
     * in Racing and may sleep in Standard. The vendor app refuses Racing below 30 % battery.
     */
    suspend fun setMode(racing: Boolean, batteryPercent: Int?) {
        if (racing && (batteryPercent ?: 0) < RACING_MIN_BATTERY) {
            throw InvalidSettingException("Racing mode needs at least $RACING_MIN_BATTERY % battery")
        }
        checkOk("Riding mode", link.request(Commands.SET_MODE, byteArrayOf(if (racing) 1 else 2), note = if (racing) "mode racing" else "mode standard"))
        checkOk("Sleep setting", link.request(Commands.KEEP_AWAKE, byteArrayOf(if (racing) 1 else 0), note = if (racing) "stay awake" else "sleep allowed"))
    }

    /**
     * Keep the derailleur awake (0x63 01) or let it sleep again (0x63 00), without changing the
     * riding mode. Used while tuning in a stand, so it doesn't fall asleep after two minutes.
     */
    suspend fun setKeepAwake(awake: Boolean) {
        checkOk("Sleep setting", link.request(Commands.KEEP_AWAKE, byteArrayOf(if (awake) 1 else 0), note = if (awake) "stay awake" else "sleep allowed"))
    }

    companion object {
        const val RACING_MIN_BATTERY = 30

        /**
         * Gear 1 is the calibration anchor. The derailleur itself rejects a fine-tune of gear 1
         * and the official app then sends the rider to Initial calibration; Eddy never writes it.
         */
        const val GEAR_ONE_LOCKED = "Gear 1 is set by Initial calibration, not by fine-tuning."

        /** Positions must rise strictly from gear 1 (smallest sprocket) to the largest. */
        fun validateTable(positions: Map<Int, Int>, totalGears: Int) {
            for ((g, v) in positions) {
                if (g !in 1..totalGears) throw InvalidSettingException("Gear $g does not exist")
                if (v !in 0..0xFFFF) throw InvalidSettingException("Position $v is out of range")
            }
        }

        /**
         * The range a gear's position may take without crossing its neighbours: each gear must
         * stay above the one below it and below the one above it.
         */
        fun allowedRange(gear: Int, table: Map<Int, Int>): IntRange {
            if (gear == 1) return table[1]?.let { it..it } ?: IntRange.EMPTY
            val lower = table[gear - 1]?.plus(1) ?: 0
            val upper = table[gear + 1]?.minus(1) ?: 0xFFFF
            return lower..upper
        }
    }
}
