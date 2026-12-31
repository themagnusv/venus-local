package dev.magnusv.venuslocal

import android.app.Application
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.magnusv.venuslocal.core.data.AndroidLocalNetwork
import dev.magnusv.venuslocal.core.data.AppDeviceDirectory
import dev.magnusv.venuslocal.core.data.HubMqttRelay
import dev.magnusv.venuslocal.core.data.PreferencesDeviceStorage
import dev.magnusv.venuslocal.core.data.PreferencesHubConnection
import dev.magnusv.venuslocal.core.data.PreferencesTestingSwitch
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubException
import dev.magnusv.venuslocal.core.hubapi.useSharedAddress
import dev.magnusv.venuslocal.core.hubapi.HubTraffic
import dev.magnusv.venuslocal.core.hubapi.HubLive
import dev.magnusv.venuslocal.core.device.driver.AppLog
import dev.magnusv.venuslocal.core.hubapi.client
import dev.magnusv.venuslocal.core.device.DeviceDirectory
import dev.magnusv.venuslocal.core.device.driver.ConfigBackupSink
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.DriverRegistry
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.driver.marstek.MarstekVenusDriver
import dev.magnusv.venuslocal.transport.ble.AndroidBleConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Composition root. Supported hardware is the [DriverRegistry] list; add new drivers there. */
class VenusApp : Application() {
    private companion object {
        const val TAG = "VenusLocal"
    }

    lateinit var directory: DeviceDirectory
        private set

    lateinit var hub: HubConnection
        private set

    /** The hub's current numbers per battery, shared by every screen. */
    lateinit var hubLive: HubLive
        private set

    lateinit var network: LocalNetwork
        private set

    /** "Show untested controls", in About. */
    lateinit var testing: PreferencesTestingSwitch
        private set

    override fun onCreate() {
        super.onCreate()
        val foreground = MutableStateFlow(false)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) { foreground.value = true; Log.d(TAG, "foreground") }
            override fun onStop(owner: LifecycleOwner) { foreground.value = false; Log.d(TAG, "background") }
        })

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        HubTraffic.tap = { call ->
            // The live log reads the hub's log every few seconds; listing those reads would drown the rest.
            if (!call.path.startsWith("/api/v1/log")) {
                val sent = call.body?.let { " $it" }.orEmpty()
                AppLog.add("api", "${call.method} ${call.path}$sent -> ${call.outcome} (${call.millis} ms)")
            }
        }
        hub = PreferencesHubConnection(this, scope)
        hubLive = HubLive(hub, scope)
        // With two servers the app belongs on the address they share, or it goes silent with one of them.
        scope.launch {
            combine(foreground, hub.settings) { shown, settings -> settings.takeIf { shown } }.filterNotNull().collectLatest { hub.useSharedAddress() }
        }
        network = AndroidLocalNetwork(this)
        testing = PreferencesTestingSwitch(this, scope)
        val environment = DriverEnvironment(
            scope = scope,
            ble = AndroidBleConnector(this),
            network = network,
            foreground = foreground,
            storage = PreferencesDeviceStorage(this),
            log = { Log.d(TAG, it); AppLog.add("app", it) },
            configBackup = ConfigBackupSink { serial, fields ->
                // No hub set up: there's no stand-in cloud whose backup could go stale.
                val client = hub.client() ?: return@ConfigBackupSink
                try {
                    val result = client.updateBackup(serial, fields)
                    if (result.changed.isNotEmpty()) Log.d(TAG, "Backup updated: ${result.changed.joinToString()}")
                } catch (e: HubException) {
                    // 404: the vendor app hasn't uploaded a backup yet, so the battery has none to restore.
                    if (e.status != 404) throw e
                }
            },
            mqtt = HubMqttRelay(hub),
            untested = testing.enabled,
        )
        val registry = DriverRegistry(
            listOf(
                MarstekVenusDriver(),
            ),
        )
        directory = AppDeviceDirectory(this, registry, environment, hub)
    }
}
