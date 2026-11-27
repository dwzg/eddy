package app.eddy.protocol

import java.util.Locale
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant

const val DEFAULT_PASSWORD = "yOTmK50z"

class HandshakeFailedException(message: String, cause: Throwable? = null) : EdsException(message, cause)

@Serializable
data class ConfigSnapshot(
    val packs: Int,
    val deviceType: Int,
    val text: String,
    val entries: Map<String, String>,
) {
    val parsed: DeviceConfig get() = DeviceConfig(entries)
}

/** Everything Eddy can read from the device in one go. Saved as a JSON backup on every connect. */
@Serializable
data class Snapshot(
    val format: Int = 1,
    val takenAt: String,
    val tool: String = "Eddy (read-only)",
    val deviceName: String? = null,
    val deviceAddress: String? = null,
    val status: Status? = null,
    val currentGear: Int? = null,
    val chainProtection: Boolean? = null,
    val macs: Map<String, String> = emptyMap(),
    val config: ConfigSnapshot? = null,
    /** Rear positions from 0x61, gear (1-based) to raw position. */
    val gearTable: Map<Int, Int> = emptyMap(),
    /** Steps that failed, step name to error. */
    val errors: Map<String, String> = emptyMap(),
    val traffic: List<String> = emptyList(),
) {
    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        val JSON = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }
        fun fromJson(text: String): Snapshot = JSON.decodeFromString(serializer(), text)
    }
}

data class ReadProgress(val label: String, val fraction: Float)

/** High-level, read-only operations. */
class EdsReader(val link: EdsLink) {

    /** 0x11 with the ASCII password; the 1-byte reply is the session key. */
    suspend fun handshake(password: String = DEFAULT_PASSWORD): Int {
        val reply = try {
            link.request(Commands.HANDSHAKE, password.toByteArray(Charsets.US_ASCII), timeoutMs = 1000, retries = 2, note = "handshake")
        } catch (e: NoReplyException) {
            throw HandshakeFailedException("The derailleur did not answer the handshake. It may use a per-device password.", e)
        }
        if (reply.payload.size != 1) throw HandshakeFailedException("unexpected handshake reply: ${reply.payload.hex()}")
        link.key = reply.payload.u8(0)
        link.traffic.note("handshake ok, session key ${link.key.hex2()}")
        return link.key
    }

    suspend fun readStatus(): Status =
        Status.decode(link.request(Commands.STATUS, byteArrayOf(0, 12), timeoutMs = 3000, note = "status").payload)

    suspend fun readCurrentGear(): Int {
        val p = link.request(Commands.CURRENT_GEAR, note = "current gear").payload
        if (p.isEmpty()) throw ProtocolException("empty current-gear reply")
        return p.u8(0)
    }

    suspend fun readChainProtection(): Boolean {
        val p = link.request(Commands.CHAIN_PROTECTION_READ, byteArrayOf(1), note = "chain protection").payload
        return p.isNotEmpty() && p[0] != 0.toByte()
    }

    suspend fun readMac(component: Component): String {
        val p = link.request(Commands.DEVICE_MAC, byteArrayOf(component.code.toByte()), note = "MAC of ${component.label}").payload
        if (p.size < 7) throw ProtocolException("short MAC reply: ${p.hex()}")
        return (1..6).joinToString(":") { "%02X".format(Locale.US, p.u8(it)) }
    }

    /** 0xFA header, then one 0xFB per 16-byte pack; CRC-checked over the whole blob. */
    suspend fun readConfig(onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): ConfigSnapshot {
        val p = link.request(Commands.CONFIG_START, timeoutMs = 2000, note = "start config read").payload
        if (p.size != 9) throw ProtocolException("unexpected 0xFA reply length ${p.size}: ${p.hex()}")
        val total = p.u16(0)
        val crc = p.u16(2)
        val deviceType = p.u8(4)
        var blob = ByteArray(0)
        for (i in 0 until total) {
            blob += link.readPack(i, deviceType)
            onProgress(i + 1, total)
        }
        val actual = Crc16.modbus(blob)
        if (actual != crc) throw ProtocolException("config CRC mismatch: expected %04X, got %04X".format(Locale.US, crc, actual))
        val text = DeviceConfig.blobToText(blob)
        return ConfigSnapshot(total, deviceType, text, DeviceConfig.parse(text).entries)
    }

    /** 0x61 (type 2 = rear), six gears per request, like the vendor app. */
    suspend fun readGearTable(totalHint: Int?): Map<Int, Int> {
        val limit = if (totalHint != null && totalHint in 1..14) totalHint else 14
        val out = LinkedHashMap<Int, Int>()
        var first = 1
        while (first <= limit) {
            val count = minOf(6, limit - first + 1)
            val reply = link.request(
                Commands.GEAR_VALUES, byteArrayOf(2, first.toByte(), count.toByte()),
                note = "rear gear values $first..${first + count - 1}",
            ).payload
            val got = reply.size / 2
            for (i in 0 until got) out[first + i] = reply.u16(i * 2)
            if (got < count) break
            first += count
        }
        return out
    }

    /**
     * Every read, in the probe's order. A failing step is recorded and the rest still run,
     * except when the link is gone.
     */
    suspend fun readAll(
        deviceName: String? = null,
        deviceAddress: String? = null,
        onProgress: (ReadProgress) -> Unit = {},
    ): Snapshot {
        val errors = LinkedHashMap<String, String>()
        suspend fun <T> step(name: String, fraction: Float, block: suspend () -> T): T? {
            onProgress(ReadProgress(name, fraction))
            return try {
                block()
            } catch (e: DisconnectedException) {
                throw e
            } catch (e: EdsException) {
                errors[name] = e.message ?: e.toString()
                null
            }
        }

        val status = step("Battery and status", 0.02f) { readStatus() }
        val gear = step("Current gear", 0.06f) { readCurrentGear() }
        val protection = step("Chain protection", 0.10f) { readChainProtection() }
        val macs = LinkedHashMap<String, String>()
        for (c in listOf(Component.LEFT_SHIFTER, Component.RIGHT_SHIFTER)) {
            step("${c.label} address", 0.13f) { readMac(c) }?.let { macs[c.label] = it }
        }
        val config = step("Config block", 0.18f) {
            readConfig { done, total -> onProgress(ReadProgress("Config block $done/$total", 0.18f + 0.72f * done / total)) }
        }
        val table = step("Gear table", 0.92f) { readGearTable(config?.parsed?.totalGears) } ?: emptyMap()
        onProgress(ReadProgress("Done", 1f))

        return Snapshot(
            takenAt = Instant.now().toString(),
            deviceName = deviceName,
            deviceAddress = deviceAddress,
            status = status,
            currentGear = gear,
            chainProtection = protection,
            macs = macs,
            config = config,
            gearTable = table,
            errors = errors,
            traffic = link.traffic.lines,
        )
    }
}
