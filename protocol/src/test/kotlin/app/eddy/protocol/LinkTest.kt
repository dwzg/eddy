package app.eddy.protocol

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private val HEALTHY_TABLE = listOf(0, 111, 246, 365, 470, 603, 739, 866, 999, 1122, 1355, 1521)

/** Answers each TX with the RX notifications recorded for it in a real capture. */
private class ReplayTransport(private val scope: CoroutineScope, resource: String) : Transport {
    private val script = LinkedHashMap<String, MutableList<String>>()
    private var receiver: (ByteArray) -> Unit = {}
    val unanswered = mutableListOf<String>()

    init {
        var tx: String? = null
        val text = ReplayTransport::class.java.getResource(resource)!!.readText()
        for (line in text.lines()) {
            when {
                line.startsWith("TX ") -> tx = line.substring(3).also { script.getOrPut(it) { mutableListOf() } }
                line.startsWith("RX ") -> script.getValue(tx!!) += line.substring(3)
            }
        }
    }

    override fun setReceiver(receiver: (ByteArray) -> Unit) {
        this.receiver = receiver
    }

    override suspend fun write(data: ByteArray) {
        val replies = script[data.hex()]
        if (replies == null) {
            unanswered += data.hex()
            return
        }
        scope.launch { replies.forEach { delay(10); receiver(hexBytes(it)) } }
    }
}

class LinkTest {
    @Test
    fun replaysRealCaptureByteForByte() = runTest {
        val replay = ReplayTransport(backgroundScope, "/capture_known_good.txt")
        val reader = EdsReader(EdsLink(replay))
        assertEquals(0xC9, reader.handshake())
        val snap = reader.readAll("EDS GeX")

        assertEquals(792, snap.status?.rearBatteryRaw)
        assertEquals(75, snap.status?.rearBatteryPercent)
        assertEquals(1, snap.currentGear)
        assertEquals(true, snap.chainProtection)
        val cfg = snap.config!!
        assertEquals(29, cfg.packs)
        assertEquals(0x51, cfg.deviceType)
        assertEquals("12102112", cfg.parsed.keySwitch)
        // the real GeX passes the model guard
        assertTrue(ModelCheck.of(cfg.parsed, "EDS GeX").writable)
        assertEquals("22.4,3", cfg.entries["H_Ver"])
        assertEquals(HEALTHY_TABLE, snap.gearTable.values.toList())
        assertEquals(snap.gearTable, cfg.parsed.gearPositions)

        // The MAC exchanges were scrubbed from the fixture: those steps fail, the rest still ran.
        assertEquals(setOf("Left shifter address", "Right shifter address"), snap.errors.keys)
        assertTrue(replay.unanswered.all { it.startsWith("fe 32 c9 64") }, "only MAC reads unanswered: ${replay.unanswered}")
    }

    @Test
    fun fullReadAgainstSimulator() = runTest {
        val fake = FakeEds(backgroundScope, startGear = 4)
        val reader = EdsReader(EdsLink(fake))
        reader.handshake()
        val snap = reader.readAll()
        assertEquals(emptyMap(), snap.errors)
        assertEquals(4, snap.currentGear)
        assertEquals(HEALTHY_TABLE, snap.gearTable.values.toList())
        assertEquals(mapOf("Left shifter" to "C0:FF:EE:00:00:36", "Right shifter" to "C0:FF:EE:00:00:38"), snap.macs)
        assertEquals(4, snap.config!!.parsed.currentGear)
        // round-trips as JSON
        assertEquals(snap, Snapshot.fromJson(snap.toJson()))
    }

    @Test
    fun wrongPasswordFailsHandshake() = runTest {
        val fake = FakeEds(backgroundScope, password = "other")
        assertFailsWith<HandshakeFailedException> { EdsReader(EdsLink(fake)).handshake() }
    }

    @Test
    fun refusesEveryCommandEddyDoesNotOffer() = runTest {
        val fake = FakeEds(backgroundScope)
        val link = EdsLink(fake)
        EdsReader(link).handshake()
        // Jump-to-gear, continuous shift, chain protection,
        // shutdown, pairing, factory reset, firmware upgrade, front derailleur.
        val blocked = listOf(0x94, 0x62, 0x66, 0x90, 0x65, 0xBA, 0xF0, 0x82, 0x83, 0x84, 0x85, 0x86, 0x89)
        for (cmd in blocked) {
            assertFailsWith<RefusedCommandException> { link.request(cmd, byteArrayOf(1)) }
        }
        assertEquals(listOf(0x11), fake.received.map { it.cmd }, "nothing but the handshake reached the device")
    }

    @Test
    fun readOnlyLinkRefusesSettingsWrites() = runTest {
        val fake = FakeEds(backgroundScope)
        val link = EdsLink(fake, allowed = Commands.READ_ONLY)
        EdsReader(link).handshake()
        for (cmd in Commands.SETTINGS_WRITES) {
            assertFailsWith<RefusedCommandException> { link.request(cmd, byteArrayOf(1)) }
        }
        assertEquals(listOf(0x11), fake.received.map { it.cmd })
    }

    @Test
    fun gearPushesAreForwarded() = runTest {
        val fake = FakeEds(backgroundScope, startGear = 5)
        val link = EdsLink(fake)
        EdsReader(link).handshake()
        val push = async { link.pushes.first { it.cmd == Commands.PUSH_GEAR_REPORT } }
        delay(1)
        fake.shift(+1)
        val report = GearReport.decode(push.await().payload)!!
        assertEquals(6, report.gear)
        assertEquals(80, report.batteryPercent)
    }

    @Test
    fun closeFailsPendingAndLaterRequests() = runTest {
        val silent = object : Transport {
            override fun setReceiver(receiver: (ByteArray) -> Unit) = Unit
            override suspend fun write(data: ByteArray) = Unit
        }
        val link = EdsLink(silent)
        val pending = async { runCatching { link.request(Commands.CURRENT_GEAR, timeoutMs = 10_000) } }
        delay(100)
        link.close("device disconnected")
        assertTrue(pending.await().exceptionOrNull() is DisconnectedException)
        assertFailsWith<DisconnectedException> { link.request(Commands.CURRENT_GEAR) }
    }
}
