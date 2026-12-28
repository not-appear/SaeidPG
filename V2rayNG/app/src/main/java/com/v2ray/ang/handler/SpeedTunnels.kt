package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.AetherDelayTester
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** Timeouts and sizes shared by the speed-test tunnels. */
internal object SpeedTunnelDefaults {
    const val CONNECT_TIMEOUT_MS = 6_000
    const val READ_TIMEOUT_MS = 6_000
    const val BUFFER_BYTES = 64 * 1024
    const val UPLOAD_SLICE_BYTES = 16 * 1024
    const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/131.0 Mobile Safari/537.36"
}

/**
 * SaeidPG 2.4.9-Spg5: one HTTP path through a test tunnel — Xray's loopback HTTP proxy (the
 * existing speed-test path) or an Aether core's loopback SOCKS5 listener. The runner measures
 * ping, download and upload through this interface without caring which core serves it.
 */
internal interface SpeedTunnel {
    /** GET [url] and return its body text; throws [IOException] on a non-200 answer. */
    fun getText(url: String): String

    /** GET [url] and count downloaded bytes until the deadline, cap, EOF or cancellation. */
    fun download(url: String, counter: AtomicLong, maxBytes: Long, deadline: Long, isCancelled: () -> Boolean)

    /** POST [size] bytes from [body] to [url], counting bytes as they are written. */
    fun upload(url: String, body: ByteArray, size: Int, counter: AtomicLong, deadline: Long, isCancelled: () -> Boolean)

    /** Disconnects/cancels every request in flight and releases the tunnel's resources. */
    fun close()
}

/**
 * SaeidPG 2.4.9-Spg5: Xray speed-test tunnel. Requests go through the mixed proxy inbound that
 * [com.v2ray.ang.core.CoreNativeManager.openExit] opened on loopback ([port]) using the same
 * [HttpURLConnection] path the runner always used.
 */
internal class HttpProxyTunnel(port: Int) : SpeedTunnel {
    private val proxy = Proxy(Proxy.Type.HTTP, InetSocketAddress(AppConfig.LOOPBACK, port))
    private val activeConnections: MutableSet<HttpURLConnection> = ConcurrentHashMap.newKeySet()

    override fun getText(url: String): String {
        val connection = open(url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            return connection.inputStream.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            }
        } finally {
            closeConnection(connection)
        }
    }

    override fun download(
        url: String,
        counter: AtomicLong,
        maxBytes: Long,
        deadline: Long,
        isCancelled: () -> Boolean,
    ) {
        val connection = open(url)
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { input ->
                val buffer = ByteArray(SpeedTunnelDefaults.BUFFER_BYTES)
                while (!isCancelled() &&
                    System.currentTimeMillis() < deadline &&
                    counter.get() < maxBytes
                ) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    counter.addAndGet(read.toLong())
                }
            }
        } finally {
            closeConnection(connection)
        }
    }

    override fun upload(
        url: String,
        body: ByteArray,
        size: Int,
        counter: AtomicLong,
        deadline: Long,
        isCancelled: () -> Boolean,
    ) {
        val connection = open(url)
        var ok = false
        try {
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setFixedLengthStreamingMode(size)
            var written = 0
            connection.outputStream.use { output ->
                while (written < size && !isCancelled() && System.currentTimeMillis() < deadline) {
                    val slice = minOf(SpeedTunnelDefaults.UPLOAD_SLICE_BYTES, size - written)
                    output.write(body, written, slice)
                    output.flush()
                    written += slice
                    counter.addAndGet(slice.toLong())
                }
            }
            if (written < size) throw IOException("stopped")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            connection.inputStream.use { it.readBytes() }
            ok = true
        } finally {
            // Keep a good connection pooled for the next request (keep-alive through the tunnel);
            // only a failed one is disconnected.
            activeConnections -= connection
            if (!ok) runCatching { connection.disconnect() }
        }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection(proxy) as HttpURLConnection
        connection.connectTimeout = SpeedTunnelDefaults.CONNECT_TIMEOUT_MS
        connection.readTimeout = SpeedTunnelDefaults.READ_TIMEOUT_MS
        connection.useCaches = false
        // Browser agent + Cloudflare referer: Cloudflare's speed test refuses non-browser agents
        // (403) even from exits it serves to a browser, which read as a dead tunnel.
        connection.setRequestProperty("User-Agent", SpeedTunnelDefaults.BROWSER_USER_AGENT)
        if (url.contains("speed.cloudflare.com")) {
            connection.setRequestProperty("Referer", "https://speed.cloudflare.com/")
            connection.setRequestProperty("Origin", "https://speed.cloudflare.com")
        }
        // Identity, so a compressed answer can never inflate the rate.
        connection.setRequestProperty("Accept-Encoding", "identity")
        activeConnections += connection
        return connection
    }

    private fun closeConnection(connection: HttpURLConnection) {
        activeConnections -= connection
        runCatching { connection.disconnect() }
    }

    override fun close() {
        activeConnections.forEach { runCatching { it.disconnect() } }
        activeConnections.clear()
    }
}

/**
 * SaeidPG 2.4.9-Spg5: Aether speed-test tunnel. Requests go through the SOCKS5 listener of the
 * Aether core at [port] (the live session's or a temporary test core's) with OkHttp and
 * [Proxy.Type.SOCKS], exactly as [AetherDelayTester.requestDelay] does for a delay probe.
 */
internal class SocksTunnel(port: Int) : SpeedTunnel {

    private val client = OkHttpClient.Builder()
        .proxy(AetherSpeedTest.socksProxy(port))
        .connectTimeout(SpeedTunnelDefaults.CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(SpeedTunnelDefaults.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .writeTimeout(SpeedTunnelDefaults.READ_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
        .build()
    private val calls: MutableSet<Call> = ConcurrentHashMap.newKeySet()
    @Volatile
    private var closed = false

    override fun getText(url: String): String {
        val call = newCall(buildRequest(url).build())
        try {
            call.execute().use { response ->
                if (response.code != 200) throw IOException("HTTP ${response.code}")
                return response.body.string()
            }
        } finally {
            calls -= call
        }
    }

    override fun download(
        url: String,
        counter: AtomicLong,
        maxBytes: Long,
        deadline: Long,
        isCancelled: () -> Boolean,
    ) {
        val call = newCall(buildRequest(url).build())
        try {
            call.execute().use { response ->
                if (response.code != 200) throw IOException("HTTP ${response.code}")
                response.body.byteStream().use { input ->
                    val buffer = ByteArray(SpeedTunnelDefaults.BUFFER_BYTES)
                    while (!isCancelled() &&
                        System.currentTimeMillis() < deadline &&
                        counter.get() < maxBytes
                    ) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        counter.addAndGet(read.toLong())
                    }
                }
            }
        } finally {
            calls -= call
        }
    }

    override fun upload(
        url: String,
        body: ByteArray,
        size: Int,
        counter: AtomicLong,
        deadline: Long,
        isCancelled: () -> Boolean,
    ) {
        val payload = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()

            override fun contentLength(): Long = size.toLong()

            override fun writeTo(sink: BufferedSink) {
                var written = 0
                while (written < size && !isCancelled() && System.currentTimeMillis() < deadline) {
                    val slice = minOf(SpeedTunnelDefaults.UPLOAD_SLICE_BYTES, size - written)
                    sink.write(body, written, slice)
                    sink.flush()
                    written += slice
                    counter.addAndGet(slice.toLong())
                }
                if (written < size) throw IOException("stopped")
            }
        }
        val call = newCall(buildRequest(url).post(payload).build())
        try {
            call.execute().use { response ->
                if (response.code != 200) throw IOException("HTTP ${response.code}")
                response.body.byteStream().use { it.readBytes() }
            }
        } finally {
            calls -= call
        }
    }

    private fun buildRequest(url: String): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", SpeedTunnelDefaults.BROWSER_USER_AGENT)
            // Identity, so a compressed answer can never inflate the rate.
            .header("Accept-Encoding", "identity")
        if (url.contains("speed.cloudflare.com")) {
            builder.header("Referer", "https://speed.cloudflare.com/")
            builder.header("Origin", "https://speed.cloudflare.com")
        }
        return builder
    }

    private fun newCall(request: Request): Call {
        val call = client.newCall(request)
        synchronized(calls) {
            if (closed) {
                call.cancel()
                return call
            }
            calls += call
        }
        return call
    }

    override fun close() {
        synchronized(calls) {
            closed = true
            calls.forEach { runCatching { it.cancel() } }
            calls.clear()
        }
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
    }
}

/** SaeidPG 2.4.9-Spg5: pure, unit-tested pieces of the Aether speed test. */
internal object AetherSpeedTest {
    const val SKIPPED_MESSAGE =
        "Another Aether profile is connected and holds the Aether port; disconnect it and try again"
    const val NOT_READY_MESSAGE =
        "The connected Aether profile is still connecting — try again once it is connected"
    const val UNAVAILABLE_MESSAGE = "Could not start the Aether tunnel for the speed test"

    /** The SOCKS5 proxy of an Aether core listening on [port] on loopback. */
    fun socksProxy(port: Int): Proxy =
        Proxy(Proxy.Type.SOCKS, InetSocketAddress(AppConfig.LOOPBACK, port))

    /** The honest error line of a route that did not run the probe; null when the probe ran. */
    fun errorFor(access: AetherDelayTester.CoreAccess<*>): String? = when (access) {
        is AetherDelayTester.CoreAccess.Through -> null
        AetherDelayTester.CoreAccess.Skipped -> SKIPPED_MESSAGE
        AetherDelayTester.CoreAccess.NotReady -> NOT_READY_MESSAGE
        AetherDelayTester.CoreAccess.Unavailable -> UNAVAILABLE_MESSAGE
    }
}
