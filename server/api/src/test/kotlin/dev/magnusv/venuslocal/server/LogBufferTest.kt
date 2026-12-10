package dev.magnusv.venuslocal.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LogBufferTest {
    private val at = Instant.parse("2026-11-22T10:00:00Z")

    private fun buffer(lines: Int, capacity: Int = 3000) = LogBuffer(capacity) { at }.apply { (1..lines).forEach { add("line $it") } }

    @Test
    fun `after 0 gives the newest lines, oldest first`() {
        val page = buffer(10).page(after = 0, limit = 3)
        assertEquals(listOf(8L, 9L, 10L), page.lines.map { it.seq })
        assertEquals(listOf("line 8", "line 9", "line 10"), page.lines.map { it.text })
        assertEquals(10L, page.next)
        assertEquals(at.toString(), page.lines.first().ts)
    }

    @Test
    fun `after a sequence number gives what came next, at most limit`() {
        val log = buffer(10)
        val page = log.page(after = 4, limit = 3)
        assertEquals(listOf(5L, 6L, 7L), page.lines.map { it.seq })
        assertEquals(7L, page.next)
        assertEquals(listOf(8L, 9L, 10L), log.page(page.next, 100).lines.map { it.seq })
    }

    @Test
    fun `nothing new keeps next where it was`() {
        val page = buffer(5).page(after = 5, limit = 10)
        assertTrue(page.lines.isEmpty())
        assertEquals(5L, page.next)
    }

    @Test
    fun `a number from before a restart starts over from the newest`() {
        assertEquals(listOf(4L, 5L), buffer(5).page(after = 900, limit = 2).lines.map { it.seq })
    }

    @Test
    fun `old lines drop out, numbers keep counting`() {
        val log = buffer(10, capacity = 4)
        assertEquals(listOf(7L, 8L, 9L, 10L), log.page(0, 100).lines.map { it.seq })
        assertEquals(listOf(7L, 8L), log.page(after = 2, limit = 2).lines.map { it.seq })
    }

    @Test
    fun `limit is clamped`() {
        val log = buffer(1500)
        assertEquals(1, log.page(0, 0).lines.size)
        assertEquals(LogBuffer.MAX_LIMIT, log.page(0, 5000).lines.size)
    }

    @Test
    fun `source comes from the prefix`() {
        assertEquals("mqtt", LogBuffer.sourceOf("mqtt   marstek_energy/VNSE3-0/device/x/ctrl cd=1,..."))
        assertEquals("http", LogBuffer.sourceOf("http  ACCEPT GET /prod/api/v1/x from 192.168.0.111"))
        assertEquals("http", LogBuffer.sourceOf("https TIME   /x from 192.168.0.111 -> 1"))
        assertEquals("hub", LogBuffer.sourceOf("hub: database ready"))
        assertEquals("other", LogBuffer.sourceOf("incident: saved to x"))
    }

}
