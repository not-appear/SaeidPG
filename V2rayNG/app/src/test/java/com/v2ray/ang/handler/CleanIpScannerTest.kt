package com.v2ray.ang.handler

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket
import java.util.Random

/** SaeidPG 2.4.9-Spg6: CIDR sampling, the Kotlin TLS-handshake scanner engine and the shared cache. */
class CleanIpScannerTest {

    // ---- CIDR parsing & sampling ----

    @Test
    fun cidrParsingAcceptsCloudflareRangesAndRejectsGarbage() {
        val v4 = IpCidr.parse("104.16.0.0/13")
        assertNotNull(v4)
        assertEquals(IpFamily.V4, v4!!.family)
        assertEquals(13, v4.prefixBits)
        assertTrue(v4.contains("104.16.0.1"))
        assertTrue(v4.contains("104.23.255.254"))
        assertFalse(v4.contains("104.24.0.1"))
        assertFalse(v4.contains("172.64.0.1"))
        assertFalse(v4.contains("not-an-ip"))

        val v6 = IpCidr.parse("2606:4700::/32")
        assertNotNull(v6)
        assertEquals(IpFamily.V6, v6!!.family)
        assertEquals(32, v6.prefixBits)
        assertTrue(v6.contains("2606:4700:3030::6815:1001"))
        assertFalse(v6.contains("2607:4700::1"))

        // A bare address is a single-host range.
        val host = IpCidr.parse("188.114.99.0")
        assertNotNull(host)
        assertEquals(32, host!!.prefixBits)
        assertTrue(host.contains("188.114.99.0"))
        assertFalse(host.contains("188.114.99.1"))

        // Rejections: out-of-range prefix, bad octets, leading zeros, scheme/port, malformed IPv6.
        assertNull(IpCidr.parse("104.16.0.0/33"))
        assertNull(IpCidr.parse("2606:4700::/129"))
        assertNull(IpCidr.parse("256.1.1.0/24"))
        assertNull(IpCidr.parse("104.016.0.0/16"))
        assertNull(IpCidr.parse("http://104.16.0.0/13"))
        assertNull(IpCidr.parse("104.16.0.0:443"))
        assertNull(IpCidr.parse("2606:4700::/32/32"))
        assertNull(IpCidr.parse("2606::4700::1/64"))
        assertNull(IpCidr.parse(""))
        assertNull(IpCidr.parse(null))
    }

    @Test
    fun samplingStaysInsideTheRangeAndSkipsNetworkAndBroadcastForIpv4() {
        val cidr = IpCidr.parse("10.0.0.0/29")!!
        val sample = cidr.sample(4, Random(7))
        assertEquals(4, sample.size)
        assertEquals(4, sample.distinct().size)
        sample.forEach { ip ->
            assertTrue(cidr.contains(ip), "$ip must be inside the range")
            assertFalse(ip == "10.0.0.0" || ip == "10.0.0.7", "$ip is the network/broadcast address")
        }
        // Deterministic for a fixed seed.
        assertEquals(sample, cidr.sample(4, Random(7)))

        val v6 = IpCidr.parse("2606:4700::/32")!!
        val v6Sample = v6.sample(3, Random(3))
        assertEquals(3, v6Sample.size)
        v6Sample.forEach { ip ->
            assertTrue(ip.contains(':'))
            assertTrue(v6.contains(ip), "$ip must be inside the IPv6 range")
            assertNotNull(CleanIpApply.target(ip), "$ip must be a valid IPv6 literal")
        }
    }

    @Test
    fun candidatesAreBoundedDeduplicatedAndDeterministicPerSeed() {
        val v4 = listOf("104.16.0.0/13", "188.114.96.0/20")
        val v6 = listOf("2606:4700::/32", "bogus-range")
        val first = CleanIpCandidates.build(v4, v6, perCidr = 3, maxTotal = 10, seed = 42L)
        val second = CleanIpCandidates.build(v4, v6, perCidr = 3, maxTotal = 10, seed = 42L)
        assertEquals(first, second)
        assertEquals(first.distinct().size, first.size)
        assertTrue(first.size in 1..10)
        // IPv4 ranges come before IPv6 ranges.
        val firstV6 = first.indexOfFirst { it.contains(':') }
        val lastV4 = first.indexOfLast { !it.contains(':') }
        if (firstV6 >= 0 && lastV4 >= 0) assertTrue(lastV4 < firstV6)

        val capped = CleanIpCandidates.build(v4, v6, perCidr = 4, maxTotal = 3, seed = 1L)
        assertEquals(3, capped.size)
        assertTrue(CleanIpCandidates.build(emptyList(), emptyList(), 4, 10, 1L).isEmpty())
        assertTrue(CleanIpCandidates.build(v4, v6, perCidr = 0, maxTotal = 10, seed = 1L).isEmpty())
    }

    @Test
    fun theFallbackPresetRangesProduceAScannableCandidateList() {
        val presets = NetworkPresetsCodec.FALLBACK
        val candidates = CleanIpCandidates.build(
            presets.cloudflareIpv4Cidrs,
            presets.cloudflareIpv6Cidrs,
            perCidr = 4,
            maxTotal = 120,
            seed = 99L,
        )
        assertTrue(candidates.size > 20, "expected a workable list, got ${candidates.size}")
        assertTrue(candidates.size <= 120)
        assertTrue(candidates.any { it.contains(':') })
        assertTrue(candidates.any { !it.contains(':') })
        candidates.forEach { assertNotNull(CleanIpApply.target(it), "$it should be a valid IP literal") }
    }

    // ---- scanner engine (injectable probe) ----

    @Test
    fun theEngineRecordsLatencyFamilyAndProgressAndSortsSuccesses() = runBlocking {
        val seen = mutableListOf<Triple<String, Int, String>>()
        val probe = CleanIpProbe { ip, port, sni, timeout ->
            seen.add(Triple(ip, port, sni))
            assertTrue(timeout > 0)
            when (ip) {
                "104.16.0.1" -> 90L
                "104.16.0.2" -> 35L
                "2606:4700::1" -> 60L
                else -> null
            }
        }
        val engine = CleanIpScannerEngine(probe = probe, clock = { 1_700_000_000_000L }, dispatcher = Dispatchers.Unconfined)
        val candidates = listOf("104.16.0.1", "104.16.0.2", "104.16.0.3", "2606:4700::1")
        val progress = mutableListOf<Pair<Int, Int>>()
        val streamed = mutableListOf<CleanIpResult>()
        val results = engine.scan(
            candidates = candidates,
            options = CleanIpScanOptions(port = 443, sni = "chatgpt.com", timeoutMillis = 500, concurrency = 2),
            onProgress = { done, total -> progress.add(done to total) },
            onResult = { streamed.add(it) },
        )
        assertEquals(3, results.size)
        assertEquals(3, streamed.size)
        assertEquals(setOf("104.16.0.1", "104.16.0.2", "2606:4700::1"), results.map { it.ip }.toSet())
        // Results carry latency, family and the measurement timestamp.
        val fastest = results.first { it.ip == "104.16.0.2" }
        assertEquals(35L, fastest.latencyMillis)
        assertEquals(IpFamily.V4, fastest.family)
        assertEquals(1_700_000_000_000L, fastest.timestampMillis)
        assertEquals(IpFamily.V6, results.first { it.ip == "2606:4700::1" }.family)
        // The failing candidate never appears, but progress reaches total/total (callback runs concurrently).
        assertEquals(candidates.size, progress.map { it.second }.distinct().last())
        assertEquals(candidates.size, progress.maxOf { it.first })
        // Options reached the probe.
        assertTrue(seen.any { it == Triple("104.16.0.1", 443, "chatgpt.com") })
        // Sorted view puts the fastest first.
        assertEquals(
            listOf("104.16.0.2", "2606:4700::1", "104.16.0.1"),
            CleanIpCache.sortedClean(results).map { it.ip },
        )
    }

    @Test
    fun aThrowingProbeFailsOnlyItsOwnCandidateAndNeverAbortsTheScan() = runBlocking {
        val probe = CleanIpProbe { ip, _, _, _ ->
            if (ip == "104.16.0.1") throw IllegalStateException("probe bug") else 30L
        }
        val engine = CleanIpScannerEngine(probe = probe, dispatcher = Dispatchers.Unconfined)
        val results = engine.scan(listOf("104.16.0.1", "104.16.0.2"), CleanIpScanOptions(concurrency = 1))
        assertEquals(listOf("104.16.0.2"), results.map { it.ip })
    }

    @Test
    fun cancellingAScanStopsCleanlyAndKeepsTheResultsCollectedSoFar() = runBlocking {
        val collected = java.util.Collections.synchronizedList(mutableListOf<CleanIpResult>())
        val probe = CleanIpProbe { ip, _, _, _ ->
            if (ip == "104.16.0.1") 20L else {
                Thread.sleep(500)
                40L
            }
        }
        val engine = CleanIpScannerEngine(probe = probe, dispatcher = Dispatchers.Default)
        val job = launch {
            try {
                engine.scan(
                    candidates = listOf("104.16.0.1", "104.16.0.2", "104.16.0.3"),
                    options = CleanIpScanOptions(concurrency = 2),
                    onResult = { result -> collected.add(result) },
                )
            } catch (_: CancellationException) {
                // Stopping a scan cancels this coroutine; that is the expected way to stop.
            }
        }
        withTimeout(3_000) {
            while (collected.isEmpty()) delay(10)
        }
        job.cancelAndJoin()
        assertTrue(collected.any { it.ip == "104.16.0.1" })
        assertTrue(collected.all { it.latencyMillis >= 0L })
    }

    @Test
    fun anEmptyCandidateListReportsEmptyProgressAndNoResults() = runBlocking {
        val engine = CleanIpScannerEngine(
            probe = CleanIpProbe { _, _, _, _ -> 10L },
            dispatcher = Dispatchers.Unconfined,
        )
        val progress = mutableListOf<Pair<Int, Int>>()
        val results = engine.scan(emptyList(), onProgress = { d, t -> progress.add(d to t) })
        assertTrue(results.isEmpty())
        assertEquals(listOf(0 to 0), progress)
    }

    @Test
    fun theRealTlsProbeReturnsNullForAClosedPort() {
        val socket = ServerSocket(0)
        val closedPort = socket.localPort
        socket.close()
        val result = TlsHandshakeProbe().probe("127.0.0.1", closedPort, "chatgpt.com", 300)
        assertNull(result)
    }

    // ---- shared cache ----

    @Test
    fun theCacheRoundTripsAndKeepsOnlyTheBestResultPerIp() {
        val results = listOf(
            CleanIpResult("104.16.0.1", 120L, IpFamily.V4, 111L),
            CleanIpResult("104.16.0.1", 45L, IpFamily.V4, 222L),
            CleanIpResult("104.16.0.2", 80L, IpFamily.V4, 333L),
            CleanIpResult("2606:4700::1", 60L, IpFamily.V6, 444L),
        )
        val snapshot = CleanIpScanSnapshot(scannedAtMillis = 999L, results = CleanIpCache.sortedClean(results))
        val clean = snapshot.cleanResults
        assertEquals(listOf("104.16.0.1", "2606:4700::1", "104.16.0.2"), clean.map { it.ip })
        assertEquals(45L, clean.first().latencyMillis)
        assertEquals(222L, clean.first().timestampMillis)

        val json = CleanIpCache.encode(snapshot)
        val decoded = CleanIpCache.decode(json)
        assertEquals(999L, decoded.scannedAtMillis)
        assertEquals(clean, decoded.cleanResults)
        assertTrue(json.contains("\"latency_ms\""))
        assertTrue(json.contains("\"family\":\"v6\""))
    }

    @Test
    fun decodingDropsMalformedEntriesAndNeverThrows() {
        assertTrue(CleanIpCache.decode(null).isEmpty)
        assertTrue(CleanIpCache.decode("").isEmpty)
        assertTrue(CleanIpCache.decode("not json at all").isEmpty)
        assertTrue(CleanIpCache.decode("[1,2,3]").isEmpty)
        assertTrue(CleanIpCache.decode("{\"results\":\"nope\"}").isEmpty)

        val raw = """
            {
              "scanned_at": 5,
              "results": [
                {"ip": "104.16.0.1", "latency_ms": 50, "family": "v4", "timestamp": 10},
                {"ip": "not-an-ip", "latency_ms": 10, "family": "v4", "timestamp": 10},
                {"ip": "104.16.0.2", "latency_ms": -5, "family": "v4", "timestamp": 10},
                {"ip": "2606:4700::1", "latency_ms": 70, "family": "v6", "timestamp": 11},
                {"ip": "104.16.0.3", "latency_ms": 20, "family": "unknown", "timestamp": 12}
              ]
            }
        """.trimIndent()
        val decoded = CleanIpCache.decode(raw)
        assertEquals(5L, decoded.scannedAtMillis)
        assertEquals(listOf("104.16.0.3", "104.16.0.1", "2606:4700::1"), decoded.cleanResults.map { it.ip })
        assertEquals(IpFamily.V4, decoded.cleanResults.first().family)
    }

    @Test
    fun mergingKeepsTheBetterLatencyAndCapsTheList() {
        val existing = CleanIpScanSnapshot(
            scannedAtMillis = 100L,
            results = listOf(
                CleanIpResult("104.16.0.1", 50L, IpFamily.V4, 10L),
                CleanIpResult("104.16.0.2", 300L, IpFamily.V4, 10L),
            ),
        )
        val incoming = listOf(
            CleanIpResult("104.16.0.1", 70L, IpFamily.V4, 20L), // worse: old stays
            CleanIpResult("104.16.0.2", 200L, IpFamily.V4, 20L), // better: new wins
            CleanIpResult("104.16.0.3", 30L, IpFamily.V4, 20L), // new IP
        )
        val merged = CleanIpCache.merge(existing, incoming, scannedAtMillis = 500L)
        assertEquals(500L, merged.scannedAtMillis)
        assertEquals(listOf("104.16.0.3", "104.16.0.1", "104.16.0.2"), merged.cleanResults.map { it.ip })
        assertEquals(50L, merged.cleanResults.first { it.ip == "104.16.0.1" }.latencyMillis)
        assertEquals(200L, merged.cleanResults.first { it.ip == "104.16.0.2" }.latencyMillis)
        // A tie keeps the newer measurement.
        val tie = CleanIpCache.merge(existing, listOf(CleanIpResult("104.16.0.1", 50L, IpFamily.V4, 77L)), 600L)
        assertEquals(77L, tie.cleanResults.first { it.ip == "104.16.0.1" }.timestampMillis)
    }

    @Test
    fun theCacheIsCappedAndTimestampsAreFormatted() {
        val many = (1..250).map { i -> CleanIpResult("104.16.${i / 250}.${i % 250 + 1}", i.toLong(), IpFamily.V4, 1000L) }
        val snapshot = CleanIpScanSnapshot(1L, CleanIpCache.sortedClean(many).take(CleanIpCache.MAX_RESULTS))
        assertEquals(CleanIpCache.MAX_RESULTS, CleanIpCache.decode(CleanIpCache.encode(snapshot)).cleanResults.size)

        assertEquals("—", CleanIpCache.formatTime(0L))
        assertTrue(Regex("""^\d{2}:\d{2}:\d{2}$""").matches(CleanIpCache.formatTime(1_700_000_000_000L)))
        assertTrue(Regex("""^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$""").matches(CleanIpCache.formatScannedAt(1_700_000_000_000L)))
        assertEquals("", CleanIpCache.formatScannedAt(0L))
    }
}
