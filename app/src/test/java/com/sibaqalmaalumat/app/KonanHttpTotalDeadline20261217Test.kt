package com.sibaqalmaalumat.app

import com.sibaqalmaalumat.app.data.remote.UrlConnectionTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/**
 * Konan defect 2026-12-17 (cc9a5ac): UrlConnectionTransport had only a
 * per-read readTimeout, so a broken/hostile endpoint dripping one byte
 * just inside that timeout kept the request (and the waiting UI)
 * hanging practically forever. The transport now enforces a total
 * request deadline checked inside the read loop.
 */
class KonanHttpTotalDeadline20261217Test {

    companion object {
        @BeforeClass
        @JvmStatic
        fun bypassProxyForLocalhost() {
            System.setProperty("http.nonProxyHosts", "127.0.0.1|localhost")
            System.setProperty("https.nonProxyHosts", "127.0.0.1|localhost")
        }
    }

    /** Serves one connection with [respond] after swallowing the request head. */
    private fun serveOnce(respond: (java.io.OutputStream) -> Unit): String {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            try {
                server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) {
                        val b = input.read()
                        if (b < 0) break
                        head.append(b.toChar())
                    }
                    respond(socket.getOutputStream())
                }
            } catch (_: Exception) {
                // Client aborted at its deadline; nothing to assert here.
            } finally {
                server.close()
            }
        }
        return "http://127.0.0.1:${server.localPort}/"
    }

    @Test
    fun slowDripServerIsRejectedWithinTotalDeadline() {
        val url = serveOnce { out ->
            out.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 100000\r\n\r\n"
                    .toByteArray(Charsets.US_ASCII),
            )
            out.flush()
            // One byte every 300 ms: always inside any per-read timeout,
            // so only the total deadline can stop this.
            repeat(40) {
                Thread.sleep(300)
                out.write('x'.code)
                out.flush()
            }
        }
        val started = System.nanoTime()
        val response = UrlConnectionTransport(totalTimeoutMs = 1_000)
            .request("GET", url, emptyMap(), null)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertEquals(0, response.status)
        assertTrue(response.body, response.body.contains("total request timeout"))
        assertTrue("elapsed ${elapsedMs}ms", elapsedMs < 4_000)
    }

    @Test
    fun fastServerStillSucceeds() {
        val url = serveOnce { out ->
            out.write(
                "HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"
                    .toByteArray(Charsets.US_ASCII),
            )
            out.flush()
        }
        val response = UrlConnectionTransport(totalTimeoutMs = 5_000)
            .request("GET", url, emptyMap(), null)
        assertEquals(200, response.status)
        assertEquals("ok", response.body)
    }
}
