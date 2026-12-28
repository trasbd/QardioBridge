package com.trasbd.qardiobridge

import com.trasbd.qardiobridge.scale.ScaleApi
import com.trasbd.qardiobridge.scale.ScaleApiException
import com.trasbd.qardiobridge.scale.ScaleSettings
import com.trasbd.qardiobridge.scale.WeighIns
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.time.Instant
import kotlin.concurrent.thread

// The weigh-ins are made up, in the format described in wifiServer/PROTOCOL.md.
class ScaleTest {

    private fun item(time: String, kg: Double, extra: String = "") =
        """{"id": "$time-user1", "time_utc": "$time+00:00", "weight_kg": $kg$extra}"""

    private fun reply(nextAfter: Int, vararg items: String) =
        """{"user": 1, "name": "Sam", "weigh_ins": [${items.joinToString()}], "next_after": $nextAfter}"""

    private val newer = item("2026-12-27T10:05:09", 81.65, """, "body_fat_percent": 20.5, "pulse": null""")
    private val older = item("2026-12-27T08:05:09", 82.0)

    @Test
    fun readsReply() {
        val result = WeighIns.parse(reply(4, newer))
        assertEquals(4, result.nextAfter)
        val weighIn = result.list.single()
        assertEquals(Instant.parse("2026-12-27T10:05:09Z"), weighIn.time)
        assertEquals(81.65, weighIn.weightKg, 0.0)
        // Pulse is missing because null means "not measured"
        assertEquals(mapOf("body_fat_percent" to 20.5), weighIn.readings)
    }

    @Test
    fun lateUploadIsKeptButIsNotTheLatest() {
        val all = WeighIns.parse(reply(1, newer)) + WeighIns.parse(reply(2, older))
        assertEquals(2, all.list.size)
        assertEquals(81.65, all.latest!!.weightKg, 0.0)
    }

    @Test
    fun repeatedWeighInIsNotDuplicated() {
        val first = WeighIns.parse(reply(1, newer))
        assertEquals(1, (first + first).list.size)
    }

    @Test
    fun nothingNewKeepsWhatIsThere() {
        val first = WeighIns.parse(reply(1, newer))
        assertEquals(first, first + WeighIns.parse(reply(1)))
        assertNull(WeighIns().latest)
    }

    @Test
    fun savedFileReadsBackTheSame() {
        val all = WeighIns.parse(reply(5, newer, older))
        assertEquals(all, WeighIns.parse(all.toJson()))
    }

    @Test
    fun serverNameIsCleaned() {
        assertEquals("scale.example.com", ScaleSettings.cleanServer(" https://scale.example.com/ "))
        assertEquals("10.0.0.5:8443", ScaleSettings.cleanServer("10.0.0.5:8443"))
        assertNull(ScaleSettings.cleanServer("http://scale.example.com"))
        assertNull(ScaleSettings.cleanServer("scale.example.com/app"))
        assertNull(ScaleSettings.cleanServer(""))
    }

    @Test
    fun tokenIsCleaned() {
        val token = "a".repeat(32)
        assertEquals(token, ScaleSettings.cleanToken(" $token\n"))
        assertNull(ScaleSettings.cleanToken("a".repeat(31)))
        assertNull(ScaleSettings.cleanToken("$token $token"))
    }

    /** Answers one request with [status] and [body], and returns that request and the result. */
    private fun exchange(status: String, body: String): Pair<String, Result<WeighIns>> {
        var request = ""
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            val answering = thread {
                server.accept().use { socket ->
                    val lines = generateSequence(socket.getInputStream().bufferedReader()::readLine)
                    request = lines.takeWhile { it.isNotEmpty() }.joinToString("\n")
                    socket.getOutputStream().write(
                        "HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body"
                            .toByteArray()
                    )
                }
            }
            val api = ScaleApi("http://127.0.0.1:${server.localPort}", "secret")
            val result = runCatching { runBlocking { api.fetch(3) } }
            answering.join()
            return request to result
        }
    }

    @Test
    fun sendsPositionAndToken() {
        val (request, result) = exchange("200 OK", reply(4, newer))
        assertTrue(request.startsWith("GET /app/weigh-ins?after=3 HTTP/1.1"))
        assertTrue(request.contains("Authorization: Bearer secret"))
        assertEquals(4, result.getOrThrow().nextAfter)
    }

    @Test
    fun explainsErrors() {
        fun message(status: String, body: String) =
            (exchange(status, body).second.exceptionOrNull() as ScaleApiException).message!!
        assertTrue(message("401 Unauthorized", "{}").contains("token"))
        assertTrue(message("500 Internal Server Error", "{}").contains("log"))
        assertTrue(message("302 Found", "").contains("302"))
        assertTrue(message("200 OK", "<html>").contains("unexpected"))
        assertFalse(message("200 OK", """{"weigh_ins": [], "next": 1}""").contains("Wi-Fi"))
    }

    @Test
    fun explainsUnreachableServer() {
        // Port 1 is almost never in use, so the connection is refused
        val error = assertThrows(ScaleApiException::class.java) {
            runBlocking { ScaleApi("http://127.0.0.1:1", "secret").fetch(0) }
        }
        assertTrue(error.message!!.contains("Wi-Fi"))
    }
}
