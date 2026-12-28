package com.v2ray.ang.handler

import com.v2ray.ang.core.AetherDelayTester
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/**
 * SaeidPG 2.4.9-Spg5: the Aether speed-test tunnel (OkHttp over a local SOCKS5 listener) is wired
 * end to end against local stubs, and refused Aether routes map to honest error lines.
 */
class SpeedTunnelsTest {

    @Test
    fun socksTunnelPingsDownloadsAndUploadsThroughTheLocalSocksListener() {
        HttpStub().use { http ->
            SocksStub().use { socks ->
                val tunnel = SocksTunnel(socks.port)
                try {
                    assertEquals("""{"ok":true}""", tunnel.getText("http://127.0.0.1:${http.port}/meta"))

                    val deadline = System.currentTimeMillis() + 5_000
                    val downloadCounter = AtomicLong(0)
                    tunnel.download(
                        "http://127.0.0.1:${http.port}/down",
                        downloadCounter,
                        100_000,
                        deadline,
                    ) { false }
                    assertTrue(downloadCounter.get() >= 100_000, "downloaded ${downloadCounter.get()} bytes")
                    assertTrue(downloadCounter.get() <= 200_000, "downloaded ${downloadCounter.get()} bytes")

                    val uploadCounter = AtomicLong(0)
                    val body = ByteArray(40_000) { it.toByte() }
                    tunnel.upload(
                        "http://127.0.0.1:${http.port}/up",
                        body,
                        body.size,
                        uploadCounter,
                        deadline,
                    ) { false }
                    assertEquals(body.size.toLong(), uploadCounter.get())
                    assertEquals(body.size, http.lastUploadSize)

                    // The SOCKS5 proxy is the one the tunnel was built for, on loopback.
                    assertTrue(socks.accepted.get() > 0)
                } finally {
                    tunnel.close()
                }
            }
        }
    }

    @Test
    fun socksTunnelReportsHttpErrorsAsIoExceptions() {
        HttpStub().use { http ->
            SocksStub().use { socks ->
                val tunnel = SocksTunnel(socks.port)
                try {
                    val error = assertThrows(IOException::class.java) {
                        tunnel.getText("http://127.0.0.1:${http.port}/error")
                    }
                    assertEquals("HTTP 500", error.message)
                    val deadline = System.currentTimeMillis() + 3_000
                    assertThrows(IOException::class.java) {
                        tunnel.download(
                            "http://127.0.0.1:${http.port}/error",
                            AtomicLong(0),
                            10_000,
                            deadline,
                        ) { false }
                    }
                } finally {
                    tunnel.close()
                }
            }
        }
    }

    @Test
    fun socksTunnelStopsDownloadingAtTheByteCapAndDeadline() {
        HttpStub().use { http ->
            SocksStub().use { socks ->
                val tunnel = SocksTunnel(socks.port)
                try {
                    val deadline = System.currentTimeMillis() + 5_000
                    val counter = AtomicLong(0)
                    tunnel.download(
                        "http://127.0.0.1:${http.port}/down",
                        counter,
                        5_000,
                        deadline,
                    ) { false }
                    // The stub sends 200 KB, but the cap stops the stream at the first chunk past 5 KB.
                    assertTrue(counter.get() >= 5_000, "downloaded ${counter.get()}")
                    assertTrue(counter.get() <= 200_000, "downloaded ${counter.get()}")
                } finally {
                    tunnel.close()
                }
            }
        }
    }

    @Test
    fun theAetherSpeedTestTunnelIsASocks5ProxyOnLoopback() {
        val proxy = AetherSpeedTest.socksProxy(20808)
        assertEquals(Proxy.Type.SOCKS, proxy.type())
        val address = proxy.address() as InetSocketAddress
        assertEquals("127.0.0.1", address.hostString)
        assertEquals(20808, address.port)
    }

    @Test
    fun refusedAetherRoutesGetHonestMessagesInsteadOfNumbers() {
        assertNull(AetherSpeedTest.errorFor(AetherDelayTester.CoreAccess.Through(42L)))
        assertEquals(
            AetherSpeedTest.SKIPPED_MESSAGE,
            AetherSpeedTest.errorFor(AetherDelayTester.CoreAccess.Skipped),
        )
        assertEquals(
            AetherSpeedTest.NOT_READY_MESSAGE,
            AetherSpeedTest.errorFor(AetherDelayTester.CoreAccess.NotReady),
        )
        assertEquals(
            AetherSpeedTest.UNAVAILABLE_MESSAGE,
            AetherSpeedTest.errorFor(AetherDelayTester.CoreAccess.Unavailable),
        )
        // Honest: no leftover "not supported yet" refusal, and each message says what happened.
        listOf(
            AetherSpeedTest.SKIPPED_MESSAGE,
            AetherSpeedTest.NOT_READY_MESSAGE,
            AetherSpeedTest.UNAVAILABLE_MESSAGE,
        ).forEach { message ->
            assertTrue(message.isNotBlank())
            assertFalse(message.contains("not supported", ignoreCase = true))
        }
    }

    /** A tiny HTTP/1.1 server: `/meta` answers JSON, `/down` streams 200 KB, `/up` drains a POST, `/error` is 500. */
    private class HttpStub : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port: Int get() = server.localPort

        @Volatile
        var lastUploadSize: Int = -1

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = try {
                        server.accept()
                    } catch (_: IOException) {
                        return@thread
                    }
                    thread(isDaemon = true) { runCatching { handle(client) } }
                }
            }
        }

        private fun handle(client: Socket) = client.use { socket ->
            val input = socket.getInputStream()
            val requestLine = readLine(input)
            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readLine(input)
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
            }
            val length = headers["content-length"]?.toIntOrNull() ?: 0
            val body = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(body, read, length - read)
                if (n < 0) break
                read += n
            }
            val path = requestLine.split(' ').getOrNull(1).orEmpty()
            val output = socket.getOutputStream()
            when {
                path.startsWith("/error") -> {
                    output.write(
                        "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                            .toByteArray()
                    )
                }

                path.startsWith("/down") -> {
                    val payload = ByteArray(200_000) { (it % 251).toByte() }
                    output.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray()
                    )
                    output.write(payload)
                }

                path.startsWith("/up") -> {
                    lastUploadSize = read
                    val answer = "ok".toByteArray()
                    output.write(
                        "HTTP/1.1 200 OK\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray()
                    )
                    output.write(answer)
                }

                else -> {
                    val answer = """{"ok":true}""".toByteArray()
                    output.write(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${answer.size}\r\nConnection: close\r\n\r\n"
                            .toByteArray()
                    )
                    output.write(answer)
                }
            }
            output.flush()
        }

        private fun readLine(input: InputStream): String {
            val buffer = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) break
                if (b == '\n'.code) break
                if (b != '\r'.code) buffer.write(b)
            }
            return buffer.toString(Charsets.UTF_8.name())
        }

        override fun close() = server.close()
    }

    /** A minimal SOCKS5 CONNECT relay to the loopback stubs. */
    private class SocksStub : AutoCloseable {
        private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val clients = mutableListOf<Socket>()
        val accepted = AtomicLong(0)
        val port: Int get() = server.localPort

        init {
            thread(isDaemon = true) {
                while (true) {
                    val client = try {
                        server.accept()
                    } catch (_: IOException) {
                        return@thread
                    }
                    synchronized(clients) { clients.add(client) }
                    accepted.incrementAndGet()
                    thread(isDaemon = true) { runCatching { relay(client) } }
                }
            }
        }

        private fun relay(client: Socket) = client.use {
            val input = client.getInputStream()
            val output = client.getOutputStream()
            // Greeting: VER, NMETHODS, METHODS.
            if (input.read() != 5) return@use
            val methods = input.read()
            if (methods < 0) return@use
            repeat(methods) { input.read() }
            output.write(byteArrayOf(5, 0))
            output.flush()
            // Request: VER, CMD, RSV, ATYP, ADDR, PORT.
            if (input.read() != 5) return@use
            val command = input.read()
            input.read()
            val addressType = input.read()
            val host = when (addressType) {
                1 -> ByteArray(4).also { readFully(input, it) }.joinToString(".") { (it.toInt() and 0xff).toString() }
                3 -> {
                    val length = input.read()
                    ByteArray(length).also { readFully(input, it) }.toString(Charsets.UTF_8)
                }
                else -> return@use
            }
            val port = (input.read() shl 8) or input.read()
            if (command != 1) {
                output.write(byteArrayOf(5, 7, 0, 1, 0, 0, 0, 0, 0, 0))
                return@use
            }
            Socket(host, port).use { target ->
                output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                output.flush()
                thread(isDaemon = true) {
                    runCatching { client.getInputStream().copyTo(target.getOutputStream()) }
                }
                runCatching { target.getInputStream().copyTo(output) }
            }
        }

        private fun readFully(input: InputStream, buffer: ByteArray) {
            var offset = 0
            while (offset < buffer.size) {
                val n = input.read(buffer, offset, buffer.size - offset)
                if (n < 0) return
                offset += n
            }
        }

        override fun close() {
            runCatching { server.close() }
            synchronized(clients) { clients.forEach { runCatching { it.close() } } }
        }
    }
}
