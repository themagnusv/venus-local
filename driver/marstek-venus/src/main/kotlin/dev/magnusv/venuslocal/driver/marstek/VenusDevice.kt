package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.ConfigSession
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.WorkMode
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.driver.marstek.hm.ScheduleCodec
import dev.magnusv.venuslocal.driver.marstek.ble.BluetoothSessions
import dev.magnusv.venuslocal.driver.marstek.capability.VenusBackupSync
import dev.magnusv.venuslocal.driver.marstek.capability.VenusClock
import dev.magnusv.venuslocal.driver.marstek.capability.VenusDetails
import dev.magnusv.venuslocal.driver.marstek.capability.VenusFactoryReset
import dev.magnusv.venuslocal.driver.marstek.capability.VenusFirmwareUpdate
import dev.magnusv.venuslocal.driver.marstek.capability.VenusPassive
import dev.magnusv.venuslocal.driver.marstek.capability.BluetoothRestore
import dev.magnusv.venuslocal.core.device.capability.WorkModeControl
import dev.magnusv.venuslocal.driver.marstek.capability.VenusSchedule
import dev.magnusv.venuslocal.driver.marstek.capability.venusSettings
import dev.magnusv.venuslocal.driver.marstek.features.ModeFeatures
import dev.magnusv.venuslocal.driver.marstek.features.ScheduleFeatures
import dev.magnusv.venuslocal.driver.marstek.features.VenusFeatures
import dev.magnusv.venuslocal.driver.marstek.capability.VenusUpsPower
import dev.magnusv.venuslocal.driver.marstek.capability.VenusWifiSetup
import dev.magnusv.venuslocal.driver.marstek.capability.VenusWorkMode
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttLink
import dev.magnusv.venuslocal.driver.marstek.mqtt.MqttStatus
import dev.magnusv.venuslocal.driver.marstek.openapi.VenusOpenApi
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.transport.udp.UdpJsonRpcClient
import dev.magnusv.venuslocal.transport.udp.UdpSweep
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

@OptIn(ExperimentalCoroutinesApi::class)
internal class VenusDevice(
    override val identity: DeviceIdentity,
    private val model: VenusModel,
    private val environment: DriverEnvironment,
) : Device {
    private val scope = CoroutineScope(environment.scope.coroutineContext + SupervisorJob(environment.scope.coroutineContext.job))

    /** Local API port; follows the battery when it's changed (here or anywhere else). */
    @Volatile
    private var port = environment.storage.get(identity.id, KEY_PORT)?.toIntOrNull()
        ?: identity.addresses.port ?: VenusDriverConstants.DEFAULT_PORT

    /** Last address the battery answered on; survives restarts and follows DHCP changes. */
    @Volatile
    private var host: String? = environment.storage.get(identity.id, KEY_HOST) ?: identity.addresses.host

    @Volatile
    private var api: VenusOpenApi? = host?.let { VenusOpenApi(UdpJsonRpcClient(it, port)) }

    /** Set once the Wi-Fi side runs; declared before `init`, which may start it. */
    private val wifiStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    private val detailsCache = object : VenusDetails.Cache {
        override fun load(): Map<DetailKey, String> = environment.storage.get(identity.id, KEY_DETAILS)
            ?.let { raw -> runCatching { cacheJson.decodeFromString<Map<String, String>>(raw) }.getOrNull() }
            ?.mapNotNull { (k, v) -> runCatching { DetailKey.valueOf(k) }.getOrNull()?.let { it to v } }
            ?.toMap()
            .orEmpty()

        override fun save(values: Map<DetailKey, String>) {
            environment.storage.put(identity.id, KEY_DETAILS, cacheJson.encodeToString(values.mapKeys { it.key.name }))
            values[DetailKey.IpAddress]?.let(::adoptAddress)
        }
    }

    private val bluetooth: BluetoothSessions? = model.bleCode?.let { _ ->
        environment.ble?.let { BluetoothSessions(identity.addresses.bluetooth, model, it, scope, log = environment.log) }
    }

    private val firmware = MutableStateFlow(identity.properties[VenusDriverConstants.PROP_FIRMWARE]?.toIntOrNull() ?: 0)
    /** Seeded from the last session so the dashboard has values to show immediately. */
    private val wifi = MutableStateFlow(
        environment.storage.get(identity.id, KEY_WIFI)?.let { runCatching { cacheJson.decodeFromString<WifiSnapshot>(it) }.getOrNull() },
    )
    /** Settings over Wi-Fi through the home hub's MQTT broker, when a hub is set up. */
    private val mqttLink: MqttLink? = environment.mqtt?.let { relay ->
        MqttLink.key(identity.addresses.bluetooth)?.let { key ->
            MqttLink(key, relay, scope, environment.foreground) { environment.log("${identity.name}: $it") }
        }
    }

    override val remoteControl: StateFlow<Boolean> = mqttLink?.online ?: MutableStateFlow(false)

    /**
     * The hub's copy of the battery status and when the battery sent it. While the hub answers, this
     * is the everyday reading: the app then leaves the battery's local API alone, since polling it
     * wedges and restarts Control 148 within minutes (docs/mqtt-protocol.md).
     */
    private val mqttReading: StateFlow<Pair<MqttStatus, java.time.Instant>?> = mqttLink?.let { link ->
        // Until the hub answers, its last reading from the previous session; without it the dashboard
        // would open on the local API's last one, which can be weeks old once a hub is in use.
        val last = environment.storage.get(identity.id, KEY_HUB)?.let(::savedHubReading)
        link.reading.map { it ?: last }.stateIn(scope, SharingStarted.Eagerly, last)
    } ?: MutableStateFlow(null)

    /**
     * Starts from the last known state: if the battery answered recently, assume it still does and
     * let the poll loop prove otherwise. Screens then don't flash "offline" while the first request
     * is in flight.
     */
    private val _online = MutableStateFlow(wifi.value?.readAt?.let { System.currentTimeMillis() - it < OFFLINE_AFTER_MILLIS * 5 } == true)

    /** The battery answers over Wi-Fi: its local API, or through the hub. */
    override val online: StateFlow<Boolean> = combine(_online, remoteControl) { local, remote -> local || remote }
        .stateIn(scope, SharingStarted.Eagerly, _online.value)

    private val runtime = (bluetooth?.session ?: MutableStateFlow(null))
        .flatMapLatest { it?.runtime ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private val scheduleStore = ScheduleStore(object : ScheduleStore.Persisted {
        override fun load() = environment.storage.get(identity.id, KEY_SCHEDULE)?.let(::hexToBytes)
        override fun save(payload: ByteArray) = environment.storage.put(identity.id, KEY_SCHEDULE, bytesToHex(payload))
    })

    /** Fresh STATE frames as they arrive. */
    private val runtimeUpdates = runtime.filterNotNull()

    /** Last Bluetooth reading and when it arrived; kept after the link closes. */
    private val lastRuntime = runtimeUpdates
        .map { it to System.currentTimeMillis() }
        .stateIn(scope, SharingStarted.Eagerly, null)

    override val status: StateFlow<BatteryStatus?> = combine(wifi, runtime, lastRuntime, scheduleStore.slots, mqttReading) { w, r, last, slots, hub ->
        // Live Bluetooth wins; otherwise a current hub reading, else the newest of the hub's, the local
        // API's and the last Bluetooth one. A current hub reading also beats a Bluetooth reading taken a
        // few seconds later: the two report stored energy and state differently, so letting whichever
        // came last win would make the dashboard flip between them.
        val hubAt = hub?.second?.toEpochMilli()
        val hubCurrent = hubAt != null && System.currentTimeMillis() - hubAt < HUB_CURRENT_MILLIS
        val useHub = r == null && hubAt != null && (hubCurrent || (hubAt > (w?.readAt ?: 0) && hubAt > (last?.second ?: 0)))
        val mapped = if (useHub) {
            StatusMapper.map(null, hub.first.toRuntime(), model, now = hub.second)
                // The status has no temperature. The local API's only counts while it's as fresh as the
                // hub's reading; an old one would sit on screen as if current (the hub's BMS read has it).
                ?.let { status ->
                    val local = w?.battery?.temperature?.takeIf { hub.second.toEpochMilli() - w.readAt < FRESH_TEMPERATURE_MILLIS }
                    status.copy(temperatureCelsius = status.temperatureCelsius ?: local)
                }
        } else {
            // Once the link closes, the last Bluetooth reading wins while it's newer than Wi-Fi's.
            val bluetooth = r ?: last?.takeIf { (info, at) -> w == null || at > w.readAt }?.first
            val readAt = if (r != null) null else last?.second?.takeIf { bluetooth != null }
            StatusMapper.map(w, bluetooth, model, lastBluetooth = last?.first)?.let { m ->
                if (readAt != null) m.copy(timestamp = java.time.Instant.ofEpochMilli(readAt)) else m
            }
        }
        mapped?.let { status ->
            // UPS is "manual + reserved slot 9 enabled" on this family; the mode byte alone says Manual.
            // A hub reading carries its own slots; the store may not have taken them in yet.
            val current = if (useHub) hub.first.slots else slots
            val upsOn = current?.firstOrNull { it.index == ScheduleCodec.UPS_SLOT }?.rule?.enabled == true
            if (status.workMode == WorkMode.Manual && upsOn) status.copy(workMode = WorkMode.Ups) else status
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    override val configLink: StateFlow<ConfigLinkState> = bluetooth?.state ?: MutableStateFlow(ConfigLinkState.Idle)

    private val context = VenusContext(
        model = model,
        firmware = firmware,
        apiProvider = { api },
        wifiOnline = _online,
        bluetooth = bluetooth,
        runtime = runtime,
        scope = scope,
        refreshWifi = { pollWifi(full = false) },
        noteFirmware = { if (it > 0 && it != firmware.value) firmware.value = it },
        mqtt = mqttLink,
        untested = environment.untested,
        schedule = scheduleStore,
    )

    private val bluetoothRestore = BluetoothRestore(
        scope,
        environment.foreground,
        persisted = object : BluetoothRestore.Persisted {
            override fun load() = environment.storage.get(identity.id, KEY_BLUETOOTH_RESTORE) == "1"
            override fun save(pending: Boolean) = environment.storage.put(identity.id, KEY_BLUETOOTH_RESTORE, if (pending) "1" else null)
        },
        log = { environment.log("${identity.name}: $it") },
    )

    /** One per device, outside the rebuilt capabilities: it supervises a timed run across rebuilds. */
    private val passive = VenusPassive(
        context,
        status,
        modes = { capabilities.value.get<WorkModeControl>() },
        persisted = object : VenusPassive.Persisted {
            override fun load() = environment.storage.get(identity.id, KEY_PASSIVE)
            override fun save(value: String?) = environment.storage.put(identity.id, KEY_PASSIVE, value)
        },
    )

    /** One per device like [passive]: it follows the MQTT status for as long as the device lives. */
    private val details = VenusDetails(context, detailsCache)

    /** One per device like [passive]: an install changes the firmware version, which rebuilds capabilities. */
    private val firmwareUpdate = VenusFirmwareUpdate(context, log = { environment.log("${identity.name}: $it") })

    /**
     * Rebuilt whenever the firmware version changes, so new features appear after an update; also
     * when the hub's MQTT link turns up and when the testing switch flips.
     */
    override val capabilities: StateFlow<Capabilities> = combine(
        firmware, environment.untested, mqttLink?.available ?: flowOf(false),
    ) { _, _, _ -> buildCapabilities() }
        .stateIn(scope, SharingStarted.Eagerly, Capabilities.None)

    /** Keeps the cloud backup the battery restores from in line with it, when a hub is set up. */
    @Suppress("unused") // Works through its own coroutine.
    private val backupSync = environment.configBackup?.let { sink ->
        val serial = capabilities
            .flatMapLatest { it.get<VenusDetails>()?.properties ?: flowOf(emptyMap()) }
            .map { it[DetailKey.SerialNumber] }
        VenusBackupSync(runtime, scheduleStore.slots, serial, sink, scope) { environment.log("${identity.name}: $it") }
    }

    private val pollLock = Mutex()
    private var cycle = 0
    /** The Wi-Fi poll loop; restarted when the battery is found at a new address. */
    @Volatile
    private var pollJob: Job? = null

    /**
     * True while nothing has answered on Wi-Fi since the app came to the foreground and the last
     * read failed. The stored address is then most likely stale, so the search starts at once.
     */
    private val unanswered = MutableStateFlow(false)

    init {
        if (api != null) startWifi()
        mqttLink?.let { link ->
            // The status says which Control firmware runs; routes follow it, not the version recorded when the battery was added.
            scope.launch { link.status.mapNotNull { it?.controlVersion }.distinctUntilChanged().collect(context.noteFirmware) }
            // Every MQTT status carries the whole schedule (UPS included).
            scope.launch {
                link.reading.filterNotNull().collect { (status, at) -> status.schedulePayload()?.let { scheduleStore.update(it, at) } }
            }
            scope.launch {
                link.reading.filterNotNull().collect { (status, at) ->
                    environment.storage.put(identity.id, KEY_HUB, "${at.toEpochMilli()} ${status.payload()}")
                }
            }
        }
        scope.launch {
            // Bluetooth reports the configured API port; switch to it so a port change doesn't strand Wi-Fi.
            runtime.mapNotNull { it?.localApiPort?.takeIf { p -> p in VALID_PORTS } }.distinctUntilChanged().collect(::usePort)
        }
        scope.launch {
            // On every new Bluetooth link: refresh details and the schedule (it decides UPS vs Manual).
            // The schedule is re-read every minute while linked, so rules or UPS changed from another
            // phone show up here too. One request through the session's queue, never back to back.
            runtime.map { it != null }.distinctUntilChanged().collectLatest { connected ->
                if (!connected) return@collectLatest
                capabilities.value.get<VenusDetails>()?.reload()
                while (isActive) {
                    capabilities.value.get<VenusSchedule>()?.reload()
                    delay(SCHEDULE_REFRESH_MILLIS)
                }
            }
        }
    }

    /** Starts the Wi-Fi side once an address is known: at creation, or later when adopted from Bluetooth. */
    private fun startWifi() {
        if (!wifiStarted.compareAndSet(false, true)) return
        pollJob = scope.launch { pollLoop() }
        scope.launch { followAddressChanges() }
    }

    /**
     * The battery reports its IP over Bluetooth. A unit added over Bluetooth (no Wi-Fi yet), or one
     * that moved while Wi-Fi was silent, switches to that address so daily use goes over Wi-Fi.
     */
    private fun adoptAddress(ip: String) {
        if (!IPV4.matches(ip) || ip == "0.0.0.0" || ip == host || (_online.value && api != null)) return
        environment.log("${identity.name}: using Wi-Fi address $ip reported over Bluetooth")
        host = ip
        api = VenusOpenApi(UdpJsonRpcClient(ip, port))
        environment.storage.put(identity.id, KEY_HOST, ip)
        startWifi()
    }

    private fun usePort(new: Int) {
        if (new == port) return
        environment.log("${identity.name}: local API port $port -> $new")
        port = new
        environment.storage.put(identity.id, KEY_PORT, new.toString())
        host?.let { api = VenusOpenApi(UdpJsonRpcClient(it, new)) }
    }

    /**
     * If Wi-Fi stays silent, look for this battery elsewhere on the local network: after a Wi-Fi
     * change or a DHCP renewal it may answer on a new address. Right away when nothing has answered
     * since the app was opened; otherwise after a pause, since the battery's API goes quiet for
     * 20–40 s at times while it stays where it is.
     */
    private suspend fun followAddressChanges() {
        combine(_online, unanswered, environment.foreground, remoteControl) { wifiUp, unanswered, foreground, remote ->
            when {
                !foreground || remote -> Search.None
                unanswered -> Search.Now
                !wifiUp -> Search.Soon
                else -> Search.None
            }
        }
            .distinctUntilChanged()
            .collectLatest { search ->
                if (search == Search.None) return@collectLatest
                if (search == Search.Soon) delay(REDISCOVER_AFTER_MILLIS)
                while (true) {
                    val ip = environment.network.localIpv4()
                    if (ip != null) {
                        val found = runCatching {
                            UdpSweep.sweep(UdpSweep.hostsOf(ip, environment.network.prefixLength() ?: 24), port, DISCOVERY_REQUEST)
                                .firstOrNull { reply -> reply.body.toString().contains(identity.id, ignoreCase = true) }
                        }.getOrNull()
                        if (found != null && found.host != host) {
                            environment.log("${identity.name}: moved from $host to ${found.host}")
                            host = found.host
                            api = VenusOpenApi(UdpJsonRpcClient(found.host, port))
                            environment.storage.put(identity.id, KEY_HOST, found.host)
                            // Drop a read still waiting on the old address and start over at the new one.
                            pollJob?.cancel()
                            pollJob = scope.launch { pollLoop() }
                            return@collectLatest
                        }
                    }
                    delay(REDISCOVER_EVERY_MILLIS)
                }
            }
    }

    /**
     * Holds Bluetooth open only while the MQTT link through the hub isn't answering: with it, settings
     * screens work over Wi-Fi. Bluetooth-only actions still connect on demand.
     */
    override fun openConfigSession(): ConfigSession {
        val bt = bluetooth ?: return ConfigSession {}
        val link = mqttLink ?: return bt.acquire()
        val holder = scope.launch {
            // Ask the hub first; connecting Bluetooth only to drop it a moment later is what this avoids.
            withTimeoutOrNull(HUB_FIRST_MILLIS) { link.checked.first { it } }
            link.online.collectLatest { remote ->
                if (remote) return@collectLatest
                val session = bt.acquire()
                try {
                    awaitCancellation()
                } finally {
                    session.close()
                }
            }
        }
        return ConfigSession { holder.cancel() }
    }

    override suspend fun refresh() {
        mqttLink?.refresh()
        if (!remoteControl.value) pollWifi(full = true)
        bluetooth?.session?.value?.let { session ->
            session.pollNow()
            capabilities.value.get<VenusSchedule>()?.reload()
        }
    }

    override fun close() = scope.cancel()

    private fun buildCapabilities(): Capabilities {
        val schedule = VenusSchedule(context).takeIf { context.supports(ScheduleFeatures.Schedule) }
        val details = details.takeIf { context.supports(VenusFeatures.DeviceDetails) }
        val features = listOfNotNull(
            VenusWorkMode(context, status).takeIf { it.supported.isNotEmpty() },
            schedule,
            passive.takeIf { context.supports(ModeFeatures.Passive) },
            firmwareUpdate.takeIf { context.supports(VenusFeatures.FirmwareUpdate) },
            details,
            VenusClock(context).takeIf { context.supports(VenusFeatures.Clock) },
            VenusFactoryReset(context).takeIf { context.supports(VenusFeatures.FactoryReset) },
            VenusWifiSetup(context) { joined ->
                details?.noteNetwork(joined.ssid, joined.ipAddress)
                scope.launch { runCatching { refresh() } }
            }.takeIf { context.supports(VenusFeatures.WifiSetup) },
        )
        val upsPower = VenusUpsPower(context).takeIf { schedule != null && context.supports(ModeFeatures.Ups) }
        return Capabilities(features, venusSettings(context, bluetoothRestore) + listOfNotNull(upsPower))
    }

    private suspend fun pollLoop() {
        // Ask the hub first: when it answers, the local API isn't needed at all.
        mqttLink?.let { link -> withTimeoutOrNull(HUB_FIRST_MILLIS) { link.checked.first { it } } }
        environment.log("${identity.name}: polling $host")
        // A recent cached reading counts as the last answer, so the 60 s window applies from it.
        var lastAnswer = if (_online.value) System.currentTimeMillis() else 0L
        var answeredSinceForeground = false
        while (scope.isActive) {
            if (!environment.foreground.value) {
                environment.log("${identity.name}: paused (background)")
                environment.foreground.first { it }
                answeredSinceForeground = false
            }
            val link = mqttLink
            if (link != null && link.online.value) {
                // The hub answers: everyday readings come from it, and the local API is left alone.
                link.online.first { !it }
                lastAnswer = System.currentTimeMillis()
                continue
            }
            if (bluetooth?.session?.value != null) {
                // Stay off Wi-Fi while a Bluetooth link is open, like the browser clients do: the
                // controller is suspected to stall when served on both at once (docs/ble-protocol.md
                // §8). Bluetooth supplies the readings meanwhile; the offline window restarts once
                // the link closes.
                bluetooth.session.first { it == null }
                lastAnswer = System.currentTimeMillis()
                continue
            }
            val ok = runCatching { pollWifi(full = cycle % SLOW_EVERY == 0) }
                .onFailure { environment.log("${identity.name}: poll failed: $it") }
                .isSuccess
            val now = System.currentTimeMillis()
            if (ok) {
                lastAnswer = now
                answeredSinceForeground = true
            }
            unanswered.value = !answeredSinceForeground
            // The battery's API routinely goes quiet for 20–40 s while it talks to its cloud; only a
            // longer silence counts as offline.
            _online.value = ok || (lastAnswer > 0 && now - lastAnswer < OFFLINE_AFTER_MILLIS)
            cycle++
            delay(maxOf(environment.pollIntervalMillis, LOCAL_API_MIN_INTERVAL_MILLIS))
        }
    }

    /** Fast cycle: status + mode. Full cycle adds battery and firmware version. */
    private suspend fun pollWifi(full: Boolean) = pollLock.withLock {
        val api = api ?: return@withLock
        val status = api.status()
        val mode = runCatching { api.mode() }.getOrNull()
        var snapshot = (wifi.value ?: WifiSnapshot()).copy(status = status, mode = mode ?: wifi.value?.mode)
        if (full) {
            runCatching { api.battery() }.onSuccess { snapshot = snapshot.copy(battery = it) }
            runCatching { api.device() }.onSuccess { d -> d.ver?.let { if (it != firmware.value) firmware.value = it } }
        }
        if (wifi.value == null) environment.log("${identity.name}: first reading")
        val fresh = snapshot.copy(readAt = System.currentTimeMillis())
        wifi.value = fresh
        environment.storage.put(identity.id, KEY_WIFI, cacheJson.encodeToString(fresh))
        _online.value = true
    }

    /** `<epoch millis> <status>`, as the init block saves it. */
    private fun savedHubReading(saved: String): Pair<MqttStatus, java.time.Instant>? {
        val at = saved.substringBefore(' ').toLongOrNull() ?: return null
        return MqttStatus.parse(saved.substringAfter(' ')) to java.time.Instant.ofEpochMilli(at)
    }

    private enum class Search { None, Soon, Now }

    private companion object {
        const val SLOW_EVERY = 6
        const val FRESH_TEMPERATURE_MILLIS = 5 * 60_000L
        /** The hub asks every 15 s; a reading younger than a few polls is the battery's current state. */
        const val HUB_CURRENT_MILLIS = 60_000L
        const val HUB_FIRST_MILLIS = 8_000L
        /** Polled faster, Control 148 hangs and restarts within minutes (5 s: ~11 min, 1 s: ~6 min). */
        const val LOCAL_API_MIN_INTERVAL_MILLIS = 60_000L
        const val SCHEDULE_REFRESH_MILLIS = 60_000L
        const val OFFLINE_AFTER_MILLIS = 60_000L
        const val KEY_SCHEDULE = "schedule"
        const val KEY_WIFI = "wifi-snapshot"
        const val KEY_HUB = "hub-reading"
        const val KEY_DETAILS = "details"
        const val KEY_HOST = "host"
        const val KEY_PASSIVE = "passive-run"
        const val KEY_PORT = "port"
        val VALID_PORTS = 1024..65535
        val IPV4 = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
        const val KEY_BLUETOOTH_RESTORE = "bluetooth-restore"
        const val REDISCOVER_AFTER_MILLIS = 30_000L // on top of the 60 s offline threshold
        const val REDISCOVER_EVERY_MILLIS = 180_000L
        const val DISCOVERY_REQUEST = """{"id":0,"method":"Marstek.GetDevice","params":{"ble_mac":"0"}}"""
        val cacheJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }

        fun bytesToHex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun hexToBytes(s: String) = runCatching { ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}
