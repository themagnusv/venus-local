package dev.magnusv.venuslocal.core.hubapi

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI

/**
 * A hub that answered on the local network. [address] is ready to use as the hub address; [peer] is the
 * own address of the second server, if it has one.
 */
data class FoundHub(val address: String, val zone: String, val peer: String? = null)

/**
 * Two servers with a shared address answer three times: only the shared one is kept, since it leads to
 * whichever is alive. It is the one that neither server calls the other's own. While that can't be told
 * (one of them is off, or no address is shared) a pair shows as found once the search is [done], and as
 * its first answer before that.
 */
fun List<FoundHub>.withPairsAsOne(done: Boolean): List<FoundHub> {
    val own = mapNotNull { it.peer }.toSet()
    val shared = filter { it.peer != null && it.address !in own && any { other -> other.address == it.peer } }
    // Each server of a pair by the address the other one gives it.
    val covered = shared.flatMap { s -> listOfNotNull(s.peer) + filter { it.address == s.peer }.mapNotNull { it.peer } }.toSet()
    val left = filter { it.address !in covered }
    return if (done) left else left.distinctBy { it.peer ?: it.address }
}

/**
 * Finds home hubs on the local network. Multicast discovery doesn't reach the LAN from a Docker
 * bridge network, so this asks `GET /api/v1/health` directly, which every hub answers without a
 * token, and keeps the replies that identify as Venus Local.
 *
 * Candidates are the address the battery's cloud domain resolves to (the stand-in cloud usually runs
 * in the same container, so that's found first) and every host of the phone's subnet.
 */
class HubDiscovery(
    private val ports: List<Int> = DEFAULT_PORTS,
    private val timeoutMillis: Int = 700,
    private val parallel: Int = 48,
    private val hint: () -> String? = ::cloudHint,
    private val probe: suspend (host: String, port: Int) -> FoundHub? = { host, port -> health(host, port, timeoutMillis) },
) {
    /** Hubs as they answer; completes when every candidate was asked. */
    fun search(subnetHosts: List<String>): Flow<FoundHub> = channelFlow {
        val first = withContext(Dispatchers.IO) { hint() }
        val hosts = (listOfNotNull(first) + subnetHosts).distinct()
        val permits = Semaphore(parallel)
        coroutineScope {
            for (host in hosts) for (port in ports) launch {
                permits.withPermit { probe(host, port) }?.let { send(it) }
            }
        }
    }

    companion object {
        /** The default hub port, and the one the example deployment maps it to. */
        val DEFAULT_PORTS = listOf(8080, 8081)
        const val SERVICE = "venus-local"
        private val json = Json { ignoreUnknownKeys = true }
        private val CLOUD_HOSTS = listOf("eu.hamedata.com", "api-eu.marstekcloud.com")

        /** Where the LAN's DNS sends the battery's cloud, if that's a private address (the stand-in). */
        fun cloudHint(): String? = CLOUD_HOSTS.firstNotNullOfOrNull { name ->
            runCatching { InetAddress.getByName(name) }.getOrNull()
                ?.takeIf { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
        }

        /** Every host of [ip]'s subnet, at most a /24 around it. */
        fun subnetHosts(ip: String, prefixLength: Int): List<String> {
            val parts = ip.split('.').map(String::toInt)
            require(parts.size == 4) { "Not an IPv4 address: $ip" }
            val address = parts.fold(0L) { acc, p -> (acc shl 8) or p.toLong() }
            val mask = (0xFFFFFFFFL shl (32 - prefixLength.coerceIn(24, 30))) and 0xFFFFFFFFL
            val network = address and mask
            val broadcast = network or (mask.inv() and 0xFFFFFFFFL)
            return (network + 1 until broadcast).filter { it != address }.map { v ->
                "${v shr 24 and 0xFF}.${v shr 16 and 0xFF}.${v shr 8 and 0xFF}.${v and 0xFF}"
            }
        }

        /**
         * A Venus Local hub's health reply at [host]:[port], or null for anything else. Hubs built
         * before the health reply named the service are recognised by their device list instead.
         */
        suspend fun health(host: String, port: Int, timeoutMillis: Int): FoundHub? = withContext(Dispatchers.IO) {
            runCatching {
                val health = json.decodeFromString(HealthDto.serializer(), get(host, port, "health", timeoutMillis) ?: return@runCatching null)
                val isHub = health.ok && when (health.service) {
                    SERVICE -> true
                    null -> get(host, port, "devices", timeoutMillis)?.let { json.decodeFromString(ListSerializer(DeviceDto.serializer()), it) } != null
                    else -> false
                }
                FoundHub("$host:$port", health.zone, health.peer?.substringAfter("://")?.trimEnd('/')).takeIf { isHub }
            }.getOrNull()
        }

        private fun get(host: String, port: Int, path: String, timeoutMillis: Int): String? {
            val connection = URI.create("http://$host:$port/api/v1/$path").toURL().openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = timeoutMillis
                connection.readTimeout = timeoutMillis
                if (connection.responseCode != 200) return null
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }
    }
}
