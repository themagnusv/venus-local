package dev.magnusv.venuslocal.transport.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import dev.magnusv.venuslocal.core.device.link.BleAdvertisement
import dev.magnusv.venuslocal.core.device.link.BleConnector
import dev.magnusv.venuslocal.core.device.link.BleLink
import dev.magnusv.venuslocal.core.device.link.GattProfile
import dev.magnusv.venuslocal.core.device.link.LinkException
import dev.magnusv.venuslocal.core.device.link.LinkProblem
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Android implementation of the Bluetooth LE port. All permission and radio checks happen here and
 * surface as [LinkException], so drivers never see Android types or SecurityExceptions.
 */
@SuppressLint("MissingPermission") // Every entry point calls ensureUsable() first.
class AndroidBleConnector(context: Context) : BleConnector {
    private val context = context.applicationContext
    private val manager = context.getSystemService(BluetoothManager::class.java)

    override suspend fun connect(address: String, profile: GattProfile): BleLink {
        ensureUsable()
        // A device the stack hasn't seen recently often refuses a direct connect; a short targeted
        // scan refreshes the cache. Its result isn't needed beyond that.
        withTimeoutOrNull(WARMUP_SCAN_MILLIS) { scanResults(ScanFilter.Builder().setDeviceAddress(address).build()).firstOrNull() }

        var lastError: LinkException? = null
        repeat(CONNECT_ATTEMPTS) { attempt ->
            try {
                return GattLink.open(context, manager.adapter.getRemoteDevice(address), profile)
            } catch (e: LinkException) {
                lastError = e
                delay(RETRY_BACKOFF_MILLIS * (attempt + 1))
            }
        }
        throw lastError ?: LinkException(LinkProblem.ConnectionFailed)
    }

    override fun scan(namePrefixes: List<String>): Flow<BleAdvertisement> = callbackFlow {
        ensureUsable()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: result.device.name ?: return
                if (namePrefixes.any { name.startsWith(it) }) {
                    trySend(BleAdvertisement(result.device.address, name, result.rssi))
                }
            }

            override fun onScanFailed(errorCode: Int) {
                close(LinkException(LinkProblem.ConnectionFailed, "Scan failed ($errorCode)"))
            }
        }
        val scanner = manager.adapter.bluetoothLeScanner ?: throw LinkException(LinkProblem.RadioOff)
        scanner.startScan(null, SETTINGS, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    private fun scanResults(filter: ScanFilter): Flow<ScanResult> = callbackFlow {
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result)
            }
        }
        val scanner = manager.adapter.bluetoothLeScanner
        if (scanner == null) {
            close()
            return@callbackFlow
        }
        scanner.startScan(listOf(filter), SETTINGS, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    private fun ensureUsable() {
        if (!BlePermissions.granted(context)) throw LinkException(LinkProblem.PermissionMissing)
        val adapter = manager?.adapter ?: throw LinkException(LinkProblem.RadioOff, "No Bluetooth hardware")
        if (!adapter.isEnabled) throw LinkException(LinkProblem.RadioOff)
    }

    private companion object {
        val SETTINGS: ScanSettings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        const val WARMUP_SCAN_MILLIS = 4_000L
        const val CONNECT_ATTEMPTS = 3
        const val RETRY_BACKOFF_MILLIS = 1_000L
    }
}
