package dev.magnusv.venuslocal.feature.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

/** A network the phone can see, as offered in the battery's Wi-Fi picker. */
internal data class NearbyNetwork(val ssid: String, val secured: Boolean, val signal: Int)

/**
 * Lists 2.4 GHz networks around the phone. The battery's radio can't see what the phone can't
 * hear, and vice versa, but standing next to the battery this is a good proxy.
 */
internal class NearbyNetworks(context: Context) {
    private val context = context.applicationContext
    private val wifi = context.getSystemService(WifiManager::class.java)

    /**
     * Android gates Wi-Fi scan results behind location on every version (NEARBY_WIFI_DEVICES alone is
     * rejected by WifiService for scans). The app never reads the location itself.
     */
    val permissions: Array<String> = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Scan results need fine location; approximate alone isn't enough. */
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** Current results immediately, then fresh ones after each scan completes. */
    @SuppressLint("MissingPermission") // Callers check granted() first.
    fun scan(): Flow<List<NearbyNetwork>> = callbackFlow {
        fun emit() = trySend(current())
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { emit() }
        }
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        emit()
        @Suppress("DEPRECATION") // Still the only way to ask for a fresh scan; throttled by the OS.
        wifi.startScan()
        awaitClose { runCatching { context.unregisterReceiver(receiver) } }
    }

    @SuppressLint("MissingPermission")
    private fun current(): List<NearbyNetwork> = runCatching { wifi.scanResults }.getOrDefault(emptyList())
        .filter { it.frequency in 2400..2500 }
        .mapNotNull { r -> ssidOf(r)?.let { NearbyNetwork(it, secured(r), r.level) } }
        .groupBy { it.ssid }
        .map { (_, same) -> same.maxBy { it.signal } }
        .sortedByDescending { it.signal }

    private fun ssidOf(r: ScanResult): String? {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            r.wifiSsid?.toString()?.removeSurrounding("\"")
        } else {
            @Suppress("DEPRECATION") r.SSID
        }
        return name?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }

    private fun secured(r: ScanResult) = listOf("WEP", "WPA", "SAE", "EAP").any { it in r.capabilities }
}
