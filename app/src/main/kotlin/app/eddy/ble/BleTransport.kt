package app.eddy.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import app.eddy.protocol.EdsException
import app.eddy.protocol.Transport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

object GattIds {
    /** (service, notify, write) in the order the vendor app tries them. The GeX only has the last. */
    val SERVICE_SETS: List<Triple<UUID, UUID, UUID>> = listOf(
        Triple(
            UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cb7"),
            UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cb8"),
            UUID.fromString("0783b03e-8535-b5a0-7140-a304d2495cba"),
        ),
        Triple(
            UUID.fromString("6e400001-e6ac-a7e7-b1b3-e699bae8d000"),
            UUID.fromString("6e400003-e6ac-a7e7-b1b3-e699bae8d000"),
            UUID.fromString("6e400002-e6ac-a7e7-b1b3-e699bae8d000"),
        ),
        Triple(
            UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e"),
            UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e"),
            UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e"),
        ),
    )
    val KNOWN_SERVICES: Set<UUID> = SERVICE_SETS.map { it.first }.toSet()
    val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
}

class BleException(message: String, val gattStatus: Int? = null) : EdsException(message)

/**
 * One GATT connection to an EDS, exposed as a byte [Transport].
 *
 * Android allows one outstanding GATT operation at a time, so every operation goes through
 * [gattMutex] and waits for its callback. No bonding, default MTU (every frame is ≤ 20 bytes).
 */
@SuppressLint("MissingPermission") // the UI requests BLUETOOTH_CONNECT before connecting
class BleTransport private constructor(private val context: Context, private val address: String) : Transport {

    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var receiver: (ByteArray) -> Unit = {}

    private val gattMutex = Mutex()
    @Volatile private var connected = CompletableDeferred<Unit>()
    @Volatile private var servicesDiscovered = CompletableDeferred<Int>()
    @Volatile private var op: CompletableDeferred<Int>? = null

    private val _isConnected = MutableStateFlow(false)
    /** Goes false when the link drops (device asleep, out of range, or closed). */
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                _isConnected.value = true
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                _isConnected.value = false
                val err = BleException("disconnected (GATT status $status)", status)
                connected.completeExceptionally(err)
                servicesDiscovered.completeExceptionally(err)
                op?.completeExceptionally(err)
                g.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            servicesDiscovered.complete(status)
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            op?.complete(status)
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            op?.complete(status)
        }

        // API 33+. On older versions the deprecated overload below is called instead.
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            receiver(value.copyOf())
        }

        @Deprecated("Pre-API-33 callback")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                c.value?.let { receiver(it.copyOf()) }
            }
        }
    }

    /** Like withTimeout, but fails with a [BleException] instead of a cancellation. */
    private suspend fun <T> awaitOrFail(ms: Long, message: String, block: suspend () -> T): T =
        withTimeoutOrNull(ms) { block() } ?: throw BleException(message)

    override fun setReceiver(receiver: (ByteArray) -> Unit) {
        this.receiver = receiver
    }

    private suspend fun open() {
        val adapter = context.getSystemService(BluetoothManager::class.java).adapter
            ?: throw BleException("This phone has no Bluetooth")
        val device = adapter.getRemoteDevice(address)
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw BleException("connectGatt failed")
        gatt = g
        try {
            awaitOrFail(15_000, "The bike did not accept the connection. Spin the crank to wake it.") { connected.await() }
            if (!g.discoverServices()) throw BleException("service discovery could not start")
            val status = awaitOrFail(10_000, "service discovery timed out") { servicesDiscovered.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) throw BleException("service discovery failed (status $status)")

            val set = GattIds.SERVICE_SETS.firstOrNull { g.getService(it.first) != null }
                ?: throw BleException("This device has none of the EDS services")
            val service = g.getService(set.first)
            val notify = service.getCharacteristic(set.second) ?: throw BleException("notify characteristic missing")
            writeChar = service.getCharacteristic(set.third) ?: throw BleException("write characteristic missing")
            enableNotifications(g, notify)
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    private suspend fun gattOp(name: String, start: () -> Boolean) = gattMutex.withLock {
        val pending = CompletableDeferred<Int>()
        op = pending
        try {
            if (!start()) throw BleException("$name could not start")
            val status = awaitOrFail(5_000, "$name timed out") { pending.await() }
            if (status != BluetoothGatt.GATT_SUCCESS) throw BleException("$name failed (GATT status $status)")
        } finally {
            op = null
        }
    }

    private suspend fun enableNotifications(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
        if (!g.setCharacteristicNotification(c, true)) throw BleException("could not enable notifications")
        val cccd = c.getDescriptor(GattIds.CCCD) ?: throw BleException("notify descriptor missing")
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        gattOp("enable notifications") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeDescriptor(cccd, value) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                g.writeDescriptor(cccd)
            }
        }
    }

    override suspend fun write(data: ByteArray) {
        val g = gatt ?: throw BleException("not connected")
        val c = writeChar ?: throw BleException("not connected")
        gattOp("write") {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                g.writeCharacteristic(c, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                @Suppress("DEPRECATION")
                c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                @Suppress("DEPRECATION")
                c.value = data
                @Suppress("DEPRECATION")
                g.writeCharacteristic(c)
            }
        }
    }

    fun close() {
        _isConnected.value = false
        gatt?.let {
            runCatching { it.disconnect() }
            runCatching { it.close() }
        }
        gatt = null
        writeChar = null
    }

    companion object {
        /** Connect, discover the EDS service and enable notifications. */
        suspend fun connect(context: Context, address: String): BleTransport {
            try {
                return BleTransport(context.applicationContext, address).also { it.open() }
            } catch (e: BleException) {
                // Status 133 (GATT_ERROR) on the first attempt is common on Android; one retry usually works.
                if (e.gattStatus != GATT_ERROR) throw e
            }
            delay(600)
            return BleTransport(context.applicationContext, address).also { it.open() }
        }

        private const val GATT_ERROR = 133
    }
}
