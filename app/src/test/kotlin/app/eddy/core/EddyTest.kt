package app.eddy.core

import app.eddy.Phase
import app.eddy.UiState
import app.eddy.protocol.Commands
import app.eddy.protocol.FakeEds
import app.eddy.protocol.SetupChange
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The feature objects against the simulated derailleur, in virtual time. */
class EddyTest {
    private val dir: File = createTempDirectory("eddy-test").toFile()
    private val store = MemoryStore()
    private val sessions = mutableListOf<CoroutineScope>()

    @AfterTest
    fun cleanUp() {
        sessions.forEach { it.cancel() }
        dir.deleteRecursively()
    }

    private class Rig(val eddy: Eddy, val fake: FakeEds)

    /** Connect to a fresh simulated GeX (as a real, non-demo device, so records and backups are kept). */
    private suspend fun TestScope.connect(
        startGear: Int = 5,
        gears: List<Int>? = null,
        name: String = "EDS GeX",
        setup: FakeEds.() -> Unit = {},
    ): Rig {
        // its own scope on the test dispatcher: advanceUntilIdle() runs it (it skips backgroundScope),
        // and an unparented Job so the never-ending session doesn't keep runTest waiting
        val scope = CoroutineScope(coroutineContext + Job())
        sessions += scope
        val eddy = Eddy(scope, store, dir, io = StandardTestDispatcher(testScheduler))
        var fake: FakeEds? = null
        eddy.connect(name, ADDRESS, demo = false) { scope ->
            val f = if (gears != null) FakeEds(scope, gears = gears, startGear = startGear) else FakeEds(scope, startGear = startGear)
            f.setup()
            fake = f
            Connection(f)
        }
        eddy.state.first { it.phase == Phase.Main && it.connected && !it.reading }
        advanceUntilIdle()
        return Rig(eddy, fake!!)
    }

    private suspend fun Rig.await(what: (UiState) -> Boolean): UiState = eddy.state.first(what)

    private fun FakeEds.sent(cmd: Int) = received.filter { it.cmd == cmd }.map { it.payload.joinToString("") { b -> "%02x".format(b) } }

    @Test
    fun connectReadsEverythingRemembersTheDeviceAndBacksUp() = runTest {
        val rig = connect()
        val st = rig.eddy.state.value
        assertEquals(12, st.totalGears)
        assertEquals(st.gears, st.baselineGears)
        assertEquals(ADDRESS, store.getString("address"))
        assertEquals(1, st.backups.size)
        assertNotNull(store.getString("lastSeen:$ADDRESS"))
    }

    @Test
    fun aGexMayBeChanged() = runTest {
        val st = connect().eddy.state.value
        assertFalse(st.readOnly)
        assertTrue(st.canWrite)
    }

    @Test
    fun anotherModelIsReadOnlyAndNothingIsWritten() = runTest {
        val rig = connect(name = "EDS TX") { modelName = "EDS TX"; frontGears = 2 }
        val st = rig.eddy.state.value
        assertTrue(st.readOnly)
        assertFalse(st.canWrite)
        assertFalse(st.canChange)
        assertTrue(st.canRead)
        assertNotNull(st.modelCheck?.reason)
        assertEquals(12, st.gears.size) // still reads everything
        assertEquals(1, st.backups.size)

        rig.eddy.tuning.nudge(3, 5)
        rig.eddy.tuning.shift(up = true)
        rig.eddy.settings.setRacing(true)
        rig.eddy.refresh()
        advanceUntilIdle()
        val writes = rig.fake.received.map { it.cmd }.filter { it !in Commands.READ_ONLY }
        assertEquals(emptyList(), writes)
        assertTrue(rig.eddy.state.value.readOnly)
    }

    @Test
    fun aGexNameInBluetoothAloneDoesNotUnlockWrites() = runTest {
        val rig = connect(name = "EDS GeX") { modelName = "EDS OX2.0" }
        assertTrue(rig.eddy.state.value.readOnly)
    }

    @Test
    fun nudgesAreWrittenAfterAPauseAndGearOneIsNeverTouched() = runTest {
        val rig = connect()
        val before = rig.fake.positions[2]
        rig.eddy.tuning.nudge(3, 2)
        rig.eddy.tuning.nudge(3, 3)
        advanceTimeBy(300)
        assertTrue(rig.fake.sent(Commands.SET_GEAR_POSITION).isEmpty(), "debounced")
        advanceUntilIdle()
        assertEquals(listOf("03" + "%04x".format(before + 5)), rig.fake.sent(Commands.SET_GEAR_POSITION))
        assertEquals(before + 5, rig.eddy.state.value.gears[3])
        assertEquals(setOf(3), rig.eddy.state.value.changedGears)

        rig.eddy.tuning.nudge(1, 5)
        advanceUntilIdle()
        assertEquals(1, rig.fake.sent(Commands.SET_GEAR_POSITION).size)
    }

    @Test
    fun aChangeToTheCurrentGearShiftsOutAndBackSoTheDerailleurMovesThere() = runTest {
        val rig = connect(startGear = 5)
        val before = rig.fake.positions[4]
        rig.eddy.tuning.nudge(5, 3)
        rig.eddy.tuning.nudge(5, 4)
        advanceUntilIdle()
        assertEquals(1, rig.fake.sent(Commands.SET_GEAR_POSITION).size, "one write per pause")
        assertEquals(listOf("02", "01"), rig.fake.sent(Commands.SHIFT), "out to gear 4 and back in")
        assertEquals(5, rig.fake.currentGear)
        assertEquals(before + 7, rig.fake.standingAt)
        val st = rig.eddy.state.value
        assertNull(st.reseating)
        assertFalse(st.shifting)
        assertNull(st.message, "no warning when it worked")
    }

    @Test
    fun theApplyShiftComesFromTheSideTheDerailleurArrivedFrom() = runTest {
        val rig = connect(startGear = 5)
        rig.fake.shift(-1) // lever: down into gear 4, from the bigger side
        rig.await { it.currentGear == 4 }
        rig.eddy.tuning.nudge(4, -2)
        advanceUntilIdle()
        assertEquals(listOf("01", "02"), rig.fake.sent(Commands.SHIFT), "out to gear 5 and back down")
        assertEquals(rig.fake.positions[3], rig.fake.standingAt)

        // the top gear can only be left one way
        val top = connect(startGear = 12)
        top.eddy.tuning.nudge(12, -1)
        advanceUntilIdle()
        assertEquals(listOf("02", "01"), top.fake.sent(Commands.SHIFT))
        assertEquals(12, top.fake.currentGear)
    }

    @Test
    fun aChangeToAnotherGearWaitsForTheNextShift() = runTest {
        val rig = connect(startGear = 5)
        rig.eddy.tuning.nudge(7, 5)
        advanceUntilIdle()
        assertTrue(rig.fake.sent(Commands.SHIFT).isEmpty())
        assertEquals(rig.fake.positions[4], rig.fake.standingAt)
    }

    @Test
    fun aSavedProfileCanBeOverwrittenWithTheBikeAndUndone() = runTest {
        val rig = connect(startGear = 5)
        val original = rig.eddy.state.value.positions
        rig.eddy.cassettes.save(app.eddy.protocol.CassetteProfile("p1", "Race wheel", original))
        rig.eddy.tuning.nudge(7, 5)
        advanceUntilIdle()
        val tuned = rig.eddy.state.value.positions
        assertTrue(tuned != original)

        rig.eddy.cassettes.updateFromBike(rig.eddy.state.value.cassettes.single())
        val st = rig.eddy.state.value
        assertEquals(tuned, st.cassettes.single().positions)
        assertEquals("Race wheel", st.cassettes.single().name)
        val undo = assertNotNull(st.message?.action)
        undo()
        assertEquals(original, rig.eddy.state.value.cassettes.single().positions)
        advanceUntilIdle()
    }

    @Test
    fun trimTakesTheNewPositionFromThePositionReport() = runTest {
        val rig = connect(startGear = 4)
        val before = rig.fake.positions[3]
        rig.eddy.tuning.trim(up = true)
        val st = rig.await { it.lastTrim != null && !it.trimming }
        val t = st.lastTrim!!
        assertTrue(t.reported)
        assertEquals(before, t.before)
        assertEquals(before + rig.fake.trimStep, t.after)
        assertEquals(t.after, st.gears[4])
        assertEquals(1, st.positionReports.size)
        assertEquals(listOf("03"), rig.fake.sent(Commands.CALIBRATION_STEP))
    }

    @Test
    fun trimIsRefusedInGearOne() = runTest {
        val rig = connect(startGear = 1)
        rig.eddy.tuning.trim(up = true)
        advanceUntilIdle()
        assertTrue(rig.fake.sent(Commands.CALIBRATION_STEP).isEmpty())
        assertNotNull(rig.eddy.state.value.message)
    }

    @Test
    fun sweepShiftsIntoEachStopAndSummarisesChanges() = runTest {
        val rig = connect(startGear = 5)
        val gear2 = rig.fake.positions[1]
        rig.eddy.sweep.start()
        rig.await { it.sweep?.moving == false && it.sweep.sweep.current?.gear == 2 }
        assertEquals(2, rig.fake.currentGear) // shifted down to 1, then up into 2

        rig.eddy.sweep.heard(towardBigger = false) // "ticks": 10 toward the smaller sprocket
        advanceUntilIdle()
        assertEquals(gear2 - 10, rig.fake.positions[1])
        assertEquals(gear2 - 10, rig.fake.standingAt, "shifted out and back in, from the smaller side again")
        assertEquals(2, rig.fake.currentGear)

        rig.eddy.sweep.quiet()
        rig.await { it.sweep?.moving == false && it.sweep.sweep.current?.gear == 3 }
        assertEquals(3, rig.fake.currentGear)
        assertTrue(2 in rig.eddy.state.value.quietGears)

        rig.eddy.sweep.stop()
        val sw = rig.eddy.state.value.sweep!!
        assertTrue(sw.sweep.finished)
        assertEquals(mapOf(2 to (gear2 to gear2 - 10)), sw.changes(rig.eddy.state.value.gears))

        rig.eddy.sweep.undo()
        advanceUntilIdle()
        assertEquals(gear2, rig.fake.positions[1])
        assertNull(rig.eddy.state.value.sweep)
    }

    @Test
    fun automaticShiftCheckPassesOnAHealthyDerailleur() = runTest {
        val rig = connect(startGear = 3)
        rig.eddy.calibration.begin()
        advanceUntilIdle()
        rig.eddy.calibration.startShiftCheck()
        val check = rig.await { it.shiftCheck?.finished == true }.shiftCheck!!
        advanceUntilIdle()
        assertTrue(check.passed, check.failure)
        assertEquals(1, rig.fake.currentGear)
        assertFalse(rig.eddy.state.value.shifting)
    }

    @Test
    fun calibrationStepsOnlyInGearOneAndStepBack() = runTest {
        val rig = connect(startGear = 1)
        rig.eddy.calibration.begin()
        advanceUntilIdle()
        repeat(3) {
            rig.eddy.calibration.startHold(true)
            rig.eddy.calibration.stopHold()
            advanceUntilIdle()
        }
        assertEquals(3, rig.eddy.state.value.calibration!!.netSteps)
        assertEquals(3, rig.fake.calibrationOffset)
        rig.eddy.calibration.undoSteps()
        advanceUntilIdle()
        assertEquals(0, rig.eddy.state.value.calibration!!.netSteps)
        assertEquals(0, rig.fake.calibrationOffset)
        assertEquals(2, rig.eddy.state.value.backups.size) // one on connect, one before the first step
    }

    @Test
    fun standModeKeepsTheDerailleurAwakeAndLetsItSleepAgain() = runTest {
        val rig = connect()
        rig.eddy.stand.enter()
        advanceUntilIdle()
        assertTrue(rig.fake.stayAwake)
        assertTrue(rig.eddy.state.value.stayingAwake)
        assertTrue(store.getBoolean("awakeLeftOn"))

        rig.eddy.stand.leave()
        rig.eddy.stand.enter() // Tune → calibration: no flapping
        advanceUntilIdle()
        assertEquals(listOf("01"), rig.fake.sent(Commands.KEEP_AWAKE))

        rig.eddy.stand.leave()
        advanceUntilIdle()
        assertEquals(listOf("01", "00"), rig.fake.sent(Commands.KEEP_AWAKE))
        assertFalse(store.getBoolean("awakeLeftOn"))
    }

    @Test
    fun changesMadeElsewhereAreNoticedAndCanBePutBack() = runTest {
        // session 1: tune gear 3
        val first = connect()
        val original = first.fake.positions[2]
        first.eddy.tuning.nudge(3, 7)
        advanceUntilIdle()
        first.eddy.disconnect()
        advanceUntilIdle()

        // session 2: the derailleur has its old table again, as if another app had reset it
        val second = connect()
        val oc = second.eddy.state.value.outsideChanges
        assertNotNull(oc)
        assertEquals(listOf<SetupChange>(SetupChange.Gear(3, original + 7, original)), oc.changes)

        second.eddy.setupWatch.putBack()
        advanceUntilIdle()
        assertEquals(original + 7, second.fake.positions[2])
        assertNull(second.eddy.state.value.outsideChanges)
    }

    @Test
    fun predictionIsAppliedOnlyToTheChosenGears() = runTest {
        val rig = connect()
        // a shift-and-stretch pattern on gears 3, 7 and 11
        for ((g, d) in mapOf(3 to 4, 7 to 9, 11 to 16)) rig.eddy.tuning.nudge(g, d)
        advanceUntilIdle()
        val p = rig.eddy.state.value.prediction
        assertTrue(p.ok, p.problem)
        val before4 = rig.fake.positions[3]
        rig.eddy.tuning.applyPrediction(setOf(4))
        advanceUntilIdle()
        assertEquals(p.proposals.single { it.gear == 4 }.to, rig.fake.positions[3])
        assertTrue(rig.fake.positions[3] != before4)
        assertEquals(setOf(4), rig.eddy.state.value.predictedGears)
        assertEquals(setOf(3, 7, 11), rig.eddy.state.value.tunedGears) // predicted gears don't teach the prediction
    }

    private companion object {
        const val ADDRESS = "00:11:22:33:44:55"
    }
}
