package com.v2ray.ang.handler

import com.v2ray.ang.AppConfig
import com.v2ray.ang.util.LogUtil

/**
 * SaeidPG: the small per-profile history of Auto FinalMask Finder results, kept in settings storage (so backup
 * carries it too). Each entry holds only the candidate id/title/mask and its latency — never a host, key or password.
 */
object FinalMaskHistoryStore {

    private const val KEY_PREFIX = "SAEIDPG_FINAL_MASK_HISTORY_V1_"

    fun load(guid: String): List<FinalMaskHistoryEntry> {
        if (guid.isBlank()) return emptyList()
        return FinalMaskFinder.decodeHistory(MmkvManager.decodeSettingsString(KEY_PREFIX + guid))
    }

    @Synchronized
    fun save(guid: String, entry: FinalMaskHistoryEntry) {
        if (guid.isBlank() || entry.candidateId.isBlank()) return
        try {
            val updated = FinalMaskFinder.addHistory(load(guid), entry)
            MmkvManager.encodeSettings(KEY_PREFIX + guid, FinalMaskFinder.encodeHistory(updated))
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to save FinalMask history", e)
        }
    }

    @Synchronized
    fun clear(guid: String) {
        if (guid.isBlank()) return
        try {
            MmkvManager.encodeSettings(KEY_PREFIX + guid, "[]")
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to clear FinalMask history", e)
        }
    }
}
