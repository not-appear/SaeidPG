package com.v2ray.ang.handler

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.AetherProtocol
import com.v2ray.ang.enums.AetherTransport
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.util.JsonUtil

/** What a candidate changes on a profile when applied, and how it is tested. */
enum class FinalMaskKind {
    /** `streamSettings.finalmask.tcp` TLS ClientHello fragments, for TLS over TCP. */
    TLS_FRAGMENT,

    /** `streamSettings.finalmask.udp` noise, for Hysteria2's QUIC transport. */
    UDP_NOISE,

    /** Aether's own `--fragment` / `--fragment-size` / `--fragment-delay` flags (MASQUE over HTTP/2). */
    AETHER_FRAGMENT,
}

/**
 * One lightweight candidate the Auto FinalMask Finder can apply to a profile.
 *
 * None of the fields carry a server address, key or password, so a candidate (and a history entry built from it)
 * can be shown or copied without redaction.
 */
data class FinalMaskCandidate(
    val id: String,
    val title: String,
    val detail: String,
    val kind: FinalMaskKind,
    val finalMaskJson: String? = null,
    val aetherFragmentSize: String? = null,
    val aetherFragmentDelay: String? = null,
)

/** A family of candidates deliberately left out for [reason]. */
data class SkippedMaskGroup(val title: String, val reason: String)

/** Measured latency of a candidate; -1 means the test failed. */
data class FinalMaskResult(val candidate: FinalMaskCandidate, val delayMillis: Long)

/** A saved result for one profile; contains no host, key or credential. */
data class FinalMaskHistoryEntry(
    val candidateId: String = "",
    val title: String = "",
    val kind: String = "",
    val mask: String = "",
    val aetherFragmentSize: String = "",
    val aetherFragmentDelay: String = "",
    val delayMillis: Long = -1L,
    val savedAt: Long = 0L,
)

/**
 * SaeidPG: the Auto FinalMask Finder's pure logic — candidate generation, the 2026 Iran network compatibility guard,
 * ranking, apply-on-copy and the small per-profile history.
 *
 * No heavy native engine is involved: every candidate is only a value the existing Xray/Aether core already accepts
 * through the profile's own `finalMask` (or Aether fragment) fields, measured with the app's normal delay tester.
 */
object FinalMaskFinder {

    private const val MAX_HISTORY = 20

    // ---------------------------------------------------------------------------------------------
    // Candidate definitions (validated against Xray-core v26.12.27's finalmask schema in
    // infra/conf/transport_finalmask.go: tcp "fragment" + udp "noise" + Aether --fragment flags).
    // ---------------------------------------------------------------------------------------------

    private fun stage(
        packets: String,
        lengths: List<String>,
        delays: List<String>,
        maxSplit: String,
    ): JsonObject = JsonObject().apply {
        addProperty("type", "fragment")
        add("settings", JsonObject().apply {
            addProperty("packets", packets)
            add("lengths", JsonArray().apply { lengths.forEach { add(it) } })
            add("delays", JsonArray().apply { delays.forEach { add(it) } })
            addProperty("maxSplit", maxSplit)
        })
    }

    private fun fragmentJson(vararg stages: JsonObject): String =
        JsonObject().apply {
            add("tcp", JsonArray().apply { stages.forEach { add(it) } })
        }.toString()

    private fun doubleFragment(
        firstLengths: List<String>,
        firstDelay: String,
        secondLengths: List<String>,
        secondDelay: String,
        secondMaxSplit: String = "11",
    ): String = fragmentJson(
        stage("tlshello", firstLengths, listOf(firstDelay), "0"),
        stage("1-1", secondLengths, listOf(secondDelay), secondMaxSplit),
    )

    private fun noiseJson(reset: Int, count: Int, rand: String, delay: String): String =
        JsonObject().apply {
            add("udp", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("type", "noise")
                    add("settings", JsonObject().apply {
                        addProperty("reset", reset.toString())
                        add("noise", JsonArray().apply {
                            repeat(count) {
                                add(JsonObject().apply {
                                    addProperty("rand", rand)
                                    addProperty("delay", delay)
                                })
                            }
                        })
                    })
                })
            })
        }.toString()

    private val fragmentCandidates: List<FinalMaskCandidate> by lazy {
        listOf(
            Triple("frag-tlshello-0-104-114", listOf("0", "104", "1"), listOf("114", "1")) to "0/1",
            Triple("frag-tlshello-6-98-114", listOf("6", "98", "1"), listOf("114", "1")) to "0/1",
            Triple("frag-tlshello-0-64-64", listOf("0", "64", "1"), listOf("64", "1")) to "0/1",
            Triple("frag-tlshello-1-80-80", listOf("0", "80", "1"), listOf("80", "1")) to "1/1",
            Triple("frag-tlshello-0-32-64", listOf("0", "32", "1"), listOf("64", "1")) to "0/2",
            Triple("frag-tlshello-0-94-104", listOf("0", "94", "1"), listOf("104", "1")) to "0/1",
            Triple("frag-tlshello-0-109-114", listOf("0", "109", "1"), listOf("114", "1")) to "0/1",
            Triple("frag-tlshello-0-128-128", listOf("0", "128", "1"), listOf("128", "1")) to "0/2",
        ).map { (spec, delays) ->
            val (id, firstLengths, secondLengths) = spec
            val (firstDelay, secondDelay) = delays.split('/')
            FinalMaskCandidate(
                id = id,
                title = "TLS Fragment ${firstLengths.joinToString("-")} → ${secondLengths.joinToString("-")} (d$firstDelay/$secondDelay)",
                detail = "Splits the TLS ClientHello (tlshello) and the next packet (1-1) to dodge SNI-based DPI.",
                kind = FinalMaskKind.TLS_FRAGMENT,
                finalMaskJson = doubleFragment(firstLengths, firstDelay, secondLengths, secondDelay),
            )
        }
    }

    private val noiseCandidates: List<FinalMaskCandidate> by lazy {
        listOf(
            Triple("noise-1200-1230", 1200 to 1230, 24) to Triple(28, 10, 6),
            Triple("noise-600-900", 600 to 900, 12) to Triple(16, 5, 5),
            Triple("noise-64-128", 64 to 128, 8) to Triple(8, 1, 3),
        ).map { (spec, numbers) ->
            val (id, range, count) = spec
            val (reset, delay, _) = numbers
            FinalMaskCandidate(
                id = id,
                title = "UDP Noise ${range.first}-${range.second} ×$count (delay $delay)",
                detail = "Adds random UDP padding noise before the QUIC handshake (Hysteria2).",
                kind = FinalMaskKind.UDP_NOISE,
                finalMaskJson = noiseJson(reset, count, "${range.first}-${range.second}", delay.toString()),
            )
        }
    }

    private val aetherFragmentCandidates: List<FinalMaskCandidate> by lazy {
        listOf(
            Triple("aether-frag-1-10", "1-10", "1"),
            Triple("aether-frag-16-32", "16-32", "1"),
            Triple("aether-frag-64-128", "64-128", "2"),
            Triple("aether-frag-100-200", "100-200", "5"),
            Triple("aether-frag-300-400", "300-400", "10"),
        ).map { (id, size, delay) ->
            FinalMaskCandidate(
                id = id,
                title = "Aether Fragment $size (delay $delay)",
                detail = "Splits the MASQUE-over-HTTP/2 ClientHello (Aether --fragment).",
                kind = FinalMaskKind.AETHER_FRAGMENT,
                aetherFragmentSize = size,
                aetherFragmentDelay = delay,
            )
        }
    }

    /** Every candidate, in display order. */
    fun allCandidates(): List<FinalMaskCandidate> =
        fragmentCandidates + noiseCandidates + aetherFragmentCandidates

    // ---------------------------------------------------------------------------------------------
    // Compatibility guard (2026 Iran network rule)
    // ---------------------------------------------------------------------------------------------

    private fun isAether(profile: ProfileItem): Boolean = profile.configType == EConfigType.AETHER

    private fun protocolName(profile: ProfileItem): String =
        if (isAether(profile)) {
            "AETHER/${AetherProtocol.fromString(profile.aetherProtocol).type}/${AetherTransport.fromString(profile.aetherTransport).type}"
        } else {
            profile.configType.name
        }

    private fun isTls(profile: ProfileItem): Boolean =
        profile.security.equals("tls", ignoreCase = true)

    private fun isReality(profile: ProfileItem): Boolean =
        profile.security.equals("reality", ignoreCase = true)

    /** Hysteria2, TUIC and MASQUE are QUIC/UDP based: TCP fragmentation would break their handshake. */
    private fun isQuicOrUdpProtocol(profile: ProfileItem): Boolean = when (profile.configType) {
        EConfigType.HYSTERIA2, EConfigType.HYSTERIA, EConfigType.MASQUE -> true
        EConfigType.AETHER -> AetherTransport.fromString(profile.aetherTransport) == AetherTransport.HTTP3
        else -> profile.configType.name == "TUIC"
    }

    private fun isHysteria2(profile: ProfileItem): Boolean =
        profile.configType == EConfigType.HYSTERIA2 || profile.configType == EConfigType.HYSTERIA

    private fun isQuicAlpnOrNetwork(profile: ProfileItem): Boolean {
        if (profile.alpn?.split(',')?.any { it.trim().startsWith("h3", ignoreCase = true) } == true) return true
        val network = profile.network.orEmpty().lowercase()
        return network == "kcp" || network == "quic"
    }

    private fun aetherFragmentEligible(profile: ProfileItem): Boolean {
        if (!isAether(profile)) return false
        val protocol = AetherProtocol.fromString(profile.aetherProtocol)
        val transport = AetherTransport.fromString(profile.aetherTransport)
        return protocol.overMasque && transport == AetherTransport.HTTP2
    }

    /** Whether [candidate] may be tested and applied to [profile]. */
    fun isCompatible(profile: ProfileItem, candidate: FinalMaskCandidate): Boolean =
        when (candidate.kind) {
            FinalMaskKind.TLS_FRAGMENT -> !isAether(profile) &&
                !isQuicOrUdpProtocol(profile) &&
                !isQuicAlpnOrNetwork(profile) &&
                isTls(profile) &&
                !isReality(profile)

            FinalMaskKind.UDP_NOISE -> isHysteria2(profile)

            FinalMaskKind.AETHER_FRAGMENT -> aetherFragmentEligible(profile)
        }

    /** The candidates this profile can be tested with, in display order. */
    fun candidatesFor(profile: ProfileItem): List<FinalMaskCandidate> =
        allCandidates().filter { isCompatible(profile, it) }

    /** The families left out for this profile, with the reason shown in the Finder. */
    fun skippedFor(profile: ProfileItem): List<SkippedMaskGroup> {
        val skipped = mutableListOf<SkippedMaskGroup>()
        if (profile.configType.name == "TUIC") {
            skipped += SkippedMaskGroup(
                "TLS Fragment",
                "TLS Fragment is skipped for TUIC: splitting its handshake breaks the connection."
            )
        } else if (isHysteria2(profile) || profile.configType == EConfigType.MASQUE) {
            skipped += SkippedMaskGroup(
                "TLS Fragment",
                "TLS Fragment is skipped for ${protocolName(profile)}: it breaks the QUIC/UDP handshake."
            )
            if (!isHysteria2(profile)) {
                skipped += SkippedMaskGroup(
                    "UDP Noise",
                    "UDP Noise presets are only offered for Hysteria2 profiles."
                )
            }
        } else if (isReality(profile)) {
            skipped += SkippedMaskGroup(
                "TLS Fragment",
                "TLS Fragment is skipped for REALITY: splitting the ClientHello breaks the REALITY handshake."
            )
        } else if (isAether(profile)) {
            if (!aetherFragmentEligible(profile)) {
                skipped += SkippedMaskGroup(
                    "Aether Fragment",
                    "Aether fragmentation applies to MASQUE over HTTP/2 only; this profile is " +
                        "${protocolName(profile)}. TCP Fragment finalMask is not applied to Aether profiles."
                )
            }
        } else if (isQuicAlpnOrNetwork(profile)) {
            skipped += SkippedMaskGroup(
                "TLS Fragment",
                "TLS Fragment applies to TCP/TLS connections; this profile uses QUIC/KCP."
            )
        } else if (!isTls(profile)) {
            skipped += SkippedMaskGroup(
                "TLS Fragment",
                "TLS Fragment needs a TLS profile; this one has no TLS security."
            )
        }
        return skipped
    }

    // ---------------------------------------------------------------------------------------------
    // Applying and ranking
    // ---------------------------------------------------------------------------------------------

    /**
     * The profile with [candidate] applied, as a copy: every other field stays exactly as it was, and an incompatible
     * candidate returns null so a breaking mask is never written.
     */
    fun applyCandidate(profile: ProfileItem, candidate: FinalMaskCandidate): ProfileItem? {
        if (!isCompatible(profile, candidate)) return null
        return when (candidate.kind) {
            FinalMaskKind.TLS_FRAGMENT, FinalMaskKind.UDP_NOISE ->
                profile.copy(finalMask = candidate.finalMaskJson)

            FinalMaskKind.AETHER_FRAGMENT ->
                profile.copy(
                    aetherFragment = true,
                    aetherFragmentSize = candidate.aetherFragmentSize,
                    aetherFragmentDelay = candidate.aetherFragmentDelay,
                )
        }
    }

    /** Reachable results fastest first; failed tests (delay < 0) last, in their tested order. */
    fun rank(results: List<FinalMaskResult>): List<FinalMaskResult> {
        val ok = results.filter { it.delayMillis >= 0L }.sortedBy { it.delayMillis }
        val failed = results.filter { it.delayMillis < 0L }
        return ok + failed
    }

    /** The fastest reachable result, or null when every test failed. */
    fun best(results: List<FinalMaskResult>): FinalMaskResult? =
        results.filter { it.delayMillis >= 0L }.minByOrNull { it.delayMillis }

    // ---------------------------------------------------------------------------------------------
    // History (per profile, redacted by construction) and text helpers
    // ---------------------------------------------------------------------------------------------

    fun historyEntry(candidate: FinalMaskCandidate, delayMillis: Long, savedAt: Long): FinalMaskHistoryEntry =
        FinalMaskHistoryEntry(
            candidateId = candidate.id,
            title = candidate.title,
            kind = candidate.kind.name,
            mask = candidate.finalMaskJson.orEmpty(),
            aetherFragmentSize = candidate.aetherFragmentSize.orEmpty(),
            aetherFragmentDelay = candidate.aetherFragmentDelay.orEmpty(),
            delayMillis = delayMillis,
            savedAt = savedAt,
        )

    fun candidateFromHistory(entry: FinalMaskHistoryEntry): FinalMaskCandidate {
        val kind = runCatching { FinalMaskKind.valueOf(entry.kind) }.getOrDefault(FinalMaskKind.TLS_FRAGMENT)
        return FinalMaskCandidate(
            id = entry.candidateId,
            title = entry.title,
            detail = "",
            kind = kind,
            finalMaskJson = entry.mask.takeIf { it.isNotBlank() },
            aetherFragmentSize = entry.aetherFragmentSize.takeIf { it.isNotBlank() },
            aetherFragmentDelay = entry.aetherFragmentDelay.takeIf { it.isNotBlank() },
        )
    }

    fun addHistory(
        entries: List<FinalMaskHistoryEntry>,
        entry: FinalMaskHistoryEntry,
        max: Int = MAX_HISTORY,
    ): List<FinalMaskHistoryEntry> =
        (listOf(entry) + entries.filterNot { it.candidateId == entry.candidateId && it.kind == entry.kind })
            .take(max)

    fun encodeHistory(entries: List<FinalMaskHistoryEntry>): String = JsonUtil.toJson(entries)

    fun decodeHistory(text: String?): List<FinalMaskHistoryEntry> {
        if (text.isNullOrBlank()) return emptyList()
        return try {
            JsonUtil.fromJson(text, Array<FinalMaskHistoryEntry>::class.java)?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    /**
     * Hides the profile's sensitive details (server address, password, keys) in any text built for copying or
     * showing outside the app. History entries never contain them in the first place; this is the belt-and-braces
     * guard for free-form text.
     */
    fun redactProfileSecrets(text: String, profile: ProfileItem): String {
        val secrets = listOf(
            profile.server,
            profile.password,
            profile.username,
            profile.publicKey,
            profile.shortId,
            profile.secretKey,
            profile.preSharedKey,
        ).filter { !it.isNullOrBlank() && it.length >= 3 }
            .distinct()
            .sortedByDescending { it!!.length }
        var redacted = text
        for (secret in secrets) {
            redacted = redacted.replace(secret!!, "[hidden]")
        }
        return redacted
    }
}

/**
 * Runs the candidates one at a time, reporting progress and the best result so far, and stops between candidates
 * when cancelled. The measurement itself is supplied by the caller (the existing delay tester in production).
 */
class FinalMaskSearchSession(
    private val candidates: List<FinalMaskCandidate>,
    private val measure: suspend (FinalMaskCandidate) -> Long,
    private val onProgress: (tested: Int, total: Int, best: FinalMaskResult?) -> Unit = { _, _, _ -> },
) {
    @Volatile
    private var cancelled = false

    private val collected = mutableListOf<FinalMaskResult>()
    private var bestSoFar: FinalMaskResult? = null

    val isCancelled: Boolean get() = cancelled

    fun cancel() {
        cancelled = true
    }

    suspend fun run(): List<FinalMaskResult> {
        val total = candidates.size
        var tested = 0
        for (candidate in candidates) {
            if (cancelled) break
            val delay = measure(candidate)
            if (cancelled) break
            tested++
            val result = FinalMaskResult(candidate, delay)
            collected += result
            if (delay >= 0L && (bestSoFar == null || delay < bestSoFar!!.delayMillis)) {
                bestSoFar = result
            }
            onProgress(tested, total, bestSoFar)
        }
        return FinalMaskFinder.rank(collected.toList())
    }
}
