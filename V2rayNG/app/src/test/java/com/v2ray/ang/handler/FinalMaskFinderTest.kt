package com.v2ray.ang.handler

import com.google.gson.JsonParser
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FinalMaskFinderTest {

    private fun profile(
        type: EConfigType = EConfigType.VLESS,
        security: String? = "tls",
        network: String? = "ws",
        alpn: String? = null,
        aetherProtocol: String? = null,
        aetherTransport: String? = null,
    ): ProfileItem = ProfileItem.create(type).apply {
        remarks = "test profile"
        server = "203.0.113.10"
        serverPort = "443"
        password = "super-secret-password"
        username = "user-name"
        publicKey = "public-key-xyz"
        shortId = "abcd1234"
        this.security = security
        this.network = network
        this.alpn = alpn
        this.aetherProtocol = aetherProtocol
        this.aetherTransport = aetherTransport
    }

    // ---- candidate generation -----------------------------------------------------------------

    @Test
    fun tlsProfileGetsOnlyTlsFragmentCandidatesWithValidFinalMaskJson() {
        val tls = profile(security = "tls", network = "ws")
        val candidates = FinalMaskFinder.candidatesFor(tls)

        assertTrue(candidates.isNotEmpty())
        assertTrue(candidates.all { it.kind == FinalMaskKind.TLS_FRAGMENT })
        assertTrue(candidates.all { it.id.isNotBlank() && it.title.isNotBlank() })
        candidates.forEach { candidate ->
            val mask = JsonParser.parseString(candidate.finalMaskJson!!).asJsonObject
            val tcp = mask.getAsJsonArray("tcp")
            assertTrue(tcp.size() >= 1)
            val first = tcp[0].asJsonObject
            assertEquals("fragment", first.get("type").asString)
            val settings = first.getAsJsonObject("settings")
            assertEquals("tlshello", settings.get("packets").asString)
            assertTrue(settings.getAsJsonArray("lengths").size() >= 2)
        }
    }

    @Test
    fun realitySkipsTlsFragmentAndCannotBeApplied() {
        val reality = profile(security = "reality", network = "tcp")
        val candidates = FinalMaskFinder.candidatesFor(reality)
        val skipped = FinalMaskFinder.skippedFor(reality)

        assertTrue(candidates.isEmpty())
        assertTrue(skipped.any { it.title == "TLS Fragment" && it.reason.contains("REALITY") }, skipped.toString())
        // Even asking directly never writes a mask to a REALITY profile.
        val anyFragment = FinalMaskFinder.allCandidates().first { it.kind == FinalMaskKind.TLS_FRAGMENT }
        assertFalse(FinalMaskFinder.isCompatible(reality, anyFragment))
        assertNull(FinalMaskFinder.applyCandidate(reality, anyFragment))
    }

    @Test
    fun hysteria2SkipsTlsFragmentAndOffersUdpNoise() {
        val hy2 = profile(type = EConfigType.HYSTERIA2, security = "tls", network = "hysteria")
        val candidates = FinalMaskFinder.candidatesFor(hy2)
        val skipped = FinalMaskFinder.skippedFor(hy2)

        assertTrue(candidates.isNotEmpty())
        assertTrue(candidates.all { it.kind == FinalMaskKind.UDP_NOISE })
        candidates.forEach { candidate ->
            val mask = JsonParser.parseString(candidate.finalMaskJson!!).asJsonObject
            val udp = mask.getAsJsonArray("udp")
            assertEquals("noise", udp[0].asJsonObject.get("type").asString)
        }
        assertTrue(skipped.any { it.title == "TLS Fragment" && it.reason.contains("QUIC") }, skipped.toString())
        val anyFragment = FinalMaskFinder.allCandidates().first { it.kind == FinalMaskKind.TLS_FRAGMENT }
        assertNull(FinalMaskFinder.applyCandidate(hy2, anyFragment))
    }

    @Test
    fun quicBasedProfilesSkipTlsFragment() {
        val masque = profile(type = EConfigType.MASQUE, security = "tls", network = "masque")
        val h3Alpn = profile(security = "tls", network = "tcp", alpn = "h3,h2")
        val kcp = profile(security = "tls", network = "kcp")

        assertTrue(FinalMaskFinder.candidatesFor(masque).isEmpty())
        assertTrue(FinalMaskFinder.skippedFor(masque).any { it.title == "TLS Fragment" && it.reason.contains("QUIC") })
        assertTrue(FinalMaskFinder.candidatesFor(h3Alpn).isEmpty())
        assertTrue(FinalMaskFinder.skippedFor(h3Alpn).any { it.reason.contains("QUIC") })
        assertTrue(FinalMaskFinder.candidatesFor(kcp).isEmpty())
    }

    @Test
    fun nonTlsProfileSkipsTlsFragment() {
        val plain = profile(security = null, network = "tcp")
        assertTrue(FinalMaskFinder.candidatesFor(plain).isEmpty())
        assertTrue(FinalMaskFinder.skippedFor(plain).any { it.title == "TLS Fragment" && it.reason.contains("TLS") })
    }

    @Test
    fun aetherMasqueOverHttp2GetsOnlyAetherFragmentPresets() {
        val aether = profile(
            type = EConfigType.AETHER,
            security = null,
            network = null,
            aetherProtocol = "masque",
            aetherTransport = "h2",
        )
        val candidates = FinalMaskFinder.candidatesFor(aether)

        assertTrue(candidates.isNotEmpty())
        assertTrue(candidates.all { it.kind == FinalMaskKind.AETHER_FRAGMENT })
        assertTrue(candidates.all { it.aetherFragmentSize != null && it.aetherFragmentDelay != null })
        assertTrue(FinalMaskFinder.skippedFor(aether).isEmpty())

        val candidate = candidates.first()
        val updated = FinalMaskFinder.applyCandidate(aether, candidate)!!
        assertEquals(true, updated.aetherFragment)
        assertEquals(candidate.aetherFragmentSize, updated.aetherFragmentSize)
        assertEquals(candidate.aetherFragmentDelay, updated.aetherFragmentDelay)
        // Every other field is untouched.
        assertEquals(
            aether.copy(
                aetherFragment = true,
                aetherFragmentSize = candidate.aetherFragmentSize,
                aetherFragmentDelay = candidate.aetherFragmentDelay,
            ),
            updated
        )
    }

    @Test
    fun aetherOverHttp3OrWireGuardSkipsEverythingWithReason() {
        val h3 = profile(type = EConfigType.AETHER, aetherProtocol = "masque", aetherTransport = "h3")
        val wg = profile(type = EConfigType.AETHER, aetherProtocol = "wg", aetherTransport = "h3")

        assertTrue(FinalMaskFinder.candidatesFor(h3).isEmpty())
        assertTrue(FinalMaskFinder.skippedFor(h3).any { it.reason.contains("HTTP/2") })
        assertTrue(FinalMaskFinder.candidatesFor(wg).isEmpty())
        assertTrue(FinalMaskFinder.skippedFor(wg).any { it.reason.contains("HTTP/2") })
    }

    // ---- applying without corrupting fields ---------------------------------------------------

    @Test
    fun applyingTlsFragmentChangesOnlyFinalMask() {
        val original = profile(security = "tls", network = "ws").copy(finalMask = "{\"old\":true}")
        val candidate = FinalMaskFinder.candidatesFor(original).first()

        val updated = FinalMaskFinder.applyCandidate(original, candidate)!!

        assertEquals(original.copy(finalMask = candidate.finalMaskJson), updated)
        // The original object is not mutated.
        assertEquals("{\"old\":true}", original.finalMask)
    }

    @Test
    fun applyingUdpNoiseChangesOnlyFinalMask() {
        val original = profile(type = EConfigType.HYSTERIA2, security = "tls", network = "hysteria")
        val candidate = FinalMaskFinder.candidatesFor(original).first()

        val updated = FinalMaskFinder.applyCandidate(original, candidate)!!

        assertEquals(original.copy(finalMask = candidate.finalMaskJson), updated)
    }

    // ---- ranking ------------------------------------------------------------------------------

    @Test
    fun rankSortsReachableFastestFirstAndFailedLast() {
        val candidates = FinalMaskFinder.allCandidates().take(5)
        val results = listOf(
            FinalMaskResult(candidates[0], 120),
            FinalMaskResult(candidates[1], -1),
            FinalMaskResult(candidates[2], 45),
            FinalMaskResult(candidates[3], -1),
            FinalMaskResult(candidates[4], 80),
        )

        val ranked = FinalMaskFinder.rank(results)

        assertEquals(listOf(45L, 80L, 120L, -1L, -1L), ranked.map { it.delayMillis })
        assertEquals(45L, FinalMaskFinder.best(results)?.delayMillis)
        assertEquals(candidates[2], FinalMaskFinder.best(results)?.candidate)
        assertNull(FinalMaskFinder.best(listOf(FinalMaskResult(candidates[0], -1))))
    }

    // ---- session: progress and cancel ---------------------------------------------------------

    @Test
    fun progressReportsTestedTotalAndBestSoFar() = runBlocking {
        val candidates = FinalMaskFinder.allCandidates().take(3)
        val delays = listOf(90L, 40L, -1L)
        val progress = mutableListOf<Triple<Int, Int, Long?>>()
        var index = 0
        val session = FinalMaskSearchSession(
            candidates = candidates,
            measure = { delays[index++] },
            onProgress = { tested, total, best -> progress += Triple(tested, total, best?.delayMillis) },
        )

        val ranked = session.run()

        assertEquals(
            listOf(Triple(1, 3, 90L), Triple(2, 3, 40L), Triple(3, 3, 40L)),
            progress
        )
        assertEquals(listOf(40L, 90L, -1L), ranked.map { it.delayMillis })
    }

    @Test
    fun cancelStopsFurtherCandidatesAndKeepsWhatWasTested() = runBlocking {
        val candidates = FinalMaskFinder.allCandidates().take(4)
        var calls = 0
        val progress = mutableListOf<Int>()
        lateinit var session: FinalMaskSearchSession
        session = FinalMaskSearchSession(
            candidates = candidates,
            measure = {
                calls++
                if (calls == 2) session.cancel()
                if (calls == 1) 25L else 10L
            },
            onProgress = { tested, _, _ -> progress += tested },
        )

        val ranked = session.run()

        assertEquals(2, calls)
        assertTrue(session.isCancelled)
        assertEquals(listOf(25L), ranked.map { it.delayMillis })
        assertEquals(listOf(1), progress)
    }

    @Test
    fun cancelBeforeStartingTestsNothing() = runBlocking {
        var calls = 0
        val session = FinalMaskSearchSession(
            candidates = FinalMaskFinder.allCandidates().take(3),
            measure = { calls++; 10L },
        )
        session.cancel()

        val ranked = session.run()

        assertEquals(0, calls)
        assertTrue(ranked.isEmpty())
    }

    // ---- history and redaction ----------------------------------------------------------------

    @Test
    fun historyRoundTripsAndNeverContainsProfileSecrets() {
        val p = profile()
        val candidate = FinalMaskFinder.candidatesFor(p).first()
        val entry = FinalMaskFinder.historyEntry(candidate, 55L, 123456789L)

        val encoded = FinalMaskFinder.encodeHistory(listOf(entry))
        val decoded = FinalMaskFinder.decodeHistory(encoded)

        assertEquals(listOf(entry), decoded)
        assertEquals(55L, decoded.single().delayMillis)
        assertEquals(candidate.finalMaskJson, decoded.single().mask)
        assertFalse(encoded.contains(p.server!!))
        assertFalse(encoded.contains(p.password!!))
        assertFalse(encoded.contains(p.username!!))
        assertFalse(encoded.contains(p.publicKey!!))
        assertFalse(encoded.contains(p.shortId!!))

        val restored = FinalMaskFinder.candidateFromHistory(decoded.single())
        assertEquals(candidate.kind, restored.kind)
        assertEquals(candidate.finalMaskJson, restored.finalMaskJson)
        assertEquals(FinalMaskFinder.applyCandidate(p, candidate), FinalMaskFinder.applyCandidate(p, restored))
    }

    @Test
    fun historyDeduplicatesByCandidateAndIsBounded() {
        val p = profile()
        val candidates = FinalMaskFinder.candidatesFor(p)
        var entries = emptyList<FinalMaskHistoryEntry>()
        candidates.forEach { entries = FinalMaskFinder.addHistory(entries, FinalMaskFinder.historyEntry(it, 10L, 1L)) }
        assertEquals(candidates.size, entries.size)

        val repeated = FinalMaskFinder.historyEntry(candidates.last(), 77L, 2L)
        entries = FinalMaskFinder.addHistory(entries, repeated)
        assertEquals(candidates.size, entries.size)
        assertEquals(repeated, entries.first())

        val bounded = FinalMaskFinder.addHistory(entries, FinalMaskFinder.historyEntry(candidates.first(), 5L, 3L), max = 2)
        assertEquals(2, bounded.size)
        assertEquals(candidates.first().id, bounded.first().candidateId)
    }

    @Test
    fun malformedHistoryDecodesToEmpty() {
        assertTrue(FinalMaskFinder.decodeHistory(null).isEmpty())
        assertTrue(FinalMaskFinder.decodeHistory("not json").isEmpty())
        assertTrue(FinalMaskFinder.decodeHistory("[]").isEmpty())
    }

    @Test
    fun redactProfileSecretsHidesServerPasswordAndKeys() {
        val p = profile()
        val text = "server ${p.server} password ${p.password} key ${p.publicKey} short ${p.shortId}"

        val redacted = FinalMaskFinder.redactProfileSecrets(text, p)

        assertFalse(redacted.contains(p.server!!), redacted)
        assertFalse(redacted.contains(p.password!!), redacted)
        assertFalse(redacted.contains(p.publicKey!!), redacted)
        assertFalse(redacted.contains(p.shortId!!), redacted)
        assertNotNull(redacted)
        assertTrue(redacted.contains("[hidden]"))
    }
}
