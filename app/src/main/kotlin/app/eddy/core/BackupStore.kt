package app.eddy.core

import app.eddy.BackupInfo
import app.eddy.protocol.Snapshot
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** JSON snapshots in app storage: one per real connection, and before every bigger change. */
class BackupStore(private val dir: File, private val io: CoroutineDispatcher) {
    private val folder: File get() = dir.apply { mkdirs() }

    suspend fun save(snap: Snapshot) = withContext(io) {
        // millisecond stamps sort like the old second ones; a counter keeps two quick backups apart
        val base = "${stamp(millis = true)}_${safeName(snap.deviceName)}"
        var file = File(folder, "$base.json")
        var n = 2
        while (file.exists()) file = File(folder, "${base}_${n++}.json")
        file.writeText(snap.toJson())
    }

    /** The newest backups first, at most [MAX_LISTED]. Unreadable files are skipped. */
    suspend fun list(): List<BackupInfo> = withContext(io) {
        folder.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .sortedByDescending { it.name }
            .take(MAX_LISTED)
            .mapNotNull { f ->
                runCatching {
                    val snap = Snapshot.fromJson(f.readText())
                    val at = Instant.parse(snap.takenAt).atZone(ZoneId.systemDefault())
                    val gears = snap.gearTable.ifEmpty { snap.config?.parsed?.gearPositions.orEmpty() }
                    BackupInfo(
                        file = f.name,
                        label = at.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)),
                        summary = if (gears.isEmpty()) "no gear table" else "${gears.size} gears · ${gears.values.first()}…${gears.values.last()}",
                        gears = gears,
                    )
                }.getOrNull()
            }
    }

    companion object {
        const val MAX_LISTED = 30

        fun stamp(millis: Boolean = false): String =
            LocalDateTime.now().format(DateTimeFormatter.ofPattern(if (millis) "yyyyMMdd-HHmmss-SSS" else "yyyyMMdd-HHmmss", Locale.US))
        fun safeName(name: String?): String = (name ?: "eds").replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_')
        fun exportName(deviceName: String?): String = "eddy_${stamp()}_${safeName(deviceName)}.json"
    }
}
