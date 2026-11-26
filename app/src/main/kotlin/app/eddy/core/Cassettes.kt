package app.eddy.core

import app.eddy.protocol.CassetteLibrary
import app.eddy.protocol.CassetteProfile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** The rider's cassette profiles (stored on the phone) and switching the bike to one. */
class Cassettes internal constructor(private val core: Core, private val file: File) {

    internal fun load(): List<CassetteProfile> =
        runCatching { CassetteLibrary.fromJson(file.readText()).profiles }.getOrDefault(emptyList())

    private fun store(list: List<CassetteProfile>) {
        val sorted = list.sortedByDescending { it.createdAt }
        core.state.update { it.copy(cassettes = sorted) }
        core.scope.launch(core.io) {
            runCatching {
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(CassetteLibrary(profiles = sorted).toJson())
                tmp.renameTo(file)
            }.onFailure { core.toast("Couldn't save profiles: ${it.message}") }
        }
    }

    fun newId(): String = java.util.UUID.randomUUID().toString()

    /** Add a profile, or replace the saved one with the same id (with Undo). */
    fun save(profile: CassetteProfile) {
        val before = core.now.cassettes
        val stamped = if (profile.createdAt == 0L) profile.copy(createdAt = System.currentTimeMillis()) else profile
        val replaced = before.firstOrNull { it.id == stamped.id }
        store(before.filter { it.id != stamped.id } + stamped)
        if (replaced == null || replaced.positions == stamped.positions) {
            core.toast("Saved “${stamped.name}”")
        } else {
            core.toast("Updated “${stamped.name}”", "Undo") { store(before) }
        }
    }

    /** Overwrite a saved profile's positions with what's on the bike now (name and id stay). */
    fun updateFromBike(profile: CassetteProfile) {
        val positions = core.now.positions
        if (positions.size < 2) return
        save(profile.copy(positions = positions))
    }

    fun delete(profile: CassetteProfile) {
        val before = core.now.cassettes
        store(before.filter { it.id != profile.id })
        core.toast("Deleted “${profile.name}”", "Undo") { store(before) }
    }

    /**
     * Put a cassette profile on the bike: speeds (if different) and every gear position.
     * The current setup is backed up first, and the change can be undone from the snackbar.
     */
    fun apply(profile: CassetteProfile, undoable: Boolean = true) {
        val st = core.now
        val total = st.totalGears ?: return
        val previous = st.positions
        core.gearJobs.values.forEach { it.cancel() }
        core.launch { s ->
            core.runWrite("Changing cassette…") {
                core.backupNow(s)
                s.writer.applyCassette(profile.positions, total, st.currentGear, st.knownTravel, st.gears[1]) { step ->
                    core.state.update { it.copy(writing = step) }
                }
                core.state.update { it.copy(writing = "Reading the new setup") }
                core.readEverything(s, firstRead = false, newBaseline = true)
                val text = if (profile.id == UNDO_ID) "Undone: back to ${profile.speeds} speeds" else "Now ${profile.speeds} speeds: ${profile.name}"
                if (undoable && previous.isNotEmpty() && previous != profile.positions) {
                    core.toast(text, "Undo") { apply(CassetteProfile(UNDO_ID, "your previous setup", previous), undoable = false) }
                } else {
                    core.toast(text)
                }
            }
        }
    }

    private companion object {
        const val UNDO_ID = "undo"
    }
}
