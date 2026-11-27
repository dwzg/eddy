package app.eddy.core

import app.eddy.OutsideChanges
import app.eddy.protocol.ButtonMap
import app.eddy.protocol.InvalidSettingException
import app.eddy.protocol.KnownSetup
import java.util.Locale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Notice changes made outside Eddy (roadmap item 7). Eddy keeps a per-derailleur record of
 * what it last saw, including its own writes; on connect, any difference was made elsewhere.
 */
class SetupWatch internal constructor(private val core: Core, private val stand: StandMode) {

    private fun load(key: String): KnownSetup? = core.store.getString(recordKey(key))?.let(KnownSetup::fromJson)

    private fun store(key: String, setup: KnownSetup) = core.store.putString(recordKey(key), setup.toJson())

    /**
     * After the first read: compare with the record, then keep the record current for the rest of
     * the session (Eddy's own writes included).
     */
    internal fun startWatching(s: Session) {
        check(s.storeKey)
        s.scope.launch {
            core.state.map { it.knownSetup }.filterNotNull().distinctUntilChanged { a, b -> a.sameAs(b) }.collect { setup ->
                store(s.storeKey, setup.copy(at = System.currentTimeMillis()))
            }
        }
    }

    /** Compare the bike with what Eddy saw last time, before the record is updated. */
    private fun check(key: String) {
        val previous = load(key) ?: return
        val now = core.now.knownSetup ?: return
        val changes = KnownSetup.diff(previous, now)
        core.state.update { it.copy(outsideChanges = changes.takeIf { c -> c.isNotEmpty() }?.let { c -> OutsideChanges(previous, c) }) }
    }

    fun dismiss() = core.state.update { it.copy(outsideChanges = null) }

    /** "Put it back": restore what Eddy saw last time, with Undo. */
    fun putBack() {
        val target = core.now.outsideChanges?.previous ?: return
        val now = core.now.knownSetup ?: return
        core.state.update { it.copy(outsideChanges = null) }
        val date = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US).format(Instant.ofEpochMilli(target.at).atZone(ZoneId.systemDefault()))
        apply(target, "Put back as it was on $date", undoTo = now)
    }

    /**
     * Write whatever differs between the bike and [target], one setting after the other:
     * the speed count and positions (gear 1 stays: only calibration moves it), the buttons,
     * the riding mode. Then read everything back.
     */
    private fun apply(target: KnownSetup, done: String, undoTo: KnownSetup?) {
        if (!core.now.canWrite) return
        core.gearJobs.values.forEach { it.cancel() }
        core.launch { s ->
            core.runWrite("Putting it back…") {
                val st = core.now
                val total = st.totalGears ?: return@runWrite
                val notDone = mutableListOf<String>()
                core.backupNow(s)
                val speedsChanged = target.gears.size != total
                if (speedsChanged) {
                    val positions = target.gears.toSortedMap().values.toMutableList()
                    st.gears[1]?.let { positions[0] = it }
                    s.writer.applyCassette(positions, total, st.currentGear, st.knownTravel, st.gears[1]) { step -> core.state.update { it.copy(writing = step) } }
                } else {
                    val changes = target.gears.filter { (g, v) -> g != 1 && st.gears[g] != v }
                    if (changes.isNotEmpty()) {
                        s.writer.setGearTable(changes, total) { n, of -> core.state.update { it.copy(writing = "Putting back gear $n of $of") } }
                    }
                }
                val map = ButtonMap.fromKeySwitch(target.buttons)
                if (map != null && map != st.buttons) s.writer.setButtons(map)
                val racing = target.racing
                if (racing != null && racing != st.racing) {
                    try {
                        s.writer.setMode(racing, st.batteryPercent)
                        stand.modeWritten()
                    } catch (e: InvalidSettingException) {
                        notDone += e.message ?: "riding mode"
                    }
                }
                core.readEverything(s, firstRead = false, newBaseline = speedsChanged)
                stand.apply()
                val text = if (notDone.isEmpty()) done else "$done, except: ${notDone.joinToString()}"
                if (undoTo != null) core.toast(text, "Undo") { apply(undoTo, "Undone", undoTo = null) } else core.toast(text)
            }
        }
    }

    private fun recordKey(key: String) = "lastSeen:$key"
}
