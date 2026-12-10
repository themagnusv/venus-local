package dev.magnusv.venuslocal.server.hub.devices

import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.core.device.driver.MqttReading
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The gateway's copy of one battery's status. Applies the LED, reserve and mode requests to it the
 * way the battery does, and records every request that would reach the battery.
 */
class FakeRelay(var status: String = STATUS) : MqttRelay {
    val sent = CopyOnWriteArrayList<String>()

    override suspend fun status(deviceKey: String) = MqttReading(status, Instant.now(), online = true)

    override suspend fun send(deviceKey: String, payload: String): MqttReply {
        sent += payload
        val f = payload.split(',').associate { it.substringBefore('=') to it.substringAfter('=') }
        when (f["cd"]) {
            "2" -> set("wor_m", f["md"]!!)
            "56" -> set("dod", f["dod"]!!)
            "59" -> set("led", f["led"]!!)
        }
        return MqttReply("cd=${f["cd"]},ret=1", MqttReading(status, Instant.now(), online = true))
    }

    private fun set(key: String, value: String) {
        status = status.split(',').joinToString(",") { if (it.startsWith("$key=")) "$key=$value" else it }
    }

    companion object {
        val BATTERY = HubDevice("0a1b2c3de4f5", "Battery", "Venus E 3.0", host = "192.168.0.101", firmware = 151, lastSeen = null)

        /** A Venus E 3.0 in self-consumption, LED on, reserve 88 %, UPS slot off. */
        const val STATUS = "cd=1,cel_c=80,cel_p=410,bp=0,grd_o=0,grd_f=0,grd_t=1,wor_m=0,dod=88,led=1,bac_u=1,mcp_w=2500,mdp_w=2500," +
            "api=1,port=30000,tim_0=0|0|0|0|0|0|0,tim_1=0|0|0|0|0|0|0,tim_2=0|0|0|0|0|0|0,tim_3=0|0|0|0|0|0|0,tim_4=0|0|0|0|0|0|0," +
            "tim_5=0|0|0|0|0|0|0,tim_6=0|0|0|0|0|0|0,tim_7=0|0|0|0|0|0|0,tim_8=0|0|0|0|0|0|0,tim_9=0|0|23|59|127|-2500|0"
    }
}
