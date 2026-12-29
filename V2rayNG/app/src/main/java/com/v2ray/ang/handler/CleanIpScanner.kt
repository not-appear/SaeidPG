package com.v2ray.ang.handler

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * SaeidPG 2.4.9-Spg6: one clean-IP candidate that answered a TCP + TLS handshake, with the handshake latency
 * in milliseconds, its address family and the moment it was measured.
 */
data class CleanIpResult(
    val ip: String,
    val latencyMillis: Long,
    val family: IpFamily,
    val timestampMillis: Long,
)

/** SaeidPG 2.4.9-Spg6: performs one probe; returns the latency in ms (>= 0) or null when it failed. */
fun interface CleanIpProbe {
    fun probe(ip: String, port: Int, sni: String, timeoutMillis: Int): Long?
}

/** SaeidPG 2.4.9-Spg6: settings of one scan. */
data class CleanIpScanOptions(
    val port: Int = DEFAULT_PORT,
    val sni: String = DEFAULT_SNI,
    val timeoutMillis: Int = DEFAULT_TIMEOUT_MILLIS,
    val concurrency: Int = DEFAULT_CONCURRENCY,
) {
    companion object {
        const val DEFAULT_PORT = 443
        const val DEFAULT_SNI = "chatgpt.com"
        const val DEFAULT_TIMEOUT_MILLIS = 1500
        const val DEFAULT_CONCURRENCY = 12
    }
}

/**
 * SaeidPG 2.4.9-Spg6: the lightweight Kotlin clean-IP scanner — no native binary, no Xray core: it opens a TCP
 * connection to each candidate IP and completes a TLS handshake with the chosen SNI, timing the whole
 * connect + handshake. Successful probes (latency >= 0) are reported through [onResult], progress through
 * [onProgress]. Cancelling the calling coroutine stops the scan; in-flight probes end at their timeout.
 */
class CleanIpScannerEngine(
    private val probe: CleanIpProbe,
    private val clock: () -> Long = System::currentTimeMillis,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    suspend fun scan(
        candidates: List<String>,
        options: CleanIpScanOptions = CleanIpScanOptions(),
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onResult: (CleanIpResult) -> Unit = {},
    ): List<CleanIpResult> = coroutineScope {
        val total = candidates.size
        if (total == 0) {
            onProgress(0, 0)
            return@coroutineScope emptyList()
        }
        val permits = Semaphore(options.concurrency.coerceAtLeast(1))
        val results = java.util.Collections.synchronizedList(mutableListOf<CleanIpResult>())
        val progressLock = Any()
        var done = 0
        val jobs = candidates.map { ip ->
            async(dispatcher) {
                permits.withPermit {
                    // SaeidPG 2.4.9-Spg7: one probe that throws (bad literal, TLS provider hiccup)
                    // must fail only its own candidate instead of cancelling the whole scan.
                    val latency = runCatching {
                        probe.probe(ip, options.port, options.sni, options.timeoutMillis.coerceAtLeast(1))
                    }.getOrNull()
                    if (latency != null && latency >= 0L) {
                        val result = CleanIpResult(
                            ip = ip,
                            latencyMillis = latency,
                            family = IpFamily.of(ip),
                            timestampMillis = clock(),
                        )
                        results.add(result)
                        onResult(result)
                    }
                    val doneNow = synchronized(progressLock) { ++done }
                    onProgress(doneNow, total)
                }
            }
        }
        jobs.awaitAll()
        results.toList()
    }
}

/**
 * SaeidPG 2.4.9-Spg6: the real probe — TCP connect to `ip:port`, then a TLS handshake with SNI and HTTPS
 * certificate verification (so a closed port or a non-Cloudflare edge does not count as clean). Any failure
 * or timeout yields null.
 */
class TlsHandshakeProbe(
    private val socketFactory: SSLSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory,
) : CleanIpProbe {

    override fun probe(ip: String, port: Int, sni: String, timeoutMillis: Int): Long? {
        val startNanos = System.nanoTime()
        var raw: Socket? = null
        var tls: SSLSocket? = null
        return try {
            val socket = Socket()
            raw = socket
            socket.connect(InetSocketAddress(ip, port), timeoutMillis)
            socket.soTimeout = timeoutMillis
            val ssl = socketFactory.createSocket(socket, sni, port, true) as SSLSocket
            tls = ssl
            ssl.useClientMode = true
            try {
                val params = ssl.sslParameters
                params.endpointIdentificationAlgorithm = "HTTPS"
                ssl.sslParameters = params
            } catch (_: Exception) {
                // Older providers may refuse the algorithm; the plain handshake below still measures latency.
            }
            ssl.startHandshake()
            ((System.nanoTime() - startNanos) / 1_000_000L).coerceAtLeast(0L)
        } catch (_: Exception) {
            null
        } finally {
            try {
                tls?.close()
            } catch (_: Exception) {
            }
            try {
                raw?.close()
            } catch (_: Exception) {
            }
        }
    }
}
