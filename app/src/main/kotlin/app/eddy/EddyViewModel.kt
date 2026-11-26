package app.eddy

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.eddy.ble.BleScanner
import app.eddy.ble.BleTransport
import app.eddy.ble.ScanHit
import app.eddy.core.BackupStore
import app.eddy.core.Connection
import app.eddy.core.Eddy
import app.eddy.core.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/**
 * The Android side of Eddy: Bluetooth scanning and connecting, preferences, file export.
 * Everything else lives in [Eddy] and its feature objects, which the screens call directly
 * (`vm.tuning.nudge(…)`, `vm.sweep.start()`, …).
 */
class EddyViewModel(app: Application) : AndroidViewModel(app) {
    private val scanner = BleScanner(app)
    private val eddy = Eddy(viewModelScope, PrefsStore(app.getSharedPreferences("eddy", Context.MODE_PRIVATE)), app.filesDir)

    val state: StateFlow<UiState> = eddy.state
    val stand get() = eddy.stand
    val tuning get() = eddy.tuning
    val settings get() = eddy.settings
    val calibration get() = eddy.calibration
    val sweep get() = eddy.sweep
    val cassettes get() = eddy.cassettes
    val setupWatch get() = eddy.setupWatch

    val bluetoothEnabled: Boolean get() = scanner.isEnabled

    private var scanJob: Job? = null
    private var lastTarget: ScanHit? = null

    // ---- scanning --------------------------------------------------------------------

    fun startScan() {
        scanJob?.cancel()
        eddy.update { it.copy(scanning = true, hits = emptyList()) }
        scanJob = viewModelScope.launch {
            try {
                withTimeoutOrNull(SCAN_MS) {
                    scanner.scan().collect { hit -> eddy.update { it.copy(hits = merge(it.hits, hit)) } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eddy.update { it.copy(error = e.message) }
            } finally {
                eddy.update { it.copy(scanning = false) }
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    private fun merge(hits: List<ScanHit>, hit: ScanHit): List<ScanHit> =
        (hits.filter { it.address != hit.address } + hit)
            .sortedWith(compareByDescending<ScanHit> { it.likelyEds }.thenByDescending { it.rssi })

    // ---- connecting ------------------------------------------------------------------

    fun connect(hit: ScanHit) {
        stopScan()
        lastTarget = hit
        eddy.connect(hit.name ?: "EDS", hit.address, demo = false) {
            val transport = BleTransport.connect(getApplication(), hit.address)
            Connection(transport, lost = { transport.isConnected.first { !it } }, close = transport::close)
        }
    }

    fun connectDemo() {
        stopScan()
        lastTarget = null
        eddy.connectDemo()
    }

    fun reconnect() {
        val target = lastTarget
        if (target != null) connect(target) else connectDemo()
    }

    fun disconnect() = eddy.disconnect()
    fun refresh() = eddy.refresh()
    fun forgetKnownDevice() = eddy.forgetKnownDevice()
    fun consumeMessage(id: Long) = eddy.consumeMessage(id)
    fun clearError() = eddy.clearError()

    // ---- export ------------------------------------------------------------------------

    fun suggestedExportName(): String = BackupStore.exportName(state.value.deviceName)

    /** Write what the derailleur holds now, including changes made this session, to [uri]. */
    fun export(uri: Uri) {
        val st = state.value
        val snap = st.snapshot ?: return
        val current = snap.copy(takenAt = Instant.now().toString(), gearTable = st.gears)
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(current.toJson().toByteArray()) }
                }.isSuccess
            }
            eddy.update { it.copy(message = UiMessage(if (ok) "Setup exported" else "Export failed")) }
        }
    }

    private companion object {
        const val SCAN_MS = 20_000L
    }
}

/** [KeyValueStore] on SharedPreferences. */
private class PrefsStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String) = prefs.edit().putString(key, value).apply()
    override fun getBoolean(key: String): Boolean = prefs.getBoolean(key, false)
    override fun putBoolean(key: String, value: Boolean) = prefs.edit().putBoolean(key, value).apply()
    override fun remove(vararg keys: String) = prefs.edit().apply { keys.forEach { remove(it) } }.apply()
}
