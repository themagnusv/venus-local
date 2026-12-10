package dev.magnusv.venuslocal.core.data

import com.sun.net.httpserver.HttpServer
import dev.magnusv.venuslocal.core.device.Capabilities
import dev.magnusv.venuslocal.core.device.ConfigSession
import dev.magnusv.venuslocal.core.device.Device
import dev.magnusv.venuslocal.core.device.change.Change
import dev.magnusv.venuslocal.core.device.link.ConfigLinkState
import dev.magnusv.venuslocal.core.device.setting.SettingId
import dev.magnusv.venuslocal.core.device.setting.SettingRejectedException
import dev.magnusv.venuslocal.core.hubapi.HubConnection
import dev.magnusv.venuslocal.core.hubapi.HubSettings
import dev.magnusv.venuslocal.core.model.DeviceAddresses
import dev.magnusv.venuslocal.core.model.DeviceIdentity
import dev.magnusv.venuslocal.core.model.WorkMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class HubChangeForwarderTest {
    /** Requests the "server" got, and the status it answers the next one with. */
    private val requests = CopyOnWriteArrayList<String>()
    private var answer = 200 to """{"ok":true}"""
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI} ${exchange.requestBody.readBytes().decodeToString()}".trim()
            val (status, body) = answer
            exchange.sendResponseHeaders(status, body.length.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        start()
    }
    private val hub = object : HubConnection {
        override val settings = MutableStateFlow<HubSettings?>(HubSettings("127.0.0.1:${server.address.port}"))
        override suspend fun save(settings: HubSettings?) = Unit
    }
    private var refreshed = 0
    private val remote = MutableStateFlow(true)
    private val link = MutableStateFlow<ConfigLinkState>(ConfigLinkState.Idle)
    private val device = object : Device {
        override val identity = DeviceIdentity("0a1b2c3de4f5", "marstek-venus", "Venus E 3.0", "Battery", DeviceAddresses(bluetooth = "0A:1B:2C:3D:E4:F5"))
        override val status = MutableStateFlow(null)
        override val online = MutableStateFlow(true)
        override val remoteControl = remote
        override val configLink = link
        override val capabilities = MutableStateFlow(Capabilities.None)
        override fun openConfigSession() = ConfigSession {}
        override suspend fun refresh() { refreshed++ }
        override fun close() = Unit
    }
    private val forwarder = HubChangeForwarder(hub, device)

    @After fun stop() = server.stop(0)

    @Test fun `changes go to the server while it reaches the battery`() = runBlocking {
        assertTrue(forwarder.forward(Change.SetToggle(SettingId.LedLight, false))!!.isSuccess)
        assertTrue(forwarder.forward(Change.SelectMode(WorkMode.Ups))!!.isSuccess)
        assertEquals(
            listOf("PUT /api/v2/devices/0a1b2c3de4f5/settings/LedLight {\"value\":false}", "PUT /api/v2/devices/0a1b2c3de4f5/mode {\"mode\":\"Ups\"}"),
            requests,
        )
        assertEquals(2, refreshed)
    }

    @Test fun `they stay on the phone with Bluetooth open, without the server, or for what it doesn't do`() = runBlocking {
        link.value = ConfigLinkState.Ready
        assertNull(forwarder.forward(Change.SetToggle(SettingId.LedLight, false)))
        link.value = ConfigLinkState.Idle
        remote.value = false
        assertNull(forwarder.forward(Change.SetToggle(SettingId.LedLight, false)))
        remote.value = true
        assertNull(forwarder.forward(Change.StopTimedRun))
        answer = 404 to """{"error":"This battery has no setting LedLight"}"""
        assertNull(forwarder.forward(Change.SetToggle(SettingId.LedLight, false)))
        assertEquals(1, requests.size)
    }

    @Test fun `a refusal reads like one`() = runBlocking {
        answer = 409 to """{"ok":false,"error":"The battery didn't take the change"}"""
        val result = forwarder.forward(Change.SetNumber(SettingId.DepthOfDischarge, 80))!!
        assertTrue(result.exceptionOrNull() is SettingRejectedException)
        answer = 502 to """{"ok":false,"error":"The battery didn't answer"}"""
        assertEquals("The battery didn't answer", forwarder.forward(Change.SelectMode(WorkMode.Manual))!!.exceptionOrNull()?.message)
    }
}
