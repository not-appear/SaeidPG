package com.v2ray.ang.handler

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.dto.entities.ProfileItem
import java.util.Locale

/**
 * One row of a SaeidP SQLite table: its columns by name. Lookups are case-insensitive (SQLite-net
 * writes the C# property names, e.g. `Remarks`), a column missing from an older database reads as
 * null, and a column the importer does not know is ignored.
 */
class SaeidPRow(values: Map<String, Any?>) {
    private val cells: Map<String, Any?> = HashMap<String, Any?>(values.size * 2).apply {
        values.forEach { (key, value) -> put(key.lowercase(Locale.ROOT), value) }
    }

    fun value(name: String): Any? = cells[name.lowercase(Locale.ROOT)]

    /** The value as a string exactly as stored (for passwords, keys, paths), or null. */
    fun string(name: String): String? = when (val value = value(name)) {
        null -> null
        is String -> value
        is ByteArray -> null
        else -> value.toString()
    }

    /** The value as a trimmed string, null when blank or absent (for enums, labels, addresses). */
    fun trimmed(name: String): String? = string(name)?.trim()?.ifEmpty { null }

    fun long(name: String): Long? = when (val value = value(name)) {
        null -> null
        is Number -> value.toLong()
        is Boolean -> if (value) 1L else 0L
        is String -> value.trim().toLongOrNull() ?: value.trim().toDoubleOrNull()?.toLong()
        else -> null
    }

    fun int(name: String): Int? = long(name)?.toInt()

    fun bool(name: String): Boolean? = when (val value = value(name)) {
        null -> null
        is Boolean -> value
        is Number -> value.toLong() != 0L
        is String -> when (value.trim().lowercase(Locale.ROOT)) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            else -> null
        }
        else -> null
    }
}

/** The parsed tables and files of a SaeidP backup, as the parser reads them. */
interface SaeidPBackupSource {
    fun rows(table: String): List<SaeidPRow>
    fun configJson(): String?
    fun file(relativePath: String): ByteArray?
    /** Relative paths (e.g. `aether/aether.toml`) directly inside [folder] (`aether`). */
    fun filesIn(folder: String): List<String>
}

/** A SaeidP `SubItem` row (a subscription or a local group). */
data class SaeidPSub(
    val id: String,
    val remarks: String,
    val url: String,
    val enabled: Boolean,
    val userAgent: String?,
    val filter: String?,
    val requestHeaders: String?,
    val overrideAddress: String?,
    val overridePort: Int?,
    val autoUpdateIntervalMinutes: Long?,
    val updateTimeMillis: Long?,
    val prevProfile: String?,
    val nextProfile: String?,
    val cfDialModeEnabled: Boolean,
    val cfDialModeMode: String?,
    val cfDialModeIpv6: String?,
    val cfDialModeIpv4: String?,
    val cfDialModeDomain: String?,
    val categoryName: String?,
    val isGroup: Boolean,
    val sort: Int,
)

/** A profile mapped to the phone's model, with the SaeidP group id it belongs to (empty = ungrouped). */
data class SaeidPMappedProfile(
    val indexId: String,
    val subId: String,
    val kind: String,
    val profile: ProfileItem,
    val rawConfig: String?,
)

data class SaeidPSkippedProfile(
    val indexId: String,
    val subId: String,
    val remarks: String,
    val kind: String,
    val reason: String,
)

data class SaeidPConfigInfo(
    val iranPresetPresent: Boolean,
    val iranPresetEnabled: Boolean?,
    val directExceptionsPresent: Boolean,
    val directExceptionsEnabled: Boolean,
    val directExceptionsRaw: List<String>,
)

/** Everything an import of one SaeidP backup can bring over. */
data class SaeidPBackupData(
    val subs: List<SaeidPSub>,
    val profiles: List<SaeidPMappedProfile>,
    val skipped: List<SaeidPSkippedProfile>,
    val routingRules: List<RulesetItem>,
    val routingSourceName: String?,
    val directExceptions: List<String>,
    val directExceptionsInvalid: Int,
    val directExceptionsPresent: Boolean,
    val directExceptionsEnabled: Boolean,
    val iranPresetPresent: Boolean,
    val iranPresetTargetMode: String?,
    val aetherKeyFiles: Map<String, ByteArray>,
    val warnings: List<String>,
)

/** Reads `guiNConfig.json` (PascalCase `Config` of SaeidP): the Iran preset flag and the Own List. */
object SaeidPConfigJson {

    fun parse(text: String?): SaeidPConfigInfo {
        val root = text?.takeIf { it.isNotBlank() }
            ?.let { runCatching { JsonParser.parseString(it) }.getOrNull() }
            ?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return SaeidPConfigInfo(false, null, false, true, emptyList())

        val smart = root.field("SmartItem")?.takeIf { it.isJsonObject }?.asJsonObject
        val iranField = smart?.field("IranPresetEnabled")
        val iranPresent = iranField != null
        val iranEnabled = iranField?.let { boolOf(it) }

        val direct = root.field("DirectExceptionsItem")?.takeIf { it.isJsonObject }?.asJsonObject
        val directPresent = direct != null
        val directEnabled = direct?.field("Enabled")?.let { boolOf(it) } ?: true
        val entries = direct?.field("Entries")?.takeIf { it.isJsonArray }?.asJsonArray
            ?.mapNotNull { element -> element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString }
            ?: emptyList()
        return SaeidPConfigInfo(iranPresent, iranEnabled, directPresent, directEnabled, entries)
    }
}

/** Internal JSON helpers: SaeidP writes PascalCase, some templates use lower-case keys, so keys match case-insensitively. */
internal fun JsonObject.field(name: String): JsonElement? =
    entrySet().firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

internal fun JsonElement?.textOrNull(): String? =
    this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

internal fun JsonElement?.boolValue(): Boolean? = when {
    this == null || !isJsonPrimitive -> null
    asJsonPrimitive.isBoolean -> asBoolean
    asJsonPrimitive.isString -> when (asString.trim().lowercase(Locale.ROOT)) {
        "true", "1" -> true
        "false", "0" -> false
        else -> null
    }
    asJsonPrimitive.isNumber -> asNumber.toLong() != 0L
    else -> null
}

private fun boolOf(element: JsonElement): Boolean? = element.boolValue()

/** A JSON object as a case-insensitive key -> value map (empty for null, blank or non-object text). */
internal fun parseJsonObjectMap(text: String?): Map<String, JsonElement> {
    if (text.isNullOrBlank()) return emptyMap()
    val element = runCatching { JsonParser.parseString(text) }.getOrNull() ?: return emptyMap()
    if (!element.isJsonObject) return emptyMap()
    val map = HashMap<String, JsonElement>()
    for ((key, value) in element.asJsonObject.entrySet()) {
        map[key.lowercase(Locale.ROOT)] = value
    }
    return map
}

internal fun Map<String, JsonElement>.entryObject(name: String): Map<String, JsonElement>? {
    val element = this[name.lowercase(Locale.ROOT)] ?: return null
    if (!element.isJsonObject) return null
    val map = HashMap<String, JsonElement>()
    for ((key, value) in element.asJsonObject.entrySet()) {
        map[key.lowercase(Locale.ROOT)] = value
    }
    return map
}

internal fun Map<String, JsonElement>.str(name: String): String? =
    this[name.lowercase(Locale.ROOT)]?.textOrNull()?.takeIf { it.isNotBlank() }

internal fun Map<String, JsonElement>.bool(name: String): Boolean? =
    this[name.lowercase(Locale.ROOT)]?.boolValue()

internal fun Map<String, JsonElement>.int(name: String): Int? = when (val element = this[name.lowercase(Locale.ROOT)]) {
    null -> null
    else -> when {
        element.isJsonPrimitive && element.asJsonPrimitive.isNumber -> element.asNumber.toInt()
        element.isJsonPrimitive && element.asJsonPrimitive.isString -> element.asString.trim().toIntOrNull()
        else -> null
    }
}

/**
 * SaeidPG 2.4.9-Spg11: reads the SaeidP tables and config into [SaeidPBackupData]. Pure logic over
 * [SaeidPBackupSource] (rows and files), so the whole mapping is unit-tested on the JVM; the
 * SQLite/ZIP side lives in [AndroidSaeidPBackupReader].
 */
object SaeidPBackupParser {

    /** SaeidP's `SmartLogic.IranPresetRoutingRemarks` / `GlobalRoutingRemarks` in guiNDB.db. */
    const val IRAN_PRESET_ROUTING_REMARKS = "SaeidP ایران مستقیم (Iran preset)"
    const val GLOBAL_ROUTING_REMARKS = "SaeidP مستقیم (پیش‌فرض)"

    /** The Aether key files of `guiConfigs/aether/` that AetherIdentityManager also owns on Android. */
    val AETHER_KEY_FILES: Set<String> = setOf(
        "aether.toml",
        "aether-masque.toml",
        "aether-masque-secondary.toml",
        "aether-wg.toml",
        "aether-wg-secondary.toml",
        "aether-masque-gool.toml",
    )

    private const val MAX_KEY_FILE_BYTES = 256 * 1024
    private const val MAX_CUSTOM_FILE_BYTES = 4 * 1024 * 1024
    private val ALLOWED_ROUTING_TAGS = setOf("proxy", "direct", "block")

    fun parse(source: SaeidPBackupSource): SaeidPBackupData {
        val warnings = ArrayList<String>()

        val categoryNames = source.rows("SubCategoryItem").mapNotNull { row ->
            val id = row.trimmed("Id") ?: return@mapNotNull null
            val name = row.trimmed("Name") ?: return@mapNotNull null
            id to name
        }.toMap()

        val subs = source.rows("SubItem").mapNotNull { parseSub(it, categoryNames) }
            .sortedBy { it.sort }
        val subIds = subs.mapTo(HashSet()) { it.id }

        // Custom config files of CUSTOM profiles are read relative to guiConfigs; the file name may be
        // at the root (newer SaeidP: `<guid>.json`) or under custom/.
        fun customFile(address: String): String? {
            val normalized = SaeidPBackupLayout.normalize(address) ?: return null
            val base = normalized.substringAfterLast('/')
            val candidates = listOf(normalized, "custom/$base", base).distinct()
            for (candidate in candidates) {
                val bytes = source.file(candidate) ?: continue
                if (bytes.isEmpty() || bytes.size > MAX_CUSTOM_FILE_BYTES) continue
                val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
                return text
            }
            return null
        }

        val profiles = ArrayList<SaeidPMappedProfile>()
        val skipped = ArrayList<SaeidPSkippedProfile>()
        for (row in source.rows("ProfileItem")) {
            val indexId = row.trimmed("IndexId").orEmpty()
            val subId = row.trimmed("Subid")?.takeIf { it in subIds }.orEmpty()
            val remarks = row.trimmed("Remarks").orEmpty()
            when (val outcome = SaeidPProfileMapper.map(row, ::customFile)) {
                is SaeidPProfileMapper.Outcome.Mapped -> profiles += SaeidPMappedProfile(
                    indexId = indexId,
                    subId = subId,
                    kind = outcome.kind,
                    profile = outcome.profile,
                    rawConfig = outcome.rawConfig,
                )

                is SaeidPProfileMapper.Outcome.Skipped -> skipped += SaeidPSkippedProfile(
                    indexId = indexId,
                    subId = subId,
                    remarks = remarks,
                    kind = outcome.kind,
                    reason = outcome.reason,
                )
            }
        }

        val config = SaeidPConfigJson.parse(source.configJson())

        // Direct exceptions (Own List) in guiNConfig.json: entries are already normalized by SaeidP,
        // and go through the phone's own normalizer so only what DirectExceptions accepts is stored.
        val directTokens = config.directExceptionsRaw
            .flatMap { it.split(',', ';', ' ', '\t') }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val directNormalized = directTokens.mapNotNull { DirectExceptions.normalize(it) }.distinct()
        val directInvalid = directTokens.size - directNormalized.size

        val routingRows = source.rows("RoutingItem").mapNotNull { parseRoutingRow(it) }
        val activeRouting = selectActiveRouting(routingRows, config.iranPresetEnabled, warnings)
        val routingRules = activeRouting?.let { mapRoutingRules(it, warnings) }.orEmpty()
        val iranTarget = iranPresetTargetMode(config, activeRouting, routingRows)

        val keyFiles = LinkedHashMap<String, ByteArray>()
        for (relative in source.filesIn("aether")) {
            val name = relative.substringAfterLast('/')
            if (name.lowercase(Locale.ROOT) !in AETHER_KEY_FILES) continue
            if (!SaeidPBackupLayout.isPlainFileName(name)) continue
            val bytes = source.file(relative) ?: continue
            if (bytes.isEmpty() || bytes.size > MAX_KEY_FILE_BYTES) continue
            keyFiles[name] = bytes
        }

        return SaeidPBackupData(
            subs = subs,
            profiles = profiles,
            skipped = skipped,
            routingRules = routingRules,
            routingSourceName = activeRouting?.remarks,
            directExceptions = directNormalized,
            directExceptionsInvalid = directInvalid,
            directExceptionsPresent = config.directExceptionsPresent,
            directExceptionsEnabled = config.directExceptionsEnabled,
            iranPresetPresent = config.iranPresetPresent,
            iranPresetTargetMode = iranTarget,
            aetherKeyFiles = keyFiles,
            warnings = warnings,
        )
    }

    private fun parseSub(row: SaeidPRow, categoryNames: Map<String, String>): SaeidPSub? {
        val id = row.trimmed("Id") ?: return null
        val updateTime = row.long("UpdateTime")?.takeIf { it > 0 }
            ?: row.long("LastSuccessTime")?.takeIf { it > 0 }
        val updateTimeMillis = updateTime?.let { if (it < 100_000_000_000L) it * 1000L else it }
        return SaeidPSub(
            id = id,
            remarks = row.trimmed("Remarks").orEmpty(),
            url = row.trimmed("Url").orEmpty(),
            enabled = row.bool("Enabled") ?: true,
            userAgent = row.trimmed("UserAgent"),
            filter = row.trimmed("Filter"),
            requestHeaders = row.trimmed("RequestHeaders"),
            overrideAddress = row.trimmed("OverrideAddress"),
            overridePort = row.int("OverridePort")?.takeIf { it in 1..65535 },
            autoUpdateIntervalMinutes = row.int("AutoUpdateInterval")?.takeIf { it >= 0 }?.toLong(),
            updateTimeMillis = updateTimeMillis,
            prevProfile = row.trimmed("PrevProfile"),
            nextProfile = row.trimmed("NextProfile"),
            cfDialModeEnabled = row.bool("CfDialModeEnabled") == true,
            cfDialModeMode = row.trimmed("CfDialModeMode"),
            cfDialModeIpv6 = row.trimmed("CfDialModeIpv6"),
            cfDialModeIpv4 = row.trimmed("CfDialModeIpv4"),
            cfDialModeDomain = row.trimmed("CfDialModeDomain"),
            categoryName = row.trimmed("CategoryId")?.let { categoryNames[it] },
            isGroup = row.int("SubItemType") == 1,
            sort = row.int("Sort") ?: 0,
        )
    }

    private data class RoutingRow(
        val id: String,
        val remarks: String,
        val ruleSet: String?,
        val enabled: Boolean,
        val active: Boolean,
        val finalOutboundTag: String?,
        val sort: Int,
    )

    private fun parseRoutingRow(row: SaeidPRow): RoutingRow? {
        val id = row.trimmed("Id") ?: return null
        return RoutingRow(
            id = id,
            remarks = row.trimmed("Remarks").orEmpty(),
            ruleSet = row.string("RuleSet"),
            enabled = row.bool("Enabled") ?: true,
            active = row.bool("IsActive") == true,
            finalOutboundTag = row.trimmed("FinalOutboundTag"),
            sort = row.int("Sort") ?: 0,
        )
    }

    private fun selectActiveRouting(
        rows: List<RoutingRow>,
        iranPresetEnabled: Boolean?,
        warnings: MutableList<String>,
    ): RoutingRow? {
        val enabled = rows.filter { it.enabled }
        if (enabled.isEmpty()) return null
        val active = enabled.firstOrNull { it.active }
        if (active != null) return active
        if (iranPresetEnabled == true) {
            enabled.firstOrNull { it.remarks == IRAN_PRESET_ROUTING_REMARKS }?.let { return it }
        }
        // No IsActive row (an interrupted backup): the first by Sort, as SaeidP's GetDefaultRouting falls back.
        return enabled.sortedBy { it.sort }.firstOrNull()
    }

    private fun isGlobalRoutingRemarks(remarks: String?): Boolean {
        val text = remarks?.trim().orEmpty()
        if (text.isEmpty()) return false
        return text == GLOBAL_ROUTING_REMARKS || text.contains("Global", ignoreCase = true)
    }

    private fun iranPresetTargetMode(
        config: SaeidPConfigInfo,
        activeRouting: RoutingRow?,
        allRouting: List<RoutingRow>,
    ): String? {
        if (!config.iranPresetPresent) return null
        if (config.iranPresetEnabled == true) return IranPreset.MODE_IRAN
        // Preset off: SaeidP's off state is the Global set (everything via the tunnel except LAN/private).
        val activeIsGlobal = activeRouting?.let { isGlobalRoutingRemarks(it.remarks) } == true ||
            allRouting.any { it.active && isGlobalRoutingRemarks(it.remarks) }
        return if (activeIsGlobal || activeRouting == null) IranPreset.MODE_GLOBAL else IranPreset.MODE_OWN
    }

    private fun mapRoutingRules(row: RoutingRow, warnings: MutableList<String>): List<RulesetItem> {
        val result = ArrayList<RulesetItem>()
        var finalTag = normalizeOutboundTag(row.finalOutboundTag)
        if (finalTag != null && finalTag !in ALLOWED_ROUTING_TAGS) {
            warnings += "Routing final outbound '$finalTag' is not a phone outbound; using proxy"
            finalTag = null
        }
        var catchAllRemarks: String? = null
        val ruleSet = row.ruleSet
        if (!ruleSet.isNullOrBlank()) {
            val array = runCatching { JsonParser.parseString(ruleSet) }.getOrNull()
            if (array != null && array.isJsonArray) {
                for (element in array.asJsonArray) {
                    if (!element.isJsonObject) continue
                    val rule = element.asJsonObject
                    // SaeidP ERuleType: 1 Routing, 2 DNS. DNS rules are not routing rules on the phone.
                    if (intValue(rule.field("RuleType")) == 2) continue
                    val outboundTag = normalizeOutboundTag(rule.field("OutboundTag").textOrNull() ?: rule.field("outboundtag").textOrNull())
                    if (outboundTag == null || outboundTag !in ALLOWED_ROUTING_TAGS) {
                        if (outboundTag != null) warnings += "Skipped routing rule with unsupported outbound '$outboundTag'"
                        continue
                    }
                    val port = rule.field("Port").textOrNull()?.trim()?.ifEmpty { null }
                    val network = rule.field("Network").textOrNull()?.trim()?.ifEmpty { null }
                    val domain = stringList(rule.field("Domain"))
                    val ip = stringList(rule.field("Ip"))
                    val protocol = stringList(rule.field("Protocol"))
                    val process = stringList(rule.field("Process"))
                    val enabled = rule.field("Enabled")?.boolValue() ?: true
                    val remarks = rule.field("Remarks").textOrNull()?.trim()?.ifEmpty { null }
                    val mapped = RulesetItem(
                        id = "",
                        remarks = remarks,
                        ip = ip.takeIf { it.isNotEmpty() },
                        domain = domain.takeIf { it.isNotEmpty() },
                        process = process.takeIf { it.isNotEmpty() },
                        outboundTag = outboundTag,
                        port = port,
                        network = network,
                        protocol = protocol.takeIf { it.isNotEmpty() },
                        enabled = enabled,
                        locked = false,
                    )
                    if (isCatchAllRule(mapped)) {
                        // SaeidP's catch-all lives in FinalOutboundTag; remember its label and put one
                        // catch-all back at the end so nothing imported is ever shadowed.
                        catchAllRemarks = remarks
                        if (enabled) finalTag = outboundTag
                    } else {
                        result += mapped
                    }
                }
            } else if (array == null) {
                warnings += "Routing rules could not be read"
            }
        }
        val final = finalTag?.takeIf { it in ALLOWED_ROUTING_TAGS } ?: "proxy"
        result += RulesetItem(
            id = "",
            remarks = catchAllRemarks ?: "Final rule ($final)",
            outboundTag = final,
            port = "0-65535",
            enabled = true,
            locked = false,
        )
        return result
    }

    private fun normalizeOutboundTag(tag: String?): String? =
        tag?.trim()?.lowercase(Locale.ROOT)?.ifEmpty { null }

    private fun intValue(element: JsonElement?): Int? = when {
        element == null || !element.isJsonPrimitive -> null
        element.asJsonPrimitive.isNumber -> element.asNumber.toInt()
        element.asJsonPrimitive.isString -> element.asString.trim().toIntOrNull()
        else -> null
    }

    private fun stringList(element: JsonElement?): List<String> {
        val array: JsonArray = element?.takeIf { it.isJsonArray }?.asJsonArray ?: return emptyList()
        return array.mapNotNull { item ->
            item.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString?.trim()?.ifEmpty { null }
        }
    }
}
