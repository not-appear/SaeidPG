package com.v2ray.ang.handler

import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.extension.isGroupType

internal object ProfileReplacement {

    /** Profiles and raw payloads ready to publish after matching a replacement batch to the profiles it replaces. */
    data class MergedProfiles(
        val profiles: Map<String, ProfileItem>,
        val rawConfigs: Map<String, String>,
        val reusedGuids: Set<String>,
        /** SaeidPG: the freshly fetched profile behind each final GUID, for the Cloudflare dialMode refresh. */
        val incomingByGuid: Map<String, ProfileItem> = emptyMap(),
    )

    /**
     * SaeidPG: matches incoming subscription profiles to the profiles they replace and reuses the old GUIDs.
     * Ping/speed history, Favorites and the selected config are keyed by GUID, so reusing it preserves them.
     * A match with the same remarks, type and credential but changed connection fields is treated as a manual
     * edit and the stored profile is kept; otherwise the incoming profile wins (for example a rotated
     * credential at the same endpoint), while still keeping the old GUID and remarks.
     */
    fun mergeReplacement(
        replacedProfiles: Map<String, ProfileItem?>,
        profiles: Map<String, ProfileItem>,
        replacedRawConfigs: Map<String, String> = emptyMap(),
        rawConfigs: Map<String, String> = emptyMap(),
    ): MergedProfiles {
        val oldByGuid = replacedProfiles.filterValues { it != null }
            .mapValues { (_, profile) -> profile!! }
        // SaeidPG: a profile carrying the Cloudflare dialMode preset is matched by its original (pre-preset) values,
        // so a refreshed subscription still reuses its GUID and keeps its override snapshot up to date.
        val oldForMatchByGuid = oldByGuid.mapValues { (_, profile) -> matchIdentity(profile) }
        val unmatchedOld = oldByGuid.keys.toMutableSet()
        val matches = mutableMapOf<String, String>() // incoming GUID -> replaced GUID

        fun exactKey(profile: ProfileItem, raw: String?): List<Any?> =
            listOf(profile.configType, profile.duplicateIdentity(), raw?.takeIf { it.isNotBlank() })

        // Exact duplicates can legitimately occur more than once; pair them in stored/incoming order.
        val oldExact = unmatchedOld.groupBy { guid -> exactKey(oldForMatchByGuid.getValue(guid), replacedRawConfigs[guid]) }
            .mapValues { (_, guids) -> ArrayDeque(guids) }
        profiles.forEach { (guid, profile) ->
            val queue = oldExact[exactKey(matchIdentity(profile), rawConfigs[guid])]
            if (!queue.isNullOrEmpty()) {
                val oldGuid = queue.removeFirst()
                matches[guid] = oldGuid
                unmatchedOld.remove(oldGuid)
            }
        }

        // Fuzzy passes require a unique key on both sides, so an ambiguous remarks-only match never steals
        // another config's history or manual edits.
        val fuzzyKeys: List<(ProfileItem) -> List<Any?>?> = listOf(
            { profile -> keyOf(normText(profile.remarks), profile.configType, normText(profile.server), profile.serverPort?.trim(), profile.password) },
            { profile -> keyOf(normText(profile.remarks), profile.configType, profile.password ?: profile.secretKey) },
            { profile -> keyOf(normText(profile.remarks), profile.configType, normText(profile.server), profile.serverPort?.trim()) },
            { profile -> keyOf(normText(profile.server), profile.serverPort?.trim(), profile.password, profile.configType) },
            { profile -> keyOf(normText(profile.remarks), profile.configType) },
        )
        fuzzyKeys.forEach { keyOfProfile ->
            val oldGroups = unmatchedOld.mapNotNull { guid ->
                keyOfProfile(oldForMatchByGuid.getValue(guid))?.let { key -> key to guid }
            }.groupBy({ it.first }, { it.second })
            val incomingGroups = profiles.keys.filter { it !in matches }.mapNotNull { guid ->
                keyOfProfile(matchIdentity(profiles.getValue(guid)))?.let { key -> key to guid }
            }.groupBy({ it.first }, { it.second })
            incomingGroups.forEach { (key, incomingGuids) ->
                val oldGuids = oldGroups[key].orEmpty()
                if (incomingGuids.size == 1 && oldGuids.size == 1) {
                    matches[incomingGuids.single()] = oldGuids.single()
                    unmatchedOld.remove(oldGuids.single())
                }
            }
        }

        val mergedProfiles = linkedMapOf<String, ProfileItem>()
        val mergedRawConfigs = mutableMapOf<String, String>()
        val reusedGuids = linkedSetOf<String>()
        val incomingByGuid = linkedMapOf<String, ProfileItem>()
        profiles.forEach { (incomingGuid, incoming) ->
            val oldGuid = matches[incomingGuid]
            if (oldGuid == null) {
                mergedProfiles[incomingGuid] = incoming
                incomingByGuid[incomingGuid] = incoming
                rawConfigs[incomingGuid]?.let { mergedRawConfigs[incomingGuid] = it }
                return@forEach
            }
            reusedGuids += oldGuid
            incomingByGuid[oldGuid] = incoming
            val old = oldByGuid.getValue(oldGuid)
            val oldRaw = replacedRawConfigs[oldGuid]
            val incomingRaw = rawConfigs[incomingGuid]
            val keepStored = when {
                matchIdentity(old).duplicateIdentity() == matchIdentity(incoming).duplicateIdentity() && oldRaw == incomingRaw -> false
                oldRaw != null || incomingRaw != null ->
                    sameText(old.remarks, incoming.remarks) && old.configType == incoming.configType
                else ->
                    sameText(old.remarks, incoming.remarks) &&
                        old.configType == incoming.configType &&
                        (sameCredential(old.password, incoming.password) ||
                            sameCredential(old.secretKey, incoming.secretKey)) &&
                        compatibleCredential(old.username, incoming.username)
            }
            mergedProfiles[oldGuid] = if (keepStored) {
                old.copy(subscriptionId = incoming.subscriptionId)
            } else {
                incoming.copy(
                    remarks = old.remarks.ifBlank { incoming.remarks },
                    description = old.description ?: incoming.description,
                    addedTime = old.addedTime,
                    // SaeidPG: carry the Cloudflare dialMode preset state over; saveServerProfiles refreshes its
                    // snapshot from the freshly fetched values and re-applies the active mode right after.
                    cfDialModeEnabled = old.cfDialModeEnabled,
                    cfDialModeMode = old.cfDialModeMode,
                    cfDialModeIpv6 = old.cfDialModeIpv6,
                    cfDialModeIpv4 = old.cfDialModeIpv4,
                    cfDialModeDomain = old.cfDialModeDomain,
                    cfDialModeSource = old.cfDialModeSource,
                    cfDialModeOriginal = old.cfDialModeOriginal,
                    // SaeidPG 2.4.9-Spg8: per-config auto-rotate and Psiphon chain choices are manual
                    // settings of this config: a subscription refresh keeps them.
                    cfAutoRotateEnabled = old.cfAutoRotateEnabled,
                    cfAutoRotateMode = old.cfAutoRotateMode,
                    cfAutoRotateIntervalMin = old.cfAutoRotateIntervalMin,
                    psiphonChainEnabled = old.psiphonChainEnabled,
                    psiphonChainMode = old.psiphonChainMode,
                    psiphonChainRegion = old.psiphonChainRegion,
                    psiphonChainBundledList = old.psiphonChainBundledList,
                )
            }
            val raw = if (keepStored) oldRaw else incomingRaw
            raw?.let { mergedRawConfigs[oldGuid] = it }
        }
        return MergedProfiles(mergedProfiles, mergedRawConfigs, reusedGuids, incomingByGuid)
    }

    private fun keyOf(vararg values: Any?): List<Any?>? {
        if (values.any { it == null || (it is String && it.isBlank()) }) return null
        return values.toList()
    }

    /** The profile without any Cloudflare dialMode preset mutations, for matching against freshly fetched profiles. */
    private fun matchIdentity(profile: ProfileItem): ProfileItem {
        val base = if (profile.cfDialModeEnabled == true && profile.cfDialModeOriginal != null) {
            CloudflareDialModePreset.restore(profile, profile.cfDialModeOriginal!!)
        } else {
            profile
        }
        if (profile.cfDialModeEnabled != true && profile.cfDialModeOriginal == null &&
            profile.cfDialModeSource == null && profile.cfDialModeMode == null && profile.cfDialModeIpv6 == null &&
            profile.cfDialModeIpv4 == null && profile.cfDialModeDomain == null
        ) return base
        return base.copy(
            cfDialModeEnabled = null,
            cfDialModeMode = null,
            cfDialModeIpv6 = null,
            cfDialModeIpv4 = null,
            cfDialModeDomain = null,
            cfDialModeSource = null,
            cfDialModeOriginal = null,
        )
    }

    private fun sameText(left: String?, right: String?): Boolean =
        !left.isNullOrBlank() && !right.isNullOrBlank() && left.trim().equals(right.trim(), ignoreCase = true)

    private fun normText(value: String?): String? = value?.trim()?.lowercase()

    private fun sameCredential(left: String?, right: String?): Boolean =
        !left.isNullOrBlank() && left == right

    private fun compatibleCredential(left: String?, right: String?): Boolean =
        (left.isNullOrBlank() && right.isNullOrBlank()) || left == right

    /**
     * Finds the profile that should become selected after publishing a replacement batch.
     * The first profile becomes selected when the store has no current selection.
     */
    fun findSelectedReplacement(
        profiles: Map<String, ProfileItem>,
        currentSelection: String?,
        selectedProfile: ProfileItem?,
    ): String? {
        if (profiles.isEmpty()) return null
        if (currentSelection.isNullOrBlank()) return profiles.keys.first()
        if (selectedProfile == null) return null

        if (selectedProfile.remarks.isNotBlank()) {
            profiles.entries.firstOrNull { (_, candidate) ->
                isSameText(candidate.remarks, selectedProfile.remarks) &&
                        isSameText(candidate.server, selectedProfile.server) &&
                        isSameText(candidate.serverPort, selectedProfile.serverPort) &&
                        isSameText(candidate.password, selectedProfile.password)
            }?.key?.let { return it }

            profiles.entries.firstOrNull { (_, candidate) ->
                isSameText(candidate.remarks, selectedProfile.remarks)
            }?.key?.let { return it }
        }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server) &&
                    isSameText(candidate.serverPort, selectedProfile.serverPort) &&
                    isSameText(candidate.password, selectedProfile.password)
        }?.key?.let { return it }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server) &&
                    isSameText(candidate.serverPort, selectedProfile.serverPort)
        }?.key?.let { return it }

        profiles.entries.firstOrNull { (_, candidate) ->
            isSameText(candidate.server, selectedProfile.server)
        }?.key?.let { return it }

        return profiles.keys.firstOrNull()
    }

    /**
     * Finds replaced payloads that are safe to remove.
     *
     * A null cross-group reference set means that at least one raw group index could not
     * be read. In that case deletion fails closed.
     */
    fun findRemovablePayloads(
        replacedServers: Collection<String>,
        replacementServers: Set<String>,
        protectedServer: String?,
        serversReferencedByOtherGroups: Set<String>?,
    ): Set<String> {
        if (serversReferencedByOtherGroups == null) return emptySet()

        return replacedServers.filterTo(linkedSetOf()) { guid ->
            guid != protectedServer &&
                    guid !in replacementServers &&
                    guid !in serversReferencedByOtherGroups
        }
    }

    /**
     * Finds the replaced group profiles that stay in the replaced group index.
     *
     * Groups are kept so that groups created by hand survive a subscription update. A group
     * that the batch imports again (same type and remarks) is dropped: share links such as
     * v2rayn:// create it with a new GUID on every update, so keeping it would add a copy.
     */
    fun findKeptGroups(
        replacedProfiles: Map<String, ProfileItem?>,
        profiles: Collection<ProfileItem>,
    ): List<String> {
        val importedGroups = profiles
            .filter { it.configType.isGroupType() }
            .mapTo(hashSetOf()) { it.configType to it.remarks }

        return replacedProfiles.filter { (_, profile) ->
            profile != null &&
                    profile.configType.isGroupType() &&
                    (profile.configType to profile.remarks) !in importedGroups
        }.keys.toList()
    }

    private fun isSameText(left: String?, right: String?): Boolean {
        if (left.isNullOrBlank() || right.isNullOrBlank()) return false
        return left.trim().equals(right.trim(), ignoreCase = true)
    }
}
