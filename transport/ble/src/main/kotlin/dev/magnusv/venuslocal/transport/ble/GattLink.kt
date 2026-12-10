package dev.magnusv.venuslocal.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import dev.magnusv.venuslocal.core.device.link.BleLink
import dev.magnusv.venuslocal.core.device.link.GattProfile
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.UUID

/**
 * One GATT connection. Android allows a single outstanding GATT operation per connection, so every
 * operation goes through [op], which holds a lock until the matching callback arrives.
 */
@SuppressLint("MissingPermission") // Created only by AndroidBleConnector after its permission check.
internal class GattLink private constructor() : BleLink {
    private lateinit var gatt: BluetoothGatt
    private lateinit var writeChar: BluetoothGattCharacteristic

    private val opLock = Mutex()
    private enum class Callback { Services, Mtu, Descriptor, Write }
    private class Pending(val callback: Callback, val done: CompletableDeferred<Int> = CompletableDeferred())
    @Volatile private var pending: Pending? = null
    private val connectResult = CompletableDeferred<Int>()

    @Volatile
    override var mtu: Int = BleLink.DEFAULT_MTU
        private set

    private val _connected = MutableStateFlow(false)
    override val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val notifications = Channel<ByteArray>(Channel.UNLIMITED)
    override val incoming: Flow<ByteArray> = notifications.receiveAsFlow()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            val up = status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED
            _connected.value = up
            if (!connectResult.isCompleted) connectResult.complete(if (up) BluetoothGatt.GATT_SUCCESS else status.or(FAILED))
            if (!up) {
                pending?.done?.complete(FAILED)
                notifications.close()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = finish(Callback.Services, status)
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(TAG, "MTU $mtu (status $status)")
            if (status == BluetoothGatt.GATT_SUCCESS) this@GattLink.mtu = mtu
            finish(Callback.Mtu, status)
        }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            Log.d(TAG, "Descriptor ${d.uuid} written (status $status)")
            finish(Callback.Descriptor, status)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = finish(Callback.Write, status)

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            Log.v(TAG, "Notify ${c.uuid}: ${value.size} B")
            notifications.trySend(value)
        }

        @Deprecated("Pre-Android 13 callback")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) notifications.trySend(c.value ?: return)
        }
    }

    private fun finish(callback: Callback, status: Int) {
        // Some stacks deliver a second, late onMtuChanged; it must not complete an unrelated op.
        pending?.takeIf { it.callback == callback }?.done?.complete(status)
    }

    /** Runs one GATT operation and waits for its callback. [start] returns false if Android refused it. */
    private suspend fun op(
        name: String,
        callback: Callback,
        timeoutMillis: Long = OP_TIMEOUT_MILLIS,
        start: () -> Boolean,
    ) = opLock.withLock {
        val op = Pending(callback)
        pending = op
        try {
            if (!start()) throw LinkException(LinkProblem.ConnectionFailed, "$name was rejected")
            val status = runCatching { withTimeout(timeoutMillis) { op.done.await() } }
                .getOrElse { throw LinkException(LinkProblem.ConnectionFailed, "$name timed out", it) }
            if (status != BluetoothGatt.GATT_SUCCESS) throw LinkException(LinkProblem.ConnectionFailed, "$name failed ($status)")
        } finally {
            pending = null
        }
    }

    override suspend fun write(bytes: ByteArray, withResponse: Boolean) {
        if (!_connected.value) throw LinkException(LinkProblem.ConnectionFailed, "Not connected")
        // Honour what the characteristic supports: many peripherals only accept write-without-response.
        val acknowledged = withResponse && writeChar.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
        val type = if (acknowledged) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        op("write", Callback.Write) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeCharacteristic(writeChar, bytes, type) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                writeChar.writeType = type
                @Suppress("DEPRECATION")
                writeChar.value = bytes
                @Suppress("DEPRECATION")
                gatt.writeCharacteristic(writeChar)
            }
        }
    }

    override fun setFastLink(fast: Boolean) {
        if (!_connected.value) return
        val priority = if (fast) BluetoothGatt.CONNECTION_PRIORITY_HIGH else BluetoothGatt.CONNECTION_PRIORITY_BALANCED
        runCatching { gatt.requestConnectionPriority(priority) }
    }

    override fun close() {
        _connected.value = false
        notifications.close()
        runCatching { gatt.disconnect() }
        runCatching { gatt.close() }
    }

    private suspend fun setUp(context: Context, device: BluetoothDevice, profile: GattProfile) {
        gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw LinkException(LinkProblem.ConnectionFailed, "connectGatt returned null")
        val status = runCatching { withTimeout(CONNECT_TIMEOUT_MILLIS) { connectResult.await() } }
            .getOrElse { throw LinkException(LinkProblem.NotFound, "Battery didn't answer", it) }
        if (status != BluetoothGatt.GATT_SUCCESS) throw LinkException(LinkProblem.ConnectionFailed, "Connect failed ($status)")

        // Marstek units drop the link if GATT work starts right after link-up (docs/ble-protocol.md §1.6).
        delay(POST_CONNECT_SETTLE_MILLIS)
        op("discover services", Callback.Services, DISCOVERY_TIMEOUT_MILLIS) { gatt.discoverServices() }
        runCatching { op("request MTU", Callback.Mtu) { gatt.requestMtu(profile.preferredMtu) } } // optional; reassembly copes

        gatt.services.forEach { svc ->
            Log.d(TAG, "Service ${svc.uuid}: " + svc.characteristics.joinToString { "${it.uuid} props=0x%x".format(it.properties) })
        }
        val service = gatt.getService(UUID.fromString(profile.service))
            ?: throw LinkException(LinkProblem.ConnectionFailed, "Service ${profile.service} missing")
        writeChar = service.getCharacteristic(UUID.fromString(profile.writeCharacteristic))
            ?: throw LinkException(LinkProblem.ConnectionFailed, "Write characteristic missing")
        val primary = service.getCharacteristic(UUID.fromString(profile.notifyCharacteristic))
            ?: throw LinkException(LinkProblem.ConnectionFailed, "Notify characteristic missing")
        // Subscribe to the profile's notify characteristic first, then any other notifying one in the
        // service: some firmware answers on a different characteristic than documented.
        val notifying = listOf(primary) + service.characteristics.filter {
            it.uuid != primary.uuid && it.properties and NOTIFY_OR_INDICATE != 0
        }
        notifying.forEach { subscribe(it) }
    }

    private suspend fun subscribe(characteristic: BluetoothGattCharacteristic) {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            throw LinkException(LinkProblem.ConnectionFailed, "Notifications refused")
        }
        val cccd = characteristic.getDescriptor(CCCD) ?: return
        val value = if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        }
        op("subscribe ${characteristic.uuid}", Callback.Descriptor) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(cccd, value) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                cccd.value = value
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(cccd)
            }
        }
    }

    companion object {
        private const val TAG = "VenusBle"
        private const val NOTIFY_OR_INDICATE =
            BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
        private val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        private const val FAILED = 0x10000
        private const val OP_TIMEOUT_MILLIS = 5_000L
        private const val DISCOVERY_TIMEOUT_MILLIS = 8_000L
        private const val CONNECT_TIMEOUT_MILLIS = 12_000L
        private const val POST_CONNECT_SETTLE_MILLIS = 1_000L

        suspend fun open(context: Context, device: BluetoothDevice, profile: GattProfile): GattLink {
            val link = GattLink()
            try {
                link.setUp(context, device, profile)
                return link
            } catch (e: Throwable) {
                link.close()
                throw e
            }
        }
    }
}
