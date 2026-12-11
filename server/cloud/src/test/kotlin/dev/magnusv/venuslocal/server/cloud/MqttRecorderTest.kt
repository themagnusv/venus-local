package dev.magnusv.venuslocal.server.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttRecorderTest {
    @Test
    fun `binary payloads are kept as hex`() {
        assertEquals("utf8" to "cd=01", MqttRecorder.payloadText("cd=01".toByteArray()))
        assertEquals("hex" to "0102ff", MqttRecorder.payloadText(byteArrayOf(1, 2, -1)))
    }
}

class TelemetryRetentionTest {
    @Test
    fun `keeps a rolling window of hourly files and clears old daily ones`() {
        val dir = java.nio.file.Files.createTempDirectory("telemetry")
        listOf("cloud-2026-11-19.jsonl", "cloud-2026-11-20T15.jsonl", "cloud-2026-11-20T17.jsonl", "cloud-2026-11-21T16.jsonl", "mqtt-batteries.txt")
            .forEach { java.nio.file.Files.writeString(dir.resolve(it), "x") }
        TelemetryLog(dir, keepHours = { 24 }).prune(java.time.Instant.parse("2026-11-21T16:30:00Z"))
        val left = java.nio.file.Files.list(dir).use { s -> s.map { it.fileName.toString() }.sorted().toList() }
        assertEquals(listOf("cloud-2026-11-20T17.jsonl", "cloud-2026-11-21T16.jsonl", "mqtt-batteries.txt"), left)
    }

    @Test
    fun `the window follows a changed retention at the next prune`() {
        val dir = java.nio.file.Files.createTempDirectory("telemetry")
        listOf("cloud-2026-11-20T17.jsonl", "cloud-2026-11-21T14.jsonl", "cloud-2026-11-21T16.jsonl").forEach { java.nio.file.Files.writeString(dir.resolve(it), "x") }
        var hours = 48L
        val log = TelemetryLog(dir) { hours }
        val now = java.time.Instant.parse("2026-11-21T16:30:00Z")
        log.prune(now)
        assertEquals(3L, java.nio.file.Files.list(dir).use { it.count() })
        hours = 1
        log.prune(now)
        assertEquals(listOf("cloud-2026-11-21T16.jsonl"), java.nio.file.Files.list(dir).use { s -> s.map { it.fileName.toString() }.sorted().toList() })
    }

    @Test
    fun `health check noise is not kept`() {
        assertTrue(MqttRecorder.isHealthCheck("New connection from 127.0.0.1:41532 on port 1883."))
        assertTrue(MqttRecorder.isHealthCheck("Client auto-1FF0FE1A-7F8E-7A34-4B13-C256456EEEE2 disconnected."))
        assertFalse(MqttRecorder.isHealthCheck("Client mst_0123456789abcdef0123456789abcdef disconnected: Protocol error."))
    }
}
