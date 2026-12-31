package dev.magnusv.venuslocal.server.hub

import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.capability.DetailKey
import dev.magnusv.venuslocal.core.device.capability.DeviceDetails
import dev.magnusv.venuslocal.core.device.driver.DeviceDriver
import dev.magnusv.venuslocal.core.device.driver.DeviceStorage
import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.model.BatteryStatus
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.server.integration.Alert
import dev.magnusv.venuslocal.server.integration.AlertKind
import dev.magnusv.venuslocal.server.integration.Severity
import dev.magnusv.venuslocal.server.hub.alerts.AlertRules
import dev.magnusv.venuslocal.server.hub.alerts.ProtectionFlags
import dev.magnusv.venuslocal.driver.marstek.mqtt.VenusMqttReadings
import dev.magnusv.venuslocal.server.cloud.MqttGateway
import dev.magnusv.venuslocal.server.cloud.PairRole
import dev.magnusv.venuslocal.server.hub.db.BmsSample
import dev.magnusv.venuslocal.server.hub.db.DeviceRow
import dev.magnusv.venuslocal.server.hub.db.HistoryRepository
import dev.magnusv.venuslocal.server.hub.db.Sample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import dev.magnusv.venuslocal.server.hub.devices.LiveReadings
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Records the batteries' readings and raises alerts.
 *
 * With the stand-in broker running and the batteries known, readings come from the status the
 * [mqtt] gateway polls each battery for, and the battery's local API isn't touched at all: fewer
 * requests, fewer chances to wedge Control 148. Otherwise (first start, no broker, or
 * HUB_LOCAL_API=1) the hub finds the batteries on the LAN by itself (plus any named in BATTERIES)
 * and reads each over its local API on a relaxed schedule, with the same driver as the app.
 */
class HubCollector(
    private val config: HubConfig,
    private val driver: DeviceDriver,
    private val repository: HistoryRepository,
    private val rules: AlertRules,
    /** Where alerts go after they're stored; integrations pick them up there. */
    private val publish: (Alert) -> Unit,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit,
    private val mqtt: MqttGateway? = null,
    /** Temperature and Wi-Fi signal for the API's live status. */
    private val readings: LiveReadings? = null,
    /** Addresses that called the stand-in cloud lately: a new battery shows up here within minutes. */
    private val callers: () -> List<String> = { emptyList() },
    /** With a second server: whether this one looks after the batteries. */
    private val role: PairRole = PairRole(),
    /** The records changed (a battery came from the other server, or was removed there). */
    private val recordsChanged: suspend () -> Unit = {},
) {
    /**
     * Inside a container the hub's own subnet isn't the battery's, so the driver is pointed at the
     * battery's network instead. With it the driver follows a battery that DHCP moved to a new address.
     */
    private fun environmentFor(subnet: HubConfig.Subnet?) = DriverEnvironment(
        scope = scope,
        ble = null,
        network = object : LocalNetwork {
            // The network address itself is never a host, so the whole subnet gets swept.
            override fun localIpv4(): String? = subnet?.address
            override fun prefixLength(): Int? = subnet?.prefixLength
        },
        storage = DeviceStorage.InMemory(),
        log = { log("driver: $it") },
        pollIntervalMillis = config.pollSeconds * 1000,
    )

    /** Batteries already being recorded, so discovery and configured entries never claim the same unit twice. */
    private val claimed = mutableSetOf<String>()

    /** Each battery's recording (and its watchers), so a removed battery stops being recorded. */
    private val recording = ConcurrentHashMap<String, Job>()

    /** Batteries recorded from the MQTT status; their number decides whether one can be paired without MQTT_IDS. */
    private val mqttRecorded = ConcurrentHashMap.newKeySet<String>()

    /**
     * Stops recording a removed battery and drops what the hub keeps about it in memory. It is
     * recorded again only when found the way a new battery is (discovery, BATTERIES), as a new one.
     */
    suspend fun forget(id: String) {
        recording.remove(id)?.cancelAndJoin()
        synchronized(claimed) { claimed.remove(id) }
        mqttRecorded.remove(id)
        alertLock.withLock { rules.forget(id); protection.forget(id); duty.remove(id) }
        readings?.remove(id)
        log("hub: $id removed; no longer recorded")
    }

    private val alertLock = Mutex()
    private val protection = ProtectionFlags()

    fun start() {
        val known = runCatching { repository.devices() }.getOrDefault(emptyList())
        if (role.paired && mqtt != null) return startPaired(mqtt)
        known.forEach(::seedGrid)
        known.forEach { seedProtection(it.id) }
        if (mqtt != null && !config.localApi && known.isNotEmpty()) {
            log("hub: recording ${known.joinToString { it.name }} from the MQTT status; local API not polled (HUB_LOCAL_API=1 to poll it)")
            known.forEach { row -> synchronized(claimed) { claimed.add(row.id) }; mqttRecorded.add(row.id) }
            known.forEach { row -> scope.launch(Dispatchers.IO) { recordFromMqtt(row) } }
            if (config.discoverMinutes > 0) scope.launch(Dispatchers.IO) { watchBroker(mqtt) }
            scope.launch(Dispatchers.IO) { watchCallers { mqtt.ids.size > mqttRecorded.size } }
            return
        }
        scope.launch(Dispatchers.IO) { watchCallers { true } }
        config.batteries.forEach { address ->
            scope.launch(Dispatchers.IO) { recordConfigured(address) }
        }
        if (config.discoverMinutes > 0) scope.launch(Dispatchers.IO) { discoverLoop() }
        else if (config.batteries.isEmpty()) log("hub: no BATTERIES and discovery is off, nothing to record")
    }

    /**
     * One of two servers: batteries are recorded from the MQTT status only and mostly learned from the
     * other server. The network is searched only for a battery that answers on this broker and that
     * neither server has recorded; a second server searching on its own would ask the batteries' local
     * API next to the first, which Control 148 can hang on.
     */
    private fun startPaired(gateway: MqttGateway) {
        log("hub: one of two servers; recording from the MQTT status")
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { followRecords() }.onFailure { if (it is CancellationException) throw it else log("hub: reading the battery records failed: $it") }
                delay(MQTT_CHECK_MILLIS)
            }
        }
        val unknownHere = { role.active && role.lastHere && gateway.ids.size > mqttRecorded.size }
        if (config.discoverMinutes > 0) scope.launch(Dispatchers.IO) { watchBroker(gateway, unknownHere) }
        scope.launch(Dispatchers.IO) { watchCallers(unknownHere) }
    }

    /** Records batteries that came from the other server and stops with the ones removed there. */
    private suspend fun followRecords() {
        val rows = repository.devices()
        val gone = mqttRecorded - rows.map { it.id }.toSet()
        gone.forEach { forget(it) }
        val new = rows.filter { row -> synchronized(claimed) { claimed.add(row.id) } }
        new.forEach { row ->
            log("hub: recording ${row.name} from the MQTT status")
            mqttRecorded.add(row.id)
            scope.launch(Dispatchers.IO) { recordFromMqtt(row) }
        }
        if (gone.isNotEmpty() || new.isNotEmpty()) recordsChanged()
    }

    /** Batteries whose alerts are this server's business now; see [onDuty]. */
    private val duty = mutableSetOf<String>()

    /**
     * Whether alerts about a battery are raised here; under [alertLock]. On taking over, what is still open
     * is read from the events first, so nothing is reported twice and nothing stays open.
     */
    private fun onDuty(id: String, name: String): Boolean {
        if (!role.paired) return true
        if (!role.active) {
            if (duty.remove(id)) { rules.forget(id); protection.forget(id) }
            return false
        }
        if (duty.add(id)) {
            fun open(from: AlertKind, to: AlertKind) = runCatching { repository.events(id, 1, kinds = setOf(from.name, to.name)) }
                .getOrDefault(emptyList()).firstOrNull()?.takeIf { it.kind == from.name }
                ?.let { Alert(id, name, from, if (it.severity == "info") Severity.Info else Severity.Warning, it.title, it.message, it.ts, it.params) }
            rules.takeOver(
                id,
                listOfNotNull(
                    open(AlertKind.LowBattery, AlertKind.BatteryRecovered), open(AlertKind.Offline, AlertKind.BackOnline), open(AlertKind.GridLost, AlertKind.GridBack),
                ),
                Instant.now(),
            )
            protection.forget(id)
            seedProtection(id)
        }
        return true
    }

    /** A battery named in BATTERIES: wait for it at that address (or found again nearby), then record it. */
    private suspend fun recordConfigured(address: HubConfig.BatteryAddress) {
        val target = address.port?.let { "${address.host}:$it" } ?: address.host
        val environment = environmentFor(address.subnet(config.lanSubnet))
        val identity = findBattery(target, environment) ?: return
        record(identity, environment)
    }

    /**
     * Searches the LAN for batteries now and every [HubConfig.discoverMinutes]; each new one is
     * registered and recorded from then on. A battery recorded before is found again even when DHCP
     * gave it a new address, since it's matched by its ID.
     */
    private suspend fun discoverLoop() {
        var warned = false
        while (scope.isActive) {
            val subnets = searchSubnets()
            if (subnets.isEmpty() && !warned) {
                log("hub: discovery has no network to search yet; set LAN_SUBNET, e.g. 192.168.0.0/24")
                warned = true
            }
            for (subnet in subnets) {
                val environment = environmentFor(subnet)
                runCatching {
                    driver.discover(environment).collect { identity ->
                        if (!claim(identity)) return@collect
                        log("hub: found ${identity.name} (${identity.id}) at ${identity.addresses.host}")
                        scope.launch(Dispatchers.IO) { record(identity, environment) }
                    }
                }.onFailure { log("hub: searching $subnet failed: $it") }
            }
            delay(config.discoverMinutes * 60_000)
        }
    }

    /** LAN_SUBNET, plus the /24 around every configured battery and every battery recorded before. */
    private fun searchSubnets(): List<HubConfig.Subnet> = buildList {
        config.lanSubnet?.let(::add)
        config.batteries.mapNotNull { it.subnet(null) }.forEach(::add)
        runCatching { repository.devices() }.getOrDefault(emptyList())
            .mapNotNull { row -> row.host?.let { HubConfig.Subnet.parse("$it/24") } }
            .forEach(::add)
    }.distinct()

    private suspend fun record(identity: DeviceIdentity, environment: DriverEnvironment): Unit = coroutineScope {
        recording[identity.id] = coroutineContext.job
        log("hub: recording ${identity.name} (${identity.id}) at ${identity.addresses.host} every ${config.pollSeconds} s")
        repository.upsertDevice(
            identity.id, identity.name, identity.model, identity.addresses.host,
            identity.properties[PROP_FIRMWARE]?.toIntOrNull(),
        )
        val device = driver.open(identity, environment)
        val signal = AtomicReference<Int?>(null)
        // Removing the battery cancels this; the device stops polling it then too.
        try {
            launch(Dispatchers.IO) { watchSignal(device, signal) }
            launch(Dispatchers.IO) { watchSilence(identity.id, identity.name) }
            var lastStored: Instant? = null
            device.status.filterNotNull().distinctUntilChangedBy { it.timestamp }.collect { status ->
                // The driver may also emit cached or extra readings; store at most one per poll interval.
                val due = lastStored?.let { status.timestamp.isAfter(it.plusSeconds(config.pollSeconds * 3 / 4)) } ?: true
                if (!due) return@collect
                lastStored = status.timestamp
                runCatching { repository.insertSample(sampleOf(identity.id, status, signal.get())) }
                    .onFailure { log("hub: storing a reading failed: $it") }
                readings?.put(identity.id, LiveReadings.Extras(status.temperatureCelsius, signal.get()))
                dispatch(alertLock.withLock { rules.onReading(identity.id, identity.name, status.stateOfCharge, status.timestamp, status.activity) })
            }
        } finally {
            device.close()
        }
    }

    /**
     * Probe until the battery answers; it may be off or still booting when the hub starts. If it
     * doesn't answer at its configured address, look for a battery recorded before on its network:
     * DHCP may have given it a new address.
     */
    private suspend fun findBattery(target: String, environment: DriverEnvironment): DeviceIdentity? {
        var announced = false
        while (scope.isActive) {
            val probed = runCatching { driver.probe(target, environment) }.getOrNull()
            // Discovery may have found it first; it's recorded already, so stop asking.
            if (probed != null && !claim(probed)) return null
            val identity = probed
                ?: runCatching { findMoved(environment) }.onFailure { log("hub: searching the network failed: $it") }.getOrNull()
            if (identity != null) return identity
            if (!announced) log("hub: no battery answers at $target yet, retrying every minute").also { announced = true }
            delay(RETRY_MILLIS)
        }
        error("stopped")
    }

    private suspend fun findMoved(environment: DriverEnvironment): DeviceIdentity? {
        if (environment.network.localIpv4() == null) return null
        val known = repository.devices().associateBy { it.id }
        if (known.isEmpty()) return null
        val found = driver.discover(environment).firstOrNull { it.id in known && it.id !in synchronized(claimed) { claimed } }
            ?.takeIf(::claim) ?: return null
        log("hub: ${found.name} answers at ${found.addresses.host} now (was ${known.getValue(found.id).host})")
        return found
    }

    private fun claim(identity: DeviceIdentity) = synchronized(claimed) { claimed.add(identity.id) }

    /**
     * A battery that connects to the broker after the start isn't known by its ID yet, and the MQTT
     * status doesn't carry it. Only then is the network searched over the local API, once per
     * [HubConfig.discoverMinutes], to register it; while there are no more batteries on the broker
     * than recorded ones, nothing is sent.
     */
    private suspend fun watchBroker(gateway: MqttGateway, wanted: () -> Boolean = { gateway.ids.size > mqttRecorded.size }) {
        while (scope.isActive) {
            delay(config.discoverMinutes * 60_000)
            if (!wanted()) continue
            log("hub: a battery on the broker isn't recorded yet; searching the network for it")
            for (subnet in searchSubnets()) {
                runCatching {
                    driver.discover(environmentFor(subnet)).collect { identity ->
                        if (claim(identity)) recordFoundOnBroker(identity)
                    }
                }.onFailure { log("hub: searching $subnet failed: $it") }
            }
        }
    }

    private fun recordFoundOnBroker(identity: DeviceIdentity) {
        log("hub: found ${identity.name} (${identity.id}) at ${identity.addresses.host}")
        repository.upsertDevice(
            identity.id, identity.name, identity.model, identity.addresses.host,
            identity.properties[PROP_FIRMWARE]?.toIntOrNull(),
        )
        val row = repository.devices().first { it.id == identity.id }
        mqttRecorded.add(row.id)
        scope.launch(Dispatchers.IO) { recordFromMqtt(row) }
    }

    /**
     * A battery that has just been pointed at this server calls it within minutes, from its own
     * address: that one address is asked over the local API, instead of waiting for the next search
     * of the whole network. Each address at most every [CALLER_RETRY_MILLIS], only while [wanted]
     * (with the broker: while it has more batteries than are recorded), and never one recorded already.
     */
    private suspend fun watchCallers(wanted: () -> Boolean) {
        val asked = mutableMapOf<String, Long>()
        while (scope.isActive) {
            delay(CALLER_CHECK_MILLIS)
            if (!wanted()) continue
            val recorded = runCatching { repository.devices() }.getOrDefault(emptyList()).mapNotNull { it.host }.toSet()
            val now = System.currentTimeMillis()
            for (address in callers()) {
                if (address in recorded || now - (asked[address] ?: 0L) < CALLER_RETRY_MILLIS) continue
                asked[address] = now
                val environment = environmentFor(config.lanSubnet ?: HubConfig.Subnet.parse("$address/24"))
                val identity = runCatching { driver.probe(address, environment) }.getOrNull() ?: continue
                if (!claim(identity)) continue
                if (mqtt != null && (role.paired || mqttRecorded.isNotEmpty())) recordFoundOnBroker(identity)
                else {
                    log("hub: found ${identity.name} (${identity.id}) at ${identity.addresses.host}, which called this server")
                    scope.launch(Dispatchers.IO) { record(identity, environment) }
                }
            }
        }
    }

    /** Wi-Fi signal isn't part of the status; read it from the device details now and then. */
    private suspend fun watchSignal(device: Device, signal: AtomicReference<Int?>) {
        while (currentCoroutineContext().isActive) {
            val details = device.capabilities.value.get<DeviceDetails>()
            if (details != null) {
                details.reload()
                signal.set(details.properties.value[DetailKey.WifiSignal]?.let { SIGNAL.find(it)?.value?.toIntOrNull() })
            }
            delay(SIGNAL_EVERY_MILLIS)
        }
    }

    private suspend fun watchSilence(id: String, name: String) {
        while (currentCoroutineContext().isActive) {
            delay(TICK_MILLIS)
            dispatch(alertLock.withLock { if (onDuty(id, name)) rules.onTick(id, name, Instant.now()) else emptyList() })
        }
    }

    /**
     * Stores each new MQTT status of a known battery; the gateway does the asking. The BMS is read
     * every [BMS_EVERY_MILLIS] alongside, and its temperature goes into the samples stored after it
     * (the MQTT status has none).
     */
    private suspend fun recordFromMqtt(row: DeviceRow): Unit = coroutineScope {
        val gateway = mqtt ?: return@coroutineScope
        recording[row.id] = coroutineContext.job
        launch(Dispatchers.IO) { watchSilence(row.id, row.name) }
        val temperature = AtomicReference<Pair<Double, Instant>?>(null)
        launch(Dispatchers.IO) { readBms(gateway, row, temperature) }
        var lastAt = 0L
        var waiting = false
        var firmware = row.firmware
        while (currentCoroutineContext().isActive) {
            val id = gateway.idFor(row.id, mqttRecorded.size)
            val status = id?.let(gateway::status)
            if (id == null && !waiting) {
                log("hub: no MQTT link to ${row.name} yet (it connects to the broker on its own; MQTT_IDS pairs several batteries)")
                waiting = true
            }
            if (status != null && status.at > lastAt) {
                lastAt = status.at
                waiting = false
                // The record follows the firmware the battery reports, e.g. after an update.
                VenusMqttReadings.firmware(status.payload)?.takeIf { it != firmware }?.let { reported ->
                    runCatching { repository.upsertDevice(row.id, row.name, row.model, null, reported) }
                        .onSuccess { log("hub: ${row.name} runs Control firmware $reported (recorded: ${firmware ?: "none"})"); firmware = reported }
                        .onFailure { log("hub: updating the firmware record failed: $it") }
                }
                val reading = VenusMqttReadings.status(status.payload, row.model, Instant.ofEpochMilli(status.at))
                if (reading != null) {
                    val sample = sampleOf(row.id, reading, VenusMqttReadings.wifiRssi(status.payload))
                        .let { it.copy(temperatureC = freshTemperature(temperature.get(), reading.timestamp) ?: it.temperatureC) }
                    runCatching { repository.insertSample(sample) }
                        .onFailure { log("hub: storing a reading failed: $it") }
                    readings?.put(row.id, LiveReadings.Extras(sample.temperatureC, sample.wifiRssi))
                    dispatch(alertLock.withLock { if (onDuty(row.id, row.name)) rules.onReading(row.id, row.name, reading.stateOfCharge, reading.timestamp, reading.activity) else emptyList() })
                }
                val flags = VenusMqttReadings.protectionFlags(status.payload)
                if (flags.isNotEmpty()) dispatch(alertLock.withLock { if (onDuty(row.id, row.name)) protection.onFlags(row.id, row.name, flags, Instant.ofEpochMilli(status.at)) else emptyList() })
            }
            delay(MQTT_CHECK_MILLIS)
        }
    }

    /**
     * Asks for the BMS (`cd=14`, read-only) through the gateway's queue, like every other request:
     * one at a time, never resent. The first read waits a minute so it doesn't crowd the start-up
     * polls; an unanswered one is simply skipped until the next round, and nothing is asked while
     * the battery isn't answering its status polls.
     */
    private suspend fun readBms(gateway: MqttGateway, row: DeviceRow, temperature: AtomicReference<Pair<Double, Instant>?>) {
        delay(BMS_FIRST_MILLIS)
        while (currentCoroutineContext().isActive) {
            val id = gateway.idFor(row.id, mqttRecorded.size)
            if (id != null && role.active && gateway.status(id)?.online == true) {
                val answer = runCatching { gateway.request(id, BMS_READ) }
                    .onFailure { if (it is CancellationException) throw it else log("hub: BMS read of ${row.name} failed: $it") }
                    .getOrNull()
                val bms = answer?.let(VenusMqttReadings::bms)
                if (bms != null) {
                    bms.temperatureC?.let { temperature.set(it to Instant.now()) }
                    runCatching {
                        repository.insertBms(
                            BmsSample(
                                row.id, Instant.now(), bms.voltageV, bms.currentA, bms.soc, bms.capacityWh, bms.chargeVoltageV,
                                bms.bmsTempC, bms.mosfetTempC, bms.cellTempsC, bms.cellsMv, bms.errorCode, bms.warningCode,
                            ),
                        )
                    }.onFailure { log("hub: storing a BMS reading failed: $it") }
                }
            }
            delay(BMS_EVERY_MILLIS)
        }
    }

    /** A BMS temperature only stands in for the samples until two reads have been missed. */
    private fun freshTemperature(last: Pair<Double, Instant>?, at: Instant): Double? =
        last?.takeIf { (_, readAt) -> at.isBefore(readAt.plusMillis(BMS_EVERY_MILLIS * 2 + MQTT_CHECK_MILLIS)) }?.first

    /** A grid outage reported before a restart and not yet over stays open: neither repeated nor lost. */
    private fun seedGrid(row: DeviceRow) {
        val last = runCatching { repository.events(row.id, 1, kinds = setOf(AlertKind.GridLost.name, AlertKind.GridBack.name)) }
            .getOrDefault(emptyList()).firstOrNull()
        if (last?.kind == AlertKind.GridLost.name) rules.seedGrid(row.id, row.name, last.ts)
    }

    /** The protection flags last stored, so a restart neither repeats a change nor misses one. */
    private fun seedProtection(deviceId: String) {
        val kinds = setOf(AlertKind.ProtectionTrip, AlertKind.ProtectionCleared, AlertKind.ProtectionFlags).map { it.name }.toSet()
        val stored = runCatching { repository.events(deviceId, 20, kinds = kinds) }.getOrDefault(emptyList())
        for (flag in listOf("ei", "eb")) {
            stored.firstOrNull { it.params["flag"] == flag }?.params?.get("code")?.let { protection.seed(deviceId, flag, it) }
        }
    }

    private fun dispatch(alerts: List<Alert>) = alerts.forEach { alert ->
        log("hub: alert ${alert.kind} for ${alert.deviceName}: ${alert.message}")
        runCatching { repository.insertEvent(alert.deviceId, alert.at, alert.kind.name, alert.severity.name.lowercase(), alert.title, alert.message, alert.params) }
            .onFailure { log("hub: storing an alert failed: $it") }
        // Changes between normal values are only kept.
        if (alert.kind != AlertKind.ProtectionFlags) publish(alert)
    }

    private companion object {
        const val PROP_FIRMWARE = "firmware"
        const val RETRY_MILLIS = 60_000L
        const val CALLER_CHECK_MILLIS = 30_000L
        const val CALLER_RETRY_MILLIS = 300_000L
        const val TICK_MILLIS = 60_000L
        const val SIGNAL_EVERY_MILLIS = 300_000L
        const val MQTT_CHECK_MILLIS = 10_000L
        /** BMS reads over MQTT: approved at this rate, no faster (Control 148 hangs when requests pile up). */
        const val BMS_EVERY_MILLIS = 300_000L
        const val BMS_FIRST_MILLIS = 60_000L
        const val BMS_READ = "cd=14"
        val SIGNAL = Regex("-?\\d+")
    }
}

internal fun sampleOf(deviceId: String, s: BatteryStatus, wifiRssi: Int?) = Sample(
    deviceId = deviceId,
    ts = s.timestamp,
    soc = s.stateOfCharge,
    batteryW = s.batteryPower?.watts,
    gridW = s.gridPower?.watts,
    backupW = s.backupPower?.watts,
    solarW = s.solarPower?.watts,
    mode = s.workMode?.name,
    temperatureC = s.temperatureCelsius,
    wifiRssi = wifiRssi,
    chargedTotalWh = s.energy?.chargedTotal?.wattHours,
    dischargedTotalWh = s.energy?.dischargedTotal?.wattHours,
    activity = s.activity?.name,
)
