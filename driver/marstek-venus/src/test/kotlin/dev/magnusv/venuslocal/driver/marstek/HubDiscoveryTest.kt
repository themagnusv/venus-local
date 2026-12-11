package dev.magnusv.venuslocal.driver.marstek

import dev.magnusv.venuslocal.core.device.driver.DriverEnvironment
import dev.magnusv.venuslocal.core.device.driver.HubDevice
import dev.magnusv.venuslocal.core.device.driver.LocalNetwork
import dev.magnusv.venuslocal.core.device.driver.MqttRelay
import dev.magnusv.venuslocal.core.device.driver.MqttReply
import dev.magnusv.venuslocal.core.model.FOUND_BY_HUB
import dev.magnusv.venuslocal.core.model.PROP_FOUND_BY
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test

/** With a home server, batteries are added from its list and the battery's local API isn't swept. */
class HubDiscoveryTest {
    private class Hub(val list: List<HubDevice>) : MqttRelay {
        override suspend fun status(deviceKey: String) = null
        override suspend fun send(deviceKey: String, payload: String) = MqttReply(null, null)
        override suspend fun devices() = list
    }

    /** Fails the test if discovery tries to sweep the network. */
    private val noSweep = object : LocalNetwork {
        override fun localIpv4(): String = error("the local API sweep must not run while the hub lists batteries")
        override fun prefixLength(): Int? = 24
    }

    @Test
    fun hubBatteryIsOfferedWithItsBluetoothKey() = runBlocking {
        val hub = Hub(listOf(HubDevice("0a1b2c3de4f5", "Venus E 3.0 e4f5", "Venus E 3.0", "192.168.0.101", 148, null)))
        val found = withTimeout(5_000) {
            MarstekVenusDriver().discover(DriverEnvironment(CoroutineScope(Dispatchers.Default), ble = null, network = noSweep, mqtt = hub)).toList()
        }
        assertEquals(1, found.size)
        val identity = found.single()
        assertEquals("0a1b2c3de4f5", identity.id)
        assertEquals("0A:1B:2C:3D:E4:F5", identity.addresses.bluetooth)
        assertEquals("192.168.0.101", identity.addresses.host)
        assertEquals(FOUND_BY_HUB, identity.properties[PROP_FOUND_BY])
        assertEquals("148", identity.properties[VenusDriverConstants.PROP_FIRMWARE])
    }
}
