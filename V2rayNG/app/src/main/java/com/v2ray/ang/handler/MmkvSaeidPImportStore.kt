package com.v2ray.ang.handler

import android.content.Context
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.core.AetherIdentityManager
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.dto.entities.RulesetItem
import com.v2ray.ang.dto.entities.SubscriptionItem
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.ZipUtil
import java.io.File

/**
 * SaeidPG 2.4.9-Spg11: the production [SaeidPImportStore] for the phone. Subscriptions and profiles
 * go through MmkvManager exactly as the rest of the app writes them (profile payloads, the group
 * index, raw CUSTOM configurations, subscription categories); Own List / routing rules / Iran preset
 * through SettingsManager; Aether WARP keys into AetherIdentityManager's work folder; the safety
 * snapshot into `cache/backup/`, away from every store it protects.
 */
class MmkvSaeidPImportStore(
    private val context: Context,
    private val cacheDir: File,
) : SaeidPImportStore {

    override fun listSubscriptions(): List<StoredSubscription> =
        MmkvManager.decodeSubscriptions().map { StoredSubscription(it.guid, it.subscription) }

    override fun saveSubscription(guid: String?, item: SubscriptionItem, category: String?): String? {
        val key = MmkvManager.tryEncodeSubscription(guid ?: "", item) ?: return null
        if (!category.isNullOrBlank()) {
            if (!MmkvManager.trySetSubscriptionCategory(key, category)) {
                LogUtil.w(AppConfig.TAG, "SaeidP import: could not store the category of subscription $key")
            }
        }
        return key
    }

    override fun listProfiles(subId: String): List<StoredProfile> =
        MmkvManager.decodeServerList(subId).mapNotNull { guid ->
            val profile = MmkvManager.decodeServerConfig(guid) ?: return@mapNotNull null
            StoredProfile(guid, profile, MmkvManager.decodeServerRaw(guid))
        }

    override fun saveProfile(guid: String?, profile: ProfileItem, rawConfig: String?): String? = try {
        if (rawConfig != null) {
            MmkvManager.encodeServerConfigWithRaw(guid ?: "", profile, rawConfig)
        } else {
            MmkvManager.encodeServerConfig(guid ?: "", profile)
        }
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "SaeidP import: failed to save a profile", e)
        null
    }

    override fun deleteProfile(guid: String): Boolean = try {
        MmkvManager.tryRemoveServer(guid)
    } catch (e: Exception) {
        LogUtil.e(AppConfig.TAG, "SaeidP import: failed to remove an old profile", e)
        false
    }

    override fun directExceptionEntries(): List<String> = SettingsManager.getDirectExceptions()

    override fun directExceptionsEnabled(): Boolean = SettingsManager.getDirectExceptionsEnabled()

    override fun saveDirectExceptions(entries: List<String>, enabled: Boolean) {
        SettingsManager.setDirectExceptions(entries)
        SettingsManager.setDirectExceptionsEnabled(enabled)
    }

    override fun storedRoutingRulesets(): List<RulesetItem> =
        SettingsManager.changeRoutingRulesets { MmkvManager.decodeRoutingRulesets()?.toList().orEmpty() }

    override fun saveRoutingRulesets(rules: List<RulesetItem>) {
        val saved = SettingsManager.changeRoutingRulesets {
            MmkvManager.encodeRoutingRulesets(rules.toMutableList())
        }
        if (!saved) throw SaeidPImportException(SaeidPImportError.WRITE_FAILED, "routing rules")
    }

    override fun iranPresetMode(): String = SettingsManager.getIranPresetMode()

    override fun saveIranPresetMode(mode: String) {
        SettingsManager.setIranPresetMode(mode)
    }

    override fun aetherKeyFilesPresent(): Set<String> {
        val dir = AetherIdentityManager.workDir(context)
        return SaeidPBackupParser.AETHER_KEY_FILES.filterTo(HashSet()) { name ->
            val file = File(dir, name)
            file.isFile && file.length() > 0
        }
    }

    override fun writeAetherKeyFile(name: String, bytes: ByteArray): Boolean {
        if (name !in SaeidPBackupParser.AETHER_KEY_FILES) return false
        val dir = AetherIdentityManager.workDir(context)
        return try {
            if (!dir.isDirectory && !dir.mkdirs()) return false
            val target = File(dir, name)
            val staging = File(dir, "$name.importing")
            staging.writeBytes(bytes)
            val moved = staging.renameTo(target) ||
                (target.exists() && target.delete() && staging.renameTo(target))
            if (!moved) staging.delete()
            moved
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "SaeidP import: could not write Aether key file $name", e)
            false
        }
    }

    override fun createSafetyBackup(): String? {
        val snapshot = File(cacheDir, "saeidp_safety_${System.nanoTime()}")
        return try {
            if (MMKV.backupAllToDirectory(snapshot.absolutePath) <= 0) return null
            val dir = File(cacheDir, "backup")
            if (!dir.isDirectory && !dir.mkdirs()) return null
            val stamp = BackupNaming.timestamp(System.currentTimeMillis())
            var target = File(dir, "SaeidPG_before_import_$stamp.zip")
            var suffix = 1
            while (target.exists()) {
                target = File(dir, "SaeidPG_before_import_${stamp}_${suffix++}.zip")
            }
            if (ZipUtil.zipFromFolder(snapshot.absolutePath, target.absolutePath)) target.absolutePath else null
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "SaeidP import: safety backup failed", e)
            null
        } finally {
            snapshot.deleteRecursively()
        }
    }
}
