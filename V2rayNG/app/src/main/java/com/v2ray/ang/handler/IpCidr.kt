package com.v2ray.ang.handler

import java.math.BigInteger
import java.util.Random

/** SaeidPG 2.4.9-Spg6: the address family of a scanned clean IP. */
enum class IpFamily(val label: String, val bits: Int) {
    V4("v4", 32),
    V6("v6", 128);

    companion object {
        /** The family of an IP literal: IPv6 when it contains a colon, IPv4 otherwise. */
        fun of(ip: String): IpFamily = if (ip.contains(':')) V6 else V4
    }
}

/**
 * SaeidPG 2.4.9-Spg6: a parsed CIDR range (`104.16.0.0/13`, `2606:4700::/32`) of an IPv4 or IPv6 address
 * space, with deterministic sampling of a bounded number of candidate hosts inside it. Pure JVM — the scanner
 * samples a handful of addresses per Cloudflare range instead of walking all 2^(32-p) of them.
 */
data class IpCidr(val family: IpFamily, val base: BigInteger, val prefixBits: Int) {

    /** How many addresses the range covers: 2^(bits - prefixBits). */
    val addressCount: BigInteger get() = BigInteger.ONE.shiftLeft(family.bits - prefixBits)

    /** Whether [ip] is a valid literal of this family and falls inside the range. */
    fun contains(ip: String): Boolean {
        val value = parseAddress(ip, family) ?: return false
        if (value < base) return false
        return value < base + addressCount
    }

    /**
     * Picks up to [count] distinct candidate hosts of the range with [random]. The network and broadcast
     * addresses of an IPv4 range with at least 4 hosts are skipped; a /31, /32 (or an IPv6 range) keeps all of
     * its addresses. The random stream for a range is [random], so a fixed seed makes the sample reproducible.
     */
    fun sample(count: Int, random: Random): List<String> {
        if (count <= 0) return emptyList()
        val usableStart: BigInteger
        val usableCount: BigInteger
        if (family == IpFamily.V4 && prefixBits <= 30) {
            usableStart = BigInteger.ONE
            usableCount = addressCount.subtract(BigInteger.valueOf(2))
        } else {
            usableStart = BigInteger.ZERO
            usableCount = addressCount
        }
        if (usableCount.signum() <= 0) return emptyList()
        val wanted = minOf(count.toLong(), usableCount.min(BigInteger.valueOf(count.toLong())).toLong()).toInt()
        val taken = LinkedHashSet<BigInteger>()
        val attempts = wanted * 8 + 8
        var tries = 0
        while (taken.size < wanted && tries < attempts) {
            tries++
            val offset = if (usableCount.bitLength() <= 62) {
                val bound = usableCount.toLong()
                BigInteger.valueOf((random.nextDouble() * bound).toLong().coerceIn(0, bound - 1))
            } else {
                BigInteger(usableCount.bitLength() + 1, random).mod(usableCount)
            }
            taken.add(base + usableStart + offset)
        }
        // A tiny range (or an exhausted random sample) falls back to the first free addresses in order.
        var cursor = BigInteger.ZERO
        while (taken.size < wanted && cursor < usableCount) {
            taken.add(base + usableStart + cursor)
            cursor += BigInteger.ONE
        }
        return taken.map { formatAddress(it, family) }
    }

    companion object {
        /**
         * Parses `address/prefix` (prefix optional: a bare address is a /32 or /128). Returns null for
         * anything that is not a valid IPv4 or IPv6 literal with a prefix in range.
         */
        fun parse(cidr: String?): IpCidr? {
            val text = cidr?.trim() ?: return null
            if (text.isEmpty() || text.contains('[') || text.contains(']') || text.contains('%')) return null
            val slash = text.indexOf('/')
            val addressText = (if (slash >= 0) text.substring(0, slash) else text).trim()
            val prefix = if (slash >= 0) {
                val raw = text.substring(slash + 1).trim()
                if (raw.isEmpty() || raw.length > 3 || !raw.all { it in '0'..'9' }) return null
                if (raw.length > 1 && raw.startsWith("0")) return null
                raw.toInt()
            } else -1
            val isV6 = addressText.contains(':')
            val family = if (isV6) IpFamily.V6 else IpFamily.V4
            val bits = family.bits
            val prefixBits = if (prefix < 0) bits else prefix
            if (prefixBits !in 0..bits) return null
            val value = parseAddress(addressText, family) ?: return null
            val mask = if (prefixBits == 0) BigInteger.ZERO else BigInteger.ONE.shiftLeft(bits).subtract(BigInteger.ONE)
                .xor(BigInteger.ONE.shiftLeft(bits - prefixBits).subtract(BigInteger.ONE))
            return IpCidr(family, value.and(mask), prefixBits)
        }
    }
}

/** SaeidPG 2.4.9-Spg6: the candidate list of one scan, built from the curated CIDR lists. */
object CleanIpCandidates {

    /**
     * Samples `perCidr` hosts from each valid IPv4 and IPv6 CIDR (IPv4 ranges first), deduplicates them and
     * caps the whole list at [maxTotal]. The order is stable for a fixed [seed], which keeps scans and tests
     * reproducible while a fresh seed varies which hosts each scan tries.
     */
    fun build(
        ipv4Cidrs: List<String>,
        ipv6Cidrs: List<String>,
        perCidr: Int = 4,
        maxTotal: Int = 120,
        seed: Long = 0L,
    ): List<String> {
        if (perCidr <= 0 || maxTotal <= 0) return emptyList()
        val out = LinkedHashSet<String>()
        fun addAll(cidrs: List<String>) {
            cidrs.forEach { raw ->
                val cidr = IpCidr.parse(raw) ?: return@forEach
                val random = Random(seed xor raw.hashCode().toLong() xor cidr.family.ordinal.toLong())
                cidr.sample(perCidr, random).forEach { ip ->
                    if (out.size < maxTotal) out.add(ip)
                }
            }
        }
        addAll(ipv4Cidrs)
        addAll(ipv6Cidrs)
        return out.toList()
    }
}

private val IPV4_PATTERN = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

/** Parses an IPv4 or IPv6 literal of [family] to its unsigned integer value; null when invalid. */
internal fun parseAddress(text: String, family: IpFamily): BigInteger? = when (family) {
    IpFamily.V4 -> {
        val match = IPV4_PATTERN.matchEntire(text) ?: return null
        var value = BigInteger.ZERO
        for (i in 1..4) {
            val part = match.groupValues[i]
            if (part.length > 1 && part.startsWith("0")) return null
            val octet = part.toIntOrNull() ?: return null
            if (octet !in 0..255) return null
            value = value.shiftLeft(8).or(BigInteger.valueOf(octet.toLong()))
        }
        value
    }

    IpFamily.V6 -> {
        val groups = parseIpv6Groups(text) ?: return null
        var value = BigInteger.ZERO
        groups.forEach { group ->
            value = value.shiftLeft(16).or(BigInteger.valueOf(group.toLong()))
        }
        value
    }
}

/** Expands an IPv6 literal to its 8 16-bit groups (handles `::` and a dotted IPv4 tail); null when invalid. */
internal fun parseIpv6Groups(text: String): List<Int>? {
    if (text.isEmpty() || text.contains('[') || text.contains(']') || text.contains('%')) return null
    val firstDouble = text.indexOf("::")
    if (firstDouble >= 0 && text.indexOf("::", firstDouble + 2) >= 0) return null
    val compressed = firstDouble >= 0
    val headText = if (compressed) text.substring(0, firstDouble) else text
    val tailText = if (compressed) text.substring(firstDouble + 2) else ""
    if (headText.startsWith(":") || headText.endsWith(":") || tailText.startsWith(":") || tailText.endsWith(":")) return null
    if (!compressed && (text.startsWith(":") || text.endsWith(":"))) return null

    fun expand(part: String, allowV4Tail: Boolean): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val tokens = part.split(":")
        val out = ArrayList<Int>()
        tokens.forEachIndexed { index, token ->
            if (token.isEmpty()) return null
            if (token.contains('.')) {
                if (!allowV4Tail || index != tokens.lastIndex) return null
                val v4 = parseAddress(token, IpFamily.V4) ?: return null
                val hi = v4.shiftRight(16).toInt() and 0xFFFF
                val lo = v4.toInt() and 0xFFFF
                out.add(hi)
                out.add(lo)
            } else {
                if (token.length > 4) return null
                if (token.any { it.digitToIntOrNull(16) == null }) return null
                out.add(token.toInt(16))
            }
        }
        return out
    }

    val head = expand(headText, allowV4Tail = !compressed) ?: return null
    val tail = expand(tailText, allowV4Tail = compressed) ?: return null
    return if (compressed) {
        val missing = 8 - (head.size + tail.size)
        if (missing < 1) return null
        head + List(missing) { 0 } + tail
    } else {
        val all = head + tail
        if (all.size != 8) return null
        all
    }
}

/** Formats a 32-bit IPv4 value as dotted decimal. */
internal fun formatIpv4(value: BigInteger): String {
    val v = value.toLong() and 0xFFFFFFFFL
    return "${(v ushr 24) and 0xFF}.${(v ushr 16) and 0xFF}.${(v ushr 8) and 0xFF}.${v and 0xFF}"
}

/** Formats a 128-bit IPv6 value in compressed form (longest run of zero groups becomes `::`). */
internal fun formatIpv6(value: BigInteger): String {
    val groups = IntArray(8) { i -> value.shiftRight((7 - i) * 16).toInt() and 0xFFFF }
    var bestStart = -1
    var bestLen = 0
    var i = 0
    while (i < 8) {
        if (groups[i] == 0) {
            var j = i
            while (j < 8 && groups[j] == 0) j++
            if (j - i > bestLen) {
                bestLen = j - i
                bestStart = i
            }
            i = j
        } else {
            i++
        }
    }
    if (bestLen < 2) return groups.joinToString(":") { it.toString(16) }
    val left = groups.take(bestStart).joinToString(":") { it.toString(16) }
    val right = groups.drop(bestStart + bestLen).joinToString(":") { it.toString(16) }
    return "$left::$right"
}

/** Formats an address value back to its family's literal. */
internal fun formatAddress(value: BigInteger, family: IpFamily): String = when (family) {
    IpFamily.V4 -> formatIpv4(value)
    IpFamily.V6 -> formatIpv6(value)
}
