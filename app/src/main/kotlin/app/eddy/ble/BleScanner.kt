package app.eddy.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow


private val NAME_HINT = Regex("""eds|wheel ?top|gex""", RegexOption.IGNORE_CASE)

/** Unfiltered BLE scan. The GeX advertises the name "EDS GeX". */
class BleScanner(context: Context) {
    private val adapter = context.getSystemService(BluetoothManager::class.java).adapter

    val isEnabled: Boolean get() = adapter?.isEnabled == true

    @SuppressLint("MissingPermission") // callers request BLUETOOTH_SCAN first
    fun scan(): Flow<ScanHit> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner ?: run {
            close(IllegalStateException("Bluetooth is off"))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name
                val uuids = result.scanRecord?.serviceUuids.orEmpty().map { it.uuid }
                val likely = uuids.any { it in GattIds.KNOWN_SERVICES } || (name != null && NAME_HINT.containsMatchIn(name))
                trySend(ScanHit(result.device.address, name, result.rssi, likely))
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("BLE scan failed (error $errorCode)"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }
}
