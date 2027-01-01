package com.v2ray.ang.handler

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** One copyable/applyable item of a rescue section. [kind] is empty for a plain copy item. */
data class SurvivalItem(
    val label: String,
    val value: String,
    val note: String = "",
    val kind: String = "",
)

/**
 * SaeidPG 2.4.9-Spg16: one previous entry kept in a section's collapsed history drawer — same shape as a current
 * item plus the timestamp it was last seen. Capped at [SurvivalBundleCodec.MAX_HISTORY_PER_SECTION] unique values
 * per section so the encrypted bundle stays lightweight.
 */
data class SurvivalHistoryItem(
    val label: String,
    val value: String,
    val note: String = "",
    val kind: String = "",
    val lastSeenAt: String = "",
)

/** One rescue section: a title, an optional note/warning and its copyable items, linked to a guide anchor. */
data class SurvivalSection(
    val id: String,
    val title: String,
    val note: String = "",
    val warn: String = "",
    val guideAnchor: String = "",
    val items: List<SurvivalItem> = emptyList(),
    val history: List<SurvivalHistoryItem> = emptyList(),
)

/** The data-first part of the bundle that the Rescue Tools page renders (no HTML). */
data class SurvivalRescueData(val sections: List<SurvivalSection> = emptyList())

/**
 * SaeidPG 2.4.9-Spg16: the decrypted live survival bundle schema (`schema: 1`).
 *
 * - [bundleVersion] is a monotonic integer used for anti-rollback: a bundle older than the last accepted one is
 *   refused and never overwrites the cached copy.
 * - [guideHtml] is the optional full guide document; when present, the offline guide screen shows it instead of the
 *   bundled asset, so the guide updates without shipping a new APK. It is always loaded into the same network-sealed
 *   WebView.
 */
data class SurvivalBundle(
    val schema: Int,
    val bundleVersion: Int,
    val updatedAt: String,
    val title: String,
    val guideVersion: String,
    val rescueData: SurvivalRescueData,
    val guideHtml: String? = null,
)

/** Pure validator/parser of the decrypted bundle JSON (unit-tested; no Android or network access). */
object SurvivalBundleCodec {

    const val SUPPORTED_SCHEMA = 1
    const val MAX_GUIDE_HTML_CHARS = 2_500_000
    const val MAX_SECTIONS = 40
    const val MAX_ITEMS_PER_SECTION = 250
    const val MAX_HISTORY_PER_SECTION = 25
    const val MAX_VALUE_CHARS = 4096
    const val MAX_LABEL_CHARS = 300
    const val MAX_NOTE_CHARS = 2000

    /** Kinds that SaeidPG can apply natively (selection/fill only, never auto-connect). */
    val NATIVE_KINDS: Set<String> = setOf(
        "clean_ip",
        "sni",
        "warp_masque_h3_1",
        "warp_masque_h3_2",
        "warp_wireguard",
    )

    /** Kinds kept from the bundle; anything else becomes a plain copy item. */
    private val KNOWN_KINDS: Set<String> = NATIVE_KINDS + setOf("resolver", "psiphon_proxy", "url")

    fun parse(json: String?): SurvivalBundle? {
        if (json.isNullOrBlank()) return null
        val root = try {
            JsonParser.parseString(json)
        } catch (_: Exception) {
            return null
        }
        if (root == null || !root.isJsonObject) return null
        return parseObject(root.asJsonObject)
    }

    fun parseBytes(bytes: ByteArray?): SurvivalBundle? {
        if (bytes == null || bytes.isEmpty()) return null
        return try {
            parse(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    private fun parseObject(obj: JsonObject): SurvivalBundle? {
        val schema = int(obj.get("schema")) ?: return null
        if (schema != SUPPORTED_SCHEMA) return null
        val bundleVersion = int(obj.get("bundleVersion")) ?: return null
        if (bundleVersion < 1) return null
        val updatedAt = str(obj.get("updatedAt")).trim()
        if (updatedAt.isEmpty() || updatedAt.length > 80) return null
        val title = str(obj.get("title")).trim().take(MAX_LABEL_CHARS).ifEmpty { "SaeidPG Survival Bundle" }
        val guideVersion = str(obj.get("guideVersion")).trim().take(80)
        val rescueData = rescueData(obj.get("rescueData"))
        val guideHtml = str(obj.get("guideHtml")).trim().takeIf {
            it.isNotEmpty() && it.length <= MAX_GUIDE_HTML_CHARS
        }
        if (rescueData.sections.isEmpty() && guideHtml == null) return null
        return SurvivalBundle(
            schema = schema,
            bundleVersion = bundleVersion,
            updatedAt = updatedAt,
            title = title,
            guideVersion = guideVersion,
            rescueData = rescueData,
            guideHtml = guideHtml,
        )
    }

    private fun rescueData(element: JsonElement?): SurvivalRescueData {
        val obj = element?.takeIf { it.isJsonObject }?.asJsonObject ?: return SurvivalRescueData()
        val array = obj.get("sections")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return SurvivalRescueData()
        val out = mutableListOf<SurvivalSection>()
        for (item in array) {
            if (out.size >= MAX_SECTIONS) break
            val sec = item.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val id = sanitizeId(str(sec.get("id")))
            val title = str(sec.get("title")).trim().take(MAX_LABEL_CHARS)
            if (id.isEmpty() || title.isEmpty()) continue
            if (out.any { it.id == id }) continue
            val currentItems = items(sec.get("items"))
            out += SurvivalSection(
                id = id,
                title = title,
                note = cleanText(str(sec.get("note")), MAX_NOTE_CHARS),
                warn = cleanText(str(sec.get("warn")), MAX_NOTE_CHARS),
                guideAnchor = sanitizeId(str(sec.get("guideAnchor"))),
                items = currentItems,
                history = history(sec.get("history"), currentItems),
            )
        }
        return SurvivalRescueData(out)
    }

    private fun items(element: JsonElement?): List<SurvivalItem> {
        val array = element?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val out = mutableListOf<SurvivalItem>()
        for (row in array) {
            if (out.size >= MAX_ITEMS_PER_SECTION) break
            val obj = row.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val value = cleanValue(str(obj.get("value")))
            if (value.isEmpty()) continue
            val rawKind = str(obj.get("kind")).trim().lowercase()
            out += SurvivalItem(
                label = cleanText(str(obj.get("label")), MAX_LABEL_CHARS),
                value = value,
                note = cleanText(str(obj.get("note")), MAX_NOTE_CHARS),
                kind = if (rawKind in KNOWN_KINDS) rawKind else "",
            )
        }
        return out
    }

    /**
     * SaeidPG 2.4.9-Spg16: optional per-section history. Values that are already current items are skipped, duplicates
     * by value keep the first (newest-first) row, malformed rows are skipped individually and the list is capped at
     * [MAX_HISTORY_PER_SECTION]. A section without `history` simply gets an empty list.
     */
    private fun history(element: JsonElement?, currentItems: List<SurvivalItem>): List<SurvivalHistoryItem> {
        val array = element?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        val current = currentItems.map { it.value }.toSet()
        val seen = HashSet<String>(current)
        val out = mutableListOf<SurvivalHistoryItem>()
        for (row in array) {
            if (out.size >= MAX_HISTORY_PER_SECTION) break
            val obj = row.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            val value = cleanValue(str(obj.get("value")))
            if (value.isEmpty() || !seen.add(value)) continue
            val rawKind = str(obj.get("kind")).trim().lowercase()
            out += SurvivalHistoryItem(
                label = cleanText(str(obj.get("label")), MAX_LABEL_CHARS),
                value = value,
                note = cleanText(str(obj.get("note")), MAX_NOTE_CHARS),
                kind = if (rawKind in KNOWN_KINDS) rawKind else "",
                lastSeenAt = cleanText(str(obj.get("lastSeenAt")), 40),
            )
        }
        return out
    }

    private fun sanitizeId(raw: String): String =
        raw.trim().lowercase().filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(64)

    /** Strips control characters (except newline/tab) so a bundle value can never confuse the page. */
    private fun cleanValue(raw: String): String =
        raw.trim().filter { it == '\n' || it == '\t' || !it.isISOControl() }.take(MAX_VALUE_CHARS)

    private fun cleanText(raw: String, max: Int): String =
        raw.trim().filter { it == '\n' || !it.isISOControl() }.take(max)

    private fun int(element: JsonElement?): Int? =
        element?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let {
            runCatching { it.asInt }.getOrNull()
        }

    private fun str(element: JsonElement?): String =
        element?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()

    /**
     * SaeidPG 2.4.9-Spg17: splits [json] into pieces of at most [maxChars] UTF-16 units for the WebView hand-over
     * (`SpgChunk` … `SpgApplyChunks`) without ever cutting a surrogate pair in half. A live `bundleVersion: 2`
     * rescue payload (dozens of kilobytes of resolvers and configs) travels in a few bounded pieces instead of
     * one huge script, and joining the pieces gives back exactly [json].
     */
    fun chunkForWebView(json: String, maxChars: Int = 48_000): List<String> {
        if (json.isEmpty()) return emptyList()
        val size = if (maxChars <= 0) json.length else maxChars
        val out = ArrayList<String>((json.length / size) + 1)
        var start = 0
        while (start < json.length) {
            var end = minOf(json.length, start + size)
            // Never split a surrogate pair: back off one unit when the cut lands between high and low.
            if (end < json.length && end > start + 1 && Character.isHighSurrogate(json[end - 1])) end -= 1
            out += json.substring(start, end)
            start = end
        }
        return out
    }

    /**
     * The bundle as JSON for the Rescue Tools page (`window.SpgApplyBundle`): metadata + `rescueData` only — never
     * `guideHtml`, which can be hundreds of kilobytes and is not needed by the data-first page.
     */
    fun toRescueJson(bundle: SurvivalBundle): String {
        val root = JsonObject()
        root.addProperty("schema", bundle.schema)
        root.addProperty("bundleVersion", bundle.bundleVersion)
        root.addProperty("updatedAt", bundle.updatedAt)
        root.addProperty("title", bundle.title)
        root.addProperty("guideVersion", bundle.guideVersion)
        val data = JsonObject()
        val sections = JsonArray()
        for (sec in bundle.rescueData.sections) {
            val s = JsonObject()
            s.addProperty("id", sec.id)
            s.addProperty("title", sec.title)
            if (sec.note.isNotEmpty()) s.addProperty("note", sec.note)
            if (sec.warn.isNotEmpty()) s.addProperty("warn", sec.warn)
            if (sec.guideAnchor.isNotEmpty()) s.addProperty("guideAnchor", sec.guideAnchor)
            val items = JsonArray()
            for (item in sec.items) {
                val i = JsonObject()
                i.addProperty("label", item.label)
                i.addProperty("value", item.value)
                if (item.note.isNotEmpty()) i.addProperty("note", item.note)
                if (item.kind.isNotEmpty()) i.addProperty("kind", item.kind)
                items.add(i)
            }
            s.add("items", items)
            if (sec.history.isNotEmpty()) {
                val history = JsonArray()
                for (h in sec.history) {
                    val o = JsonObject()
                    o.addProperty("label", h.label)
                    o.addProperty("value", h.value)
                    if (h.note.isNotEmpty()) o.addProperty("note", h.note)
                    if (h.kind.isNotEmpty()) o.addProperty("kind", h.kind)
                    if (h.lastSeenAt.isNotEmpty()) o.addProperty("lastSeenAt", h.lastSeenAt)
                    history.add(o)
                }
                s.add("history", history)
            }
            sections.add(s)
        }
        data.add("sections", sections)
        root.add("rescueData", data)
        return root.toString()
    }
}

/**
 * SaeidPG 2.4.9-Spg17: what a scanned family onboarding QR carries — the family passphrase and the optional Tier-3
 * custom mirror URL (only when it is a valid https URL).
 */
data class SurvivalOnboardingPayload(
    val passphrase: String,
    val customUrl: String? = null,
)

/**
 * SaeidPG 2.4.9-Spg16: the offline family onboarding QR payload — the passphrase and the tier URLs so a family
 * member can scan once with zero typos. Pure builder (unit-tested); the QR is generated strictly on-device and its
 * payload is never logged, stored in the repository or sent anywhere.
 *
 * SaeidPG 2.4.9-Spg17: [parseQrPayload] reads such a QR on the receiving phone (`Show settings QR` here →
 * `Scan settings QR` there), accepting only this app's own onboarding payload.
 */
object SurvivalOnboarding {

    const val TYPE = "survival-onboarding"
    const val MAX_PAYLOAD_CHARS = 4096
    const val MAX_PASSPHRASE_CHARS = 256

    /**
     * Compact JSON payload for the QR. Tier 3 is included only when [customUrl] is a valid https mirror URL.
     * Returns null when there is no passphrase (the QR must never be shown before unlocking).
     */
    fun qrPayload(passphrase: String?, customUrl: String?, tier1: String, tier2: String): String? {
        val pass = passphrase?.takeIf { it.isNotBlank() } ?: return null
        val root = JsonObject()
        root.addProperty("app", "SaeidPG")
        root.addProperty("type", TYPE)
        root.addProperty("v", 1)
        root.addProperty("passphrase", pass)
        root.addProperty("tier1", tier1)
        root.addProperty("tier2", tier2)
        SurvivalBundleRunner.validCustomMirrorUrl(customUrl)?.let { root.addProperty("tier3", it) }
        return root.toString()
    }

    /**
     * Reads a scanned QR back into [SurvivalOnboardingPayload]: only JSON with `type: "survival-onboarding"` and a
     * non-blank passphrase is accepted. The optional mirror URL is taken from `tier3` (or `customUrl` as an alias)
     * and only when it is a valid https URL; anything else — an ordinary v2ray config QR, broken JSON, another app's
     * payload — returns null. Pure and unit-tested.
     */
    fun parseQrPayload(raw: String?): SurvivalOnboardingPayload? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        if (text.length > MAX_PAYLOAD_CHARS) return null
        val root = runCatching { JsonParser.parseString(text) }.getOrNull()
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return null
        val type = root.get("type")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        if (type != TYPE) return null
        val passphrase = root.get("passphrase")
            ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= MAX_PASSPHRASE_CHARS }
            ?: return null
        val tier3 = root.get("tier3")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        val alias = root.get("customUrl")?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
        val customUrl = SurvivalBundleRunner.validCustomMirrorUrl(tier3)
            ?: SurvivalBundleRunner.validCustomMirrorUrl(alias)
        return SurvivalOnboardingPayload(passphrase = passphrase, customUrl = customUrl)
    }
}
