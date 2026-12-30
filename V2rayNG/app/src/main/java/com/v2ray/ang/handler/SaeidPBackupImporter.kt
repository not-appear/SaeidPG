package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.enums.EConfigType
import java.util.Locale
import java.util.UUID

/** Why a SaeidP backup import stopped; the screen maps each to its own message. */
enum class SaeidPImportError {
    READ_FAILED,
    NOT_A_SAEIDP_BACKUP,
    UNSAFE_ENTRY,
    DATABASE_UNREADABLE,
    SAFETY_BACKUP_FAILED,
    NOTHING_TO_IMPORT,
    WRITE_FAILED,
}

class SaeidPImportException(val error: SaeidPImportError, val detail: String? = null) :
    Exception(detail ?: error.name)

/** A subscription as the import store holds it. */
data class StoredSubscription(val guid: String, val item: SubscriptionItem)

/** A profile as the import store holds it: its guid, payload and (for CUSTOM) raw configuration. */
data class StoredProfile(val guid: String, val profile: ProfileItem, val rawConfig: String?)

/**
 * SaeidPG 2.4.9-Spg11: where the importer reads and writes. The production implementation is
 * [MmkvSaeidPImportStore] (MmkvManager/SettingsManager/AetherIdentityManager); unit tests use an
 * in-memory fake, so Merge/Replace behaviour is covered on the JVM without MMKV.
 */
interface SaeidPImportStore {
    fun listSubscriptions(): List<StoredSubscription>
    fun saveSubscription(guid: String?, item: SubscriptionItem, category: String?): String?
    fun listProfiles(subId: String): List<StoredProfile>
    fun saveProfile(guid: String?, profile: ProfileItem, rawConfig: String?): String?
    fun deleteProfile(guid: String): Boolean

    fun directExceptionEntries(): List<String>
    fun directExceptionsEnabled(): Boolean
    fun saveDirectExceptions(entries: List<String>, enabled: Boolean)

    fun storedRoutingRulesets(): List<RulesetItem>
    fun saveRoutingRulesets(rules: List<RulesetItem>)

    fun iranPresetMode(): String
    fun saveIranPresetMode(mode: String)

    fun aetherKeyFilesPresent(): Set<String>
    fun writeAetherKeyFile(name: String, bytes: ByteArray): Boolean

    /** Writes a snapshot of the current app state to local storage and returns its path; null on failure. */
    fun createSafetyBackup(): String?
}

sealed interface SaeidPImportScope {
    data object All : SaeidPImportScope
    data class Group(val subId: String) : SaeidPImportScope
    data object Ungrouped : SaeidPImportScope
}

enum class SaeidPImportMode { MERGE, REPLACE }

data class SaeidPImportSelection(
    val scope: SaeidPImportScope = SaeidPImportScope.All,
    val mode: SaeidPImportMode = SaeidPImportMode.MERGE,
    val subscriptionsAndProfiles: Boolean = true,
    val routingAndDirect: Boolean = true,
    val iranPreset: Boolean = true,
)

data class SaeidPImportResult(
    val groupsCreated: Int = 0,
    val groupsUpdated: Int = 0,
    val profilesAdded: Int = 0,
    val profilesUpdated: Int = 0,
    val profilesRemoved: Int = 0,
    val profilesSkipped: Int = 0,
    val customConfigsSaved: Int = 0,
    val aetherKeyFilesCopied: Int = 0,
    val aetherKeyFilesKept: Int = 0,
    val routingRulesImported: Int = 0,
    val routingRulesAdded: Int = 0,
    val directExceptionsImported: Int = 0,
    val directExceptionsInvalid: Int = 0,
    val iranPresetApplied: Boolean = false,
    val iranPresetMode: String? = null,
    val safetyBackupPath: String? = null,
    val warnings: List<String> = emptyList(),
)

data class SaeidPGroupPreview(
    /** The SaeidP SubItem id, or null for the ungrouped profiles (no group in SaeidP). */
    val subId: String?,
    val label: String?,
    val url: String,
    val totalProfiles: Int,
    val supportedProfiles: Int,
    val skippedProfiles: Int,
)

data class SaeidPImportPreview(
    val groups: List<SaeidPGroupPreview>,
    val subscriptionCount: Int,
    val totalProfiles: Int,
    val supportedProfiles: Int,
    val skippedProfiles: Int,
    val skippedByKind: Map<String, Int>,
    val aetherProfiles: Int,
    val customProfiles: Int,
    val aetherKeyFiles: List<String>,
    val customFileCount: Int,
    val routingRuleCount: Int,
    val routingSetName: String?,
    val directExceptionCount: Int,
    val directExceptionsPresent: Boolean,
    val iranPresetPresent: Boolean,
    val iranPresetTargetMode: String?,
    val warnings: List<String>,
)

/**
 * The key that tells two profiles of the same group apart when merging: the server and its
 * credentials (plus the tunnel of an Aether profile, the config text of a CUSTOM one). Remarks,
 * timestamps and preset state are left out, so the same server imported from SaeidP matches the
 * one already on the phone and is updated in place (keeping its guid).
 */
object SaeidPProfileKey {

    fun of(profile: ProfileItem, rawConfig: String?): String = when (profile.configType) {
        EConfigType.AETHER -> listOf(
            "AETHER",
            profile.aetherProtocol.orEmpty().lowercase(Locale.ROOT),
            profile.server.orEmpty().trim().lowercase(Locale.ROOT),
            profile.serverPort.orEmpty().trim(),
            profile.aetherWiwOuter.orEmpty().trim().lowercase(Locale.ROOT),
            profile.aetherWiwInner.orEmpty().trim().lowercase(Locale.ROOT),
            profile.aetherPsiphon.orEmpty().lowercase(Locale.ROOT),
            profile.aetherTor.orEmpty().lowercase(Locale.ROOT),
        ).joinToString("|")

        EConfigType.CUSTOM -> listOf(
            "CUSTOM",
            profile.remarks.trim(),
            rawConfig.orEmpty().hashCode().toString(),
        ).joinToString("|")

        else -> listOf(
            profile.configType.name,
            profile.server.orEmpty().trim().lowercase(Locale.ROOT),
            profile.serverPort.orEmpty().trim(),
            profile.password.orEmpty(),
            profile.username.orEmpty(),
            profile.secretKey.orEmpty(),
            profile.sni.orEmpty().trim().lowercase(Locale.ROOT),
            profile.network.orEmpty().lowercase(Locale.ROOT),
        ).joinToString("|")
    }
}

/** A routing rule matched on its match conditions and action, without id, remarks or enabled state. */
private fun rulesetSignature(rule: RulesetItem): String = listOf(
    rule.outboundTag.trim().lowercase(Locale.ROOT),
    rule.port.orEmpty().trim(),
    rule.network.orEmpty().trim().lowercase(Locale.ROOT),
    rule.domain.orEmpty().map { it.trim() }.sorted().joinToString(","),
    rule.ip.orEmpty().map { it.trim() }.sorted().joinToString(","),
    rule.protocol.orEmpty().map { it.trim() }.sorted().joinToString(","),
    rule.process.orEmpty().map { it.trim() }.sorted().joinToString(","),
).joinToString("|")

/** A rule that matches every connection: no domain/ip/protocol/process and a wildcard port/network. */
internal fun isCatchAllRule(rule: RulesetItem): Boolean {
    if (!rule.domain.isNullOrEmpty() || !rule.ip.isNullOrEmpty() || !rule.protocol.isNullOrEmpty() || !rule.process.isNullOrEmpty()) {
        return false
    }
    val port = rule.port?.trim().orEmpty()
    val network = rule.network?.trim()?.lowercase(Locale.ROOT).orEmpty()
    val wildcardPort = port.isEmpty() || port == "0-65535" || port == "1-65535"
    val wildcardNetwork = network.isEmpty() || network == "tcp,udp" || network == "udp,tcp"
    return wildcardPort && wildcardNetwork
}

private fun splitCatchAll(rules: List<RulesetItem>): Pair<List<RulesetItem>, RulesetItem?> =
    rules.filterNot(::isCatchAllRule) to rules.lastOrNull(::isCatchAllRule)

internal data class RoutingMerge(val rules: List<RulesetItem>, val added: Int)

/**
 * Merge: stored rules stay, imported rules whose match and action are new are inserted before the
 * single final catch-all rule, which is kept from the stored list (or taken from the import when the
 * stored list has none). Never leaves two catch-alls shadowing what follows.
 */
internal fun mergeRoutingRules(
    stored: List<RulesetItem>,
    imported: List<RulesetItem>,
    newId: () -> String = { UUID.randomUUID().toString() },
): RoutingMerge {
    val (storedBody, storedFinal) = splitCatchAll(stored)
    val (importedBody, importedFinal) = splitCatchAll(imported)
    val signatures = HashSet<String>()
    val result = ArrayList<RulesetItem>(stored.size + imported.size)
    for (rule in storedBody) {
        signatures += rulesetSignature(rule)
        result += rule
    }
    var added = 0
    for (rule in importedBody) {
        if (signatures.add(rulesetSignature(rule))) {
            result += rule.copy(id = newId())
            added++
        }
    }
    val finalRule = storedFinal ?: importedFinal?.copy(id = newId())
    if (finalRule != null) result += finalRule
    return RoutingMerge(result, added)
}

/**
 * Replace: the stored locked rules stay first, untouched; every other stored rule gives way to the
 * imported rules (each with a fresh id, so ids never collide).
 */
internal fun replaceRoutingRules(
    stored: List<RulesetItem>,
    imported: List<RulesetItem>,
    newId: () -> String = { UUID.randomUUID().toString() },
): List<RulesetItem> {
    val result = ArrayList<RulesetItem>(stored.size + imported.size)
    for (rule in stored) {
        if (rule.locked == true) result += rule.copy(id = rule.id.ifBlank { newId() })
    }
    for (rule in imported) {
        result += rule.copy(id = newId(), locked = false)
    }
    return result
}

/**
 * SaeidPG 2.4.9-Spg11: preview and apply a parsed SaeidP (Windows) backup.
 *
 * Merge never wipes an unrelated group: subscriptions match by URL (or by remarks for a blank-URL
 * group), profiles match by [SaeidPProfileKey] and keep their guid. Replace swaps the content of the
 * selected group (or every imported group when the scope is All) and replaces the selected sections.
 * Android-only per-profile settings (Chain through Psiphon, clean-IP auto-rotate) on an updated
 * profile are left as they are; nothing else of the phone is touched. A safety snapshot is always
 * written before the first change.
 */
object SaeidPBackupImporter {

    fun preview(data: SaeidPBackupData): SaeidPImportPreview {
        val supportedBySub = data.profiles.groupBy { it.subId }
        val skippedBySub = data.skipped.groupBy { it.subId }
        val groups = ArrayList<SaeidPGroupPreview>(data.subs.size + 1)
        for (sub in data.subs) {
            val supported = supportedBySub[sub.id].orEmpty().size
            val skipped = skippedBySub[sub.id].orEmpty().size
            groups += SaeidPGroupPreview(
                subId = sub.id,
                label = sub.remarks.ifBlank { sub.url },
                url = sub.url,
                totalProfiles = supported + skipped,
                supportedProfiles = supported,
                skippedProfiles = skipped,
            )
        }
        val ungroupedSupported = supportedBySub[""].orEmpty().size
        val ungroupedSkipped = skippedBySub[""].orEmpty().size
        if (ungroupedSupported + ungroupedSkipped > 0) {
            groups += SaeidPGroupPreview(
                subId = null,
                label = null,
                url = "",
                totalProfiles = ungroupedSupported + ungroupedSkipped,
                supportedProfiles = ungroupedSupported,
                skippedProfiles = ungroupedSkipped,
            )
        }
        val skippedByKind = LinkedHashMap<String, Int>()
        for (skipped in data.skipped) {
            skippedByKind[skipped.kind] = (skippedByKind[skipped.kind] ?: 0) + 1
        }
        return SaeidPImportPreview(
            groups = groups,
            subscriptionCount = data.subs.size,
            totalProfiles = data.profiles.size + data.skipped.size,
            supportedProfiles = data.profiles.size,
            skippedProfiles = data.skipped.size,
            skippedByKind = skippedByKind,
            aetherProfiles = data.profiles.count { it.profile.configType == EConfigType.AETHER },
            customProfiles = data.profiles.count { it.profile.configType == EConfigType.CUSTOM },
            aetherKeyFiles = data.aetherKeyFiles.keys.sorted(),
            customFileCount = data.profiles.count { it.profile.configType == EConfigType.CUSTOM && it.rawConfig != null },
            routingRuleCount = data.routingRules.size,
            routingSetName = data.routingSourceName,
            directExceptionCount = data.directExceptions.size,
            directExceptionsPresent = data.directExceptionsPresent,
            iranPresetPresent = data.iranPresetPresent,
            iranPresetTargetMode = data.iranPresetTargetMode,
            warnings = data.warnings,
        )
    }

    fun apply(
        data: SaeidPBackupData,
        selection: SaeidPImportSelection,
        store: SaeidPImportStore,
        newId: () -> String = { UUID.randomUUID().toString() },
        now: Long = System.currentTimeMillis(),
    ): SaeidPImportResult {
        val scope = selection.scope
        val groupsInScope: List<SaeidPSub> = when (scope) {
            SaeidPImportScope.All -> data.subs
            is SaeidPImportScope.Group -> data.subs.filter { it.id == scope.subId }
            SaeidPImportScope.Ungrouped -> emptyList()
        }
        val profilesInScope = data.profiles.filter { inScope(scope, it.subId) }
        val skippedInScope = data.skipped.filter { inScope(scope, it.subId) }
        val ungroupedProfiles = data.profiles.filter { it.subId.isEmpty() }
        val importUngrouped = scope == SaeidPImportScope.All || scope == SaeidPImportScope.Ungrouped

        val hasSubWork = selection.subscriptionsAndProfiles &&
            (groupsInScope.isNotEmpty() || (importUngrouped && ungroupedProfiles.isNotEmpty()))
        val hasRoutingWork = selection.routingAndDirect &&
            (data.routingRules.isNotEmpty() || data.directExceptionsPresent)
        val hasIranWork = selection.iranPreset && data.iranPresetTargetMode != null
        if (!hasSubWork && !hasRoutingWork && !hasIranWork) {
            return SaeidPImportResult(warnings = listOf("Nothing selected to import"))
        }

        val warnings = ArrayList<String>(data.warnings)
        val backupPath = store.createSafetyBackup()
            ?: throw SaeidPImportException(SaeidPImportError.SAFETY_BACKUP_FAILED)

        var result = SaeidPImportResult(
            profilesSkipped = if (selection.subscriptionsAndProfiles) skippedInScope.size else 0,
            safetyBackupPath = backupPath,
        )

        if (selection.subscriptionsAndProfiles) {
            val existingSubs = store.listSubscriptions().toMutableList()

            fun matchSub(sub: SaeidPSub): StoredSubscription? {
                val url = sub.url.trim()
                return if (url.isNotEmpty()) {
                    existingSubs.firstOrNull { it.item.url.trim().equals(url, ignoreCase = true) }
                } else if (sub.remarks.isNotBlank()) {
                    existingSubs.firstOrNull {
                        it.item.url.isBlank() && it.item.remarks.trim().equals(sub.remarks.trim(), ignoreCase = true)
                    }
                } else {
                    null
                }
            }

            var groupsCreated = 0
            var groupsUpdated = 0
            var profilesAdded = 0
            var profilesUpdated = 0
            var profilesRemoved = 0
            var customSaved = 0

            for (sub in groupsInScope) {
                val existing = matchSub(sub)
                val item = if (existing != null) {
                    mergeSubscriptionItem(existing.item, sub)
                } else {
                    newSubscriptionItem(sub, now)
                }
                val guid = store.saveSubscription(existing?.guid, item, sub.categoryName)
                    ?: throw SaeidPImportException(SaeidPImportError.WRITE_FAILED, "subscription")
                if (existing != null) {
                    groupsUpdated++
                } else {
                    groupsCreated++
                    existingSubs += StoredSubscription(guid, item)
                }
                val subProfiles = profilesInScope.filter { it.subId == sub.id }
                if (selection.mode == SaeidPImportMode.REPLACE) {
                    profilesRemoved += replaceGroup(store, guid, subProfiles, { newId() })
                    profilesAdded += subProfiles.size
                    customSaved += subProfiles.count { it.rawConfig != null }
                } else {
                    val counts = mergeGroup(store, guid, subProfiles, newId)
                    profilesAdded += counts.first
                    profilesUpdated += counts.second
                    customSaved += subProfiles.count { it.rawConfig != null }
                }
            }

            if (importUngrouped && ungroupedProfiles.isNotEmpty()) {
                val target = AppConfig.DEFAULT_SUBSCRIPTION_ID
                if (selection.mode == SaeidPImportMode.REPLACE) {
                    profilesRemoved += replaceGroup(store, target, ungroupedProfiles, { newId() })
                    profilesAdded += ungroupedProfiles.size
                    customSaved += ungroupedProfiles.count { it.rawConfig != null }
                } else {
                    val counts = mergeGroup(store, target, ungroupedProfiles, newId)
                    profilesAdded += counts.first
                    profilesUpdated += counts.second
                    customSaved += ungroupedProfiles.count { it.rawConfig != null }
                }
            }

            // Aether WARP keys are shared by every Aether profile of the app: a merge (or a single-group
            // import) only fills in keys that are missing, so profiles that already work on the phone are
            // never re-keyed; a Replace of everything swaps them with the backup's.
            val overwriteKeys = selection.mode == SaeidPImportMode.REPLACE && scope == SaeidPImportScope.All
            val present = store.aetherKeyFilesPresent()
            var copied = 0
            var kept = 0
            for ((name, bytes) in data.aetherKeyFiles) {
                if (!overwriteKeys && name in present) {
                    kept++
                    continue
                }
                if (store.writeAetherKeyFile(name, bytes)) copied++ else warnings += "Could not write Aether key file $name"
            }
            result = result.copy(
                groupsCreated = groupsCreated,
                groupsUpdated = groupsUpdated,
                profilesAdded = profilesAdded,
                profilesUpdated = profilesUpdated,
                profilesRemoved = profilesRemoved,
                customConfigsSaved = customSaved,
                aetherKeyFilesCopied = copied,
                aetherKeyFilesKept = kept,
            )
        }

        var out = result
        if (selection.routingAndDirect) {
            if (data.directExceptionsPresent) {
                val existing = store.directExceptionEntries()
                if (selection.mode == SaeidPImportMode.REPLACE) {
                    store.saveDirectExceptions(data.directExceptions, data.directExceptionsEnabled)
                } else {
                    val merged = (existing + data.directExceptions).distinct()
                    val wasEnabled = store.directExceptionsEnabled()
                    val enabled = wasEnabled || data.directExceptionsEnabled
                    if (merged != existing || enabled != wasEnabled) {
                        store.saveDirectExceptions(merged, enabled)
                    }
                }
                out = out.copy(
                    directExceptionsImported = data.directExceptions.size,
                    directExceptionsInvalid = data.directExceptionsInvalid,
                )
            }
            if (data.routingRules.isNotEmpty()) {
                val stored = store.storedRoutingRulesets()
                if (selection.mode == SaeidPImportMode.REPLACE) {
                    store.saveRoutingRulesets(replaceRoutingRules(stored, data.routingRules, newId))
                    out = out.copy(
                        routingRulesImported = data.routingRules.size,
                        routingRulesAdded = data.routingRules.size,
                    )
                } else {
                    val merged = mergeRoutingRules(stored, data.routingRules, newId)
                    if (merged.added > 0) store.saveRoutingRulesets(merged.rules)
                    out = out.copy(
                        routingRulesImported = data.routingRules.size,
                        routingRulesAdded = merged.added,
                    )
                }
            }
        }
        if (selection.iranPreset && data.iranPresetTargetMode != null) {
            store.saveIranPresetMode(data.iranPresetTargetMode)
            out = out.copy(iranPresetApplied = true, iranPresetMode = data.iranPresetTargetMode)
        }
        return out.copy(warnings = warnings)
    }

    private fun inScope(scope: SaeidPImportScope, subId: String): Boolean = when (scope) {
        SaeidPImportScope.All -> true
        SaeidPImportScope.Ungrouped -> subId.isEmpty()
        is SaeidPImportScope.Group -> subId == scope.subId
    }

    private fun mergeGroup(
        store: SaeidPImportStore,
        subId: String,
        incoming: List<SaeidPMappedProfile>,
        newId: () -> String,
    ): Pair<Int, Int> {
        val queues = HashMap<String, ArrayDeque<StoredProfile>>()
        for (stored in store.listProfiles(subId)) {
            val key = SaeidPProfileKey.of(stored.profile, stored.rawConfig)
            queues.getOrPut(key) { ArrayDeque() }.addLast(stored)
        }
        var added = 0
        var updated = 0
        for (mapped in incoming) {
            val key = SaeidPProfileKey.of(mapped.profile, mapped.rawConfig)
            val match = queues[key]?.removeFirstOrNull()
            if (match != null) {
                val merged = mergeMatchedProfile(match.profile, mapped.profile, subId)
                store.saveProfile(match.guid, merged, mapped.rawConfig)
                    ?: throw SaeidPImportException(SaeidPImportError.WRITE_FAILED, "profile")
                updated++
            } else {
                store.saveProfile(newId(), mapped.profile.copy(subscriptionId = subId), mapped.rawConfig)
                    ?: throw SaeidPImportException(SaeidPImportError.WRITE_FAILED, "profile")
                added++
            }
        }
        return added to updated
    }

    private fun replaceGroup(
        store: SaeidPImportStore,
        subId: String,
        incoming: List<SaeidPMappedProfile>,
        newId: () -> String,
    ): Int {
        var removed = 0
        for (stored in store.listProfiles(subId)) {
            if (store.deleteProfile(stored.guid)) removed++
        }
        for (mapped in incoming) {
            store.saveProfile(newId(), mapped.profile.copy(subscriptionId = subId), mapped.rawConfig)
                ?: throw SaeidPImportException(SaeidPImportError.WRITE_FAILED, "profile")
        }
        return removed
    }

    /**
     * An imported profile matched to the one already stored on the phone: the imported fields win, but
     * the phone's own settings (Chain through Psiphon, clean-IP auto-rotate) and the profile's original
     * added time stay as they were.
     */
    private fun mergeMatchedProfile(existing: ProfileItem, imported: ProfileItem, subId: String): ProfileItem {
        val merged = imported.copy(
            subscriptionId = subId,
            addedTime = existing.addedTime,
            psiphonChainEnabled = existing.psiphonChainEnabled,
            psiphonChainMode = existing.psiphonChainMode,
            psiphonChainRegion = existing.psiphonChainRegion,
            psiphonChainBundledList = existing.psiphonChainBundledList,
            cfAutoRotateEnabled = existing.cfAutoRotateEnabled,
            cfAutoRotateMode = existing.cfAutoRotateMode,
            cfAutoRotateIntervalMin = existing.cfAutoRotateIntervalMin,
        )
        if (merged.remarks.isBlank()) merged.remarks = existing.remarks
        return merged
    }

    private fun mergeSubscriptionItem(existing: SubscriptionItem, sub: SaeidPSub): SubscriptionItem =
        existing.copy(
            remarks = sub.remarks.ifBlank { existing.remarks },
            url = sub.url.ifBlank { existing.url },
            enabled = sub.enabled,
            autoUpdate = sub.autoUpdateIntervalMinutes?.let { it > 0 } ?: existing.autoUpdate,
            updateInterval = effectiveInterval(sub.autoUpdateIntervalMinutes, existing.updateInterval),
            prevProfile = sub.prevProfile ?: existing.prevProfile,
            nextProfile = sub.nextProfile ?: existing.nextProfile,
            filter = sub.filter ?: existing.filter,
            userAgent = sub.userAgent ?: existing.userAgent,
            requestHeaders = sub.requestHeaders ?: existing.requestHeaders,
            overrideAddress = sub.overrideAddress ?: existing.overrideAddress,
            overridePort = sub.overridePort ?: existing.overridePort,
            category = sub.categoryName ?: existing.category,
            cfDialModeEnabled = sub.cfDialModeEnabled,
            cfDialModeMode = sub.cfDialModeMode,
            cfDialModeIpv6 = sub.cfDialModeIpv6,
            cfDialModeIpv4 = sub.cfDialModeIpv4,
            cfDialModeDomain = sub.cfDialModeDomain,
        )

    private fun newSubscriptionItem(sub: SaeidPSub, now: Long): SubscriptionItem = SubscriptionItem(
        remarks = sub.remarks.ifBlank { sub.url },
        url = sub.url,
        enabled = sub.enabled,
        addedTime = now,
        lastUpdated = sub.updateTimeMillis ?: -1L,
        autoUpdate = sub.autoUpdateIntervalMinutes?.let { it > 0 } ?: true,
        updateInterval = effectiveInterval(sub.autoUpdateIntervalMinutes, 1440L),
        prevProfile = sub.prevProfile,
        nextProfile = sub.nextProfile,
        filter = sub.filter,
        userAgent = sub.userAgent,
        requestHeaders = sub.requestHeaders,
        overrideAddress = sub.overrideAddress,
        overridePort = sub.overridePort,
        category = sub.categoryName,
        cfDialModeEnabled = sub.cfDialModeEnabled,
        cfDialModeMode = sub.cfDialModeMode,
        cfDialModeIpv6 = sub.cfDialModeIpv6,
        cfDialModeIpv4 = sub.cfDialModeIpv4,
        cfDialModeDomain = sub.cfDialModeDomain,
    )

    private fun effectiveInterval(imported: Long?, fallback: Long): Long {
        val value = imported?.takeIf { it > 0 } ?: fallback
        return value.coerceAtLeast(AppConfig.SUBSCRIPTION_MIN_INTERVAL_MINUTES)
    }
}
