package dev.magnusv.venuslocal.driver.marstek.mqtt

import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A home hub with one battery behind it. Applies each request to its copy of the `cd=1` status the
 * way the battery does (docs/mqtt-protocol.md), so read-back checks pass, and records what was sent.
 */
class FakeHub(var status: String = fixture()) : MqttRelay {
    val sent = CopyOnWriteArrayList<String>()

    override suspend fun status(deviceKey: String) = MqttReading(status, Instant.now(), online = true)

    override suspend fun send(deviceKey: String, payload: String): MqttReply {
        sent += payload
        val f = payload.split(',').associate { it.substringBefore('=') to it.substringAfter('=') }
        when (f["cd"]) {
            "2" -> set("wor_m", f["md"]!!)
            "3" -> {
                val (bh, bm) = f["bt"]!!.split(':').map(String::toInt)
                val (eh, em) = f["et"]!!.split(':').map(String::toInt)
                set("tim_${f["nm"]}", "$bh|$bm|$eh|$em|${f["wk"]}|${f["vv"]}|${f["as"]}")
            }
            "11" -> set("bac_u", f["bc"]!!)
            // The E 3.0 mirrors the power class into its discharge limit.
            "15" -> set("mdp_w", f["vs"]!!)
            "16" -> set("mcp_w", f["cp"]!!)
            "30" -> { set("api", f["api"]!!); set("port", f["port"]!!) }
            "43" -> set("fu", f["full_d"]!!)
            "56" -> set("dod", f["dod"]!!)
            "59" -> set("led", f["led"]!!)
            "63" -> { set("peak_status", f["as"]!!); f["vv"]?.let { set("peak_power", it) } }
        }
        return MqttReply("cd=${f["cd"]},ret=1", MqttReading(status, Instant.now(), online = true))
    }

    /** Replaces [key]'s value, or appends the pair when this status doesn't carry it yet. */
    private fun set(key: String, value: String) {
        val pairs = status.split(',')
        status = if (pairs.any { it.startsWith("$key=") }) pairs.joinToString(",") { if (it.startsWith("$key=")) "$key=$value" else it }
        else "$status,$key=$value"
    }

    companion object {
        /** A real `cd=1` status from a Venus E 3.0 on Control 148, in UPS mode. */
        fun fixture(): String = FakeHub::class.java.getResource("/mqtt/cd1-venus-e3-fw148.txt")!!.readText()
            .lines().first { it.startsWith("cd=1,") }
    }
}
