package com.v2ray.ang.vm

import android.app.Application
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.tencent.mmkv.MMKV
import com.v2ray.ang.AppConfig
import com.v2ray.ang.R
import com.v2ray.ang.dto.entities.WebDavConfig
import com.v2ray.ang.handler.AndroidSaeidPBackupReader
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.MmkvSaeidPImportStore
import com.v2ray.ang.handler.SaeidPBackupData
import com.v2ray.ang.handler.SaeidPBackupImporter
import com.v2ray.ang.handler.SaeidPImportError
import com.v2ray.ang.handler.SaeidPImportException
import com.v2ray.ang.handler.SaeidPImportPreview
import com.v2ray.ang.handler.SaeidPImportResult
import com.v2ray.ang.handler.SaeidPImportSelection
import com.v2ray.ang.handler.SettingsChangeManager
import com.v2ray.ang.handler.WebDavManager
import com.v2ray.ang.util.BackupCrypto
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.ZipUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Locale

class BackupViewModel(application: Application) : BaseViewModel(application) {

    private val _webDavConfig = MutableStateFlow(MmkvManager.decodeWebDavConfig())
    val webDavConfig: StateFlow<WebDavConfig?> = _webDavConfig.asStateFlow()

    sealed interface BackupViewModelEvent : ViewModelEvent {
        data class ShareFile(val filePath: String) : BackupViewModelEvent
        object RestoreSuccess : BackupViewModelEvent
        object RequestRestorePassword : BackupViewModelEvent
    }

    private val _backupPasswordSet = MutableStateFlow(!storedBackupPassword().isNullOrEmpty())
    val backupPasswordSet: StateFlow<Boolean> = _backupPasswordSet.asStateFlow()

    // Encrypted backup waiting for the user to type its password. The file
    // stays in cache until restore succeeds, is cancelled, or the password
    // is rejected and the user dismisses the prompt.
    private var pendingRestoreFile: File? = null

    private fun storedBackupPassword(): String? =
        MmkvManager.decodeSettingsString(AppConfig.PREF_BACKUP_PASSWORD)

    // SaeidPG 2.4.9-Spg11: import from SaeidP (Windows) backup. The parsed backup stays in memory until
    // the preview is confirmed or dismissed; nothing is written to MMKV before the confirmation.
    private var saeidPImportData: SaeidPBackupData? = null

    @Suppress("PropertyName")
    private val _saeidPImportPreview = MutableStateFlow<SaeidPImportPreview?>(null)
    val saeidPImportPreview: StateFlow<SaeidPImportPreview?> = _saeidPImportPreview.asStateFlow()

    @Suppress("PropertyName")
    private val _saeidPImportResult = MutableStateFlow<SaeidPImportResult?>(null)
    val saeidPImportResult: StateFlow<SaeidPImportResult?> = _saeidPImportResult.asStateFlow()

    /** Reads and validates a SaeidP_Backup_*.zip and shows the preview; writes nothing to storage. */
    fun prepareSaeidPImport(cacheDir: File, uri: Uri) {
        if (isLoading.value) return
        launchLoading {
            val data = try {
                withContext(Dispatchers.IO) {
                    val stageDir = File(cacheDir, "saeidp_import_${System.nanoTime()}")
                    try {
                        if (!stageDir.mkdirs()) throw IOException("Unable to create the import folder")
                        val zipFile = File(stageDir, "backup.zip")
                        app.contentResolver.openInputStream(uri)?.use { input ->
                            zipFile.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw SaeidPImportException(SaeidPImportError.READ_FAILED)
                        AndroidSaeidPBackupReader.read(zipFile, stageDir)
                    } finally {
                        stageDir.deleteRecursively()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SaeidPImportException) {
                LogUtil.w(AppConfig.TAG, "SaeidP import: backup rejected (${e.error})")
                toastError(saeidPImportErrorMessage(e))
                null
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "SaeidP import: failed to read the backup", e)
                toastError(R.string.saeidp_import_error_generic)
                null
            }
            if (data != null) {
                saeidPImportData = data
                _saeidPImportPreview.value = SaeidPBackupImporter.preview(data)
            }
        }
    }

    /** Applies the confirmed selection after a silent safety snapshot; reports counts in [saeidPImportResult]. */
    fun applySaeidPImport(cacheDir: File, selection: SaeidPImportSelection) {
        val data = saeidPImportData ?: return
        if (isLoading.value) return
        launchLoading {
            val result = try {
                withContext(Dispatchers.IO) {
                    val store = MmkvSaeidPImportStore(app, cacheDir)
                    SaeidPBackupImporter.apply(data, selection, store)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SaeidPImportException) {
                LogUtil.w(AppConfig.TAG, "SaeidP import: stopped (${e.error})")
                toastError(saeidPImportErrorMessage(e))
                null
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "SaeidP import: failed to apply", e)
                toastError(R.string.saeidp_import_error_generic)
                null
            }
            if (result != null) {
                saeidPImportData = null
                _saeidPImportPreview.value = null
                _saeidPImportResult.value = result
                if (result.profilesAdded + result.profilesUpdated + result.groupsCreated + result.groupsUpdated > 0 ||
                    result.routingRulesImported > 0 || result.directExceptionsImported > 0 || result.iranPresetApplied
                ) {
                    SettingsChangeManager.makeSetupGroupTab()
                    SettingsChangeManager.makeRestartService()
                }
            }
        }
    }

    fun dismissSaeidPImportPreview() {
        if (isLoading.value) return
        saeidPImportData = null
        _saeidPImportPreview.value = null
    }

    fun dismissSaeidPImportResult() {
        _saeidPImportResult.value = null
    }

    private fun saeidPImportErrorMessage(e: SaeidPImportException): String = when (e.error) {
        SaeidPImportError.READ_FAILED -> getString(R.string.saeidp_import_error_read)
        SaeidPImportError.NOT_A_SAEIDP_BACKUP -> getString(R.string.saeidp_import_error_not_backup)
        SaeidPImportError.UNSAFE_ENTRY -> getString(R.string.saeidp_import_error_unsafe, e.detail.orEmpty())
        SaeidPImportError.DATABASE_UNREADABLE -> getString(R.string.saeidp_import_error_db)
        SaeidPImportError.SAFETY_BACKUP_FAILED -> getString(R.string.saeidp_import_error_backup)
        SaeidPImportError.NOTHING_TO_IMPORT -> getString(R.string.saeidp_import_error_nothing)
        SaeidPImportError.WRITE_FAILED -> getString(R.string.saeidp_import_error_generic)
    }

    /** Empty password turns backup encryption off. */
    fun saveBackupPassword(password: String) {
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) {
                    MmkvManager.encodeSettings(
                        AppConfig.PREF_BACKUP_PASSWORD,
                        password.ifEmpty { null }
                    )
                }
                if (saved) {
                    _backupPasswordSet.value = password.isNotEmpty()
                    toastSuccess(R.string.toast_success)
                } else {
                    toastError(R.string.toast_failure)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to save backup password", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    fun restoreWithPassword(cacheDir: File, password: String) {
        val pending = pendingRestoreFile ?: return
        if (isLoading.value) return
        launchLoading {
            when (val result = performRestore(cacheDir, pending, password.toCharArray())) {
                is RestoreResult.Success -> {
                    clearPendingRestore()
                    toastSuccess(R.string.toast_success)
                    _viewModelEvent.send(BackupViewModelEvent.RestoreSuccess)
                }
                is RestoreResult.NeedPassword -> {
                    // Wrong password: nothing was restored; ask again.
                    toastError(R.string.toast_wrong_backup_password)
                    _viewModelEvent.send(BackupViewModelEvent.RequestRestorePassword)
                }
                is RestoreResult.Error -> {
                    clearPendingRestore()
                    toastError(result.message)
                }
            }
        }
    }

    fun cancelPendingRestore() {
        clearPendingRestore()
    }

    private fun clearPendingRestore() {
        pendingRestoreFile?.delete()
        pendingRestoreFile = null
    }

    fun saveWebDavConfig(config: WebDavConfig) {
        viewModelScope.launch {
            try {
                val saved = withContext(Dispatchers.IO) { MmkvManager.encodeWebDavConfig(config) }
                if (saved) {
                    _webDavConfig.value = config
                    toastSuccess(R.string.toast_success)
                } else {
                    LogUtil.e(AppConfig.TAG, "WebDAV configuration write rejected")
                    toastError(R.string.toast_failure)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to save WebDAV configuration", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    fun cleanupProfileStorage() {
        if (isLoading.value) return
        launchLoading {
            try {
                val removed = withContext(Dispatchers.IO) {
                    MmkvManager.removeOrphanedServerProfiles()
                }
                if (removed == null) {
                    toastError(R.string.toast_profile_storage_cleanup_skipped)
                } else {
                    toastSuccess(getString(R.string.toast_profile_storage_cleanup, removed))
                }
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to clean up profile storage", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    /**
     * SaeidPG 2.4.9-Spg6: `SaeidPG_Backup_YYYY-MM-DD_HH-mm.zip` (see [BackupNaming]) — the local export name,
     * the shared file name and the WebDAV temp archive all come from here. Restore never parses the name, so
     * backups with the old `<app>_yyyy-MM-dd-HH-mm-ss.zip` format (and SaeidNG's) keep restoring exactly.
     */
    fun generateBackupFileName(appName: String): String =
        com.v2ray.ang.handler.BackupNaming.fileName(appName, System.currentTimeMillis())

    fun shareBackup(cacheDir: File, appName: String) {
        launchFileOperation("share backup") {
            val archive = backupConfigurationToCache(cacheDir, appName, forShare = true) ?: return@launchFileOperation
            try {
                _viewModelEvent.send(BackupViewModelEvent.ShareFile(archive.absolutePath))
            } catch (e: CancellationException) {
                archive.delete()
                throw e
            }
        }
    }

    fun exportBackupToUri(cacheDir: File, appName: String, targetUri: Uri) {
        if (isLoading.value) return
        launchLoading {
            withContext(Dispatchers.IO) {
                var cacheFile: File? = null
                try {
                    cacheFile = backupConfigurationToCache(cacheDir, appName) ?: return@withContext
                    app.contentResolver.openOutputStream(targetUri)?.use { output ->
                        cacheFile.inputStream().use { input ->
                            input.copyTo(output)
                        }
                    } ?: throw IOException("Unable to open output stream for targetUri: $targetUri")

                    toastSuccess(R.string.toast_success)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to copy backup to Uri", e)
                    toastError(R.string.toast_failure)
                } finally {
                    cacheFile?.delete()
                }
            }
        }
    }

    fun restoreFromUri(cacheDir: File, uri: Uri) {
        if (isLoading.value) return
        launchLoading {
            withContext(Dispatchers.IO) {
                var tempFile: File? = null
                try {
                    tempFile = File(cacheDir.absolutePath, "${System.currentTimeMillis()}.zip")
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        tempFile.outputStream().use { fileOut ->
                            input.copyTo(fileOut)
                        }
                    } ?: throw IOException("Unable to open input stream for Uri: $uri")

                    when (val result = performRestore(cacheDir, tempFile)) {
                        is RestoreResult.Success -> {
                            toastSuccess(R.string.toast_success)
                            _viewModelEvent.send(BackupViewModelEvent.RestoreSuccess)
                        }
                        is RestoreResult.NeedPassword -> {
                            pendingRestoreFile = tempFile
                            tempFile = null // kept for the password prompt
                            _viewModelEvent.send(BackupViewModelEvent.RequestRestorePassword)
                        }
                        is RestoreResult.Error -> toastError(result.message)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Error during file restore from Uri", e)
                    toastError(R.string.toast_failure)
                } finally {
                    tempFile?.delete()
                }
            }
        }
    }

    fun backupViaWebDav(cacheDir: File, appName: String) {
        val config = _webDavConfig.value
        if (config == null || (config.baseUrl.isEmpty())) {
            toastError(R.string.title_webdav_config_setting_unknown)
            return
        }

        launchFileOperation("upload WebDAV backup") {
            val archive = backupConfigurationToCache(cacheDir, appName) ?: return@launchFileOperation
            try {
                WebDavManager.init(config)
                if (WebDavManager.uploadFile(archive, AppConfig.WEBDAV_BACKUP_FILE_NAME)) {
                    toastSuccess(R.string.toast_success)
                } else {
                    toastError(R.string.toast_failure)
                }
            } finally {
                archive.delete()
            }
        }
    }

    fun restoreViaWebDav(cacheDir: File) {
        val config = _webDavConfig.value
        if (config == null || (config.baseUrl.isEmpty())) {
            toastError(R.string.title_webdav_config_setting_unknown)
            return
        }

        launchFileOperation("download WebDAV backup") {
            val target = File.createTempFile("download_", ".zip", cacheDir)
            try {
                WebDavManager.init(config)
                val ok = WebDavManager.downloadFile(AppConfig.WEBDAV_BACKUP_FILE_NAME, target)
                if (!ok) {
                    toastError(R.string.toast_failure)
                    return@launchFileOperation
                }

                when (val result = performRestore(cacheDir, target)) {
                    is RestoreResult.Success -> {
                        toastSuccess(R.string.toast_success)
                        _viewModelEvent.send(BackupViewModelEvent.RestoreSuccess)
                    }
                    is RestoreResult.NeedPassword -> {
                        pendingRestoreFile = target
                        _viewModelEvent.send(BackupViewModelEvent.RequestRestorePassword)
                        return@launchFileOperation // keep target for the prompt
                    }
                    is RestoreResult.Error -> toastError(result.message)
                }
            } finally {
                if (pendingRestoreFile != target) target.delete()
            }
        }
    }

    private fun launchFileOperation(operation: String, block: suspend () -> Unit) {
        if (isLoading.value) return
        launchLoading {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to $operation", e)
                toastError(R.string.toast_failure)
            }
        }
    }

    private fun backupConfigurationToCache(cacheDir: File, appName: String, forShare: Boolean = false): File? {
        val snapshot = File(cacheDir, "backup_${System.nanoTime()}")
        try {
            if (MMKV.backupAllToDirectory(snapshot.absolutePath) > 0) {
                val archive = if (forShare) {
                    File(cacheDir, generateBackupFileName(appName))
                } else {
                    File.createTempFile(appName, ".zip", cacheDir)
                }
                if (ZipUtil.zipFromFolder(snapshot.absolutePath, archive.absolutePath)) {
                    val password = storedBackupPassword()
                    if (password.isNullOrEmpty()) return archive
                    // Encrypt before the file leaves the app (local export,
                    // share, WebDAV upload); the plain zip never persists.
                    val encrypted = File(cacheDir, archive.name)
                    val plain = File(cacheDir, "plain_${System.nanoTime()}.zip")
                    archive.renameTo(plain)
                    try {
                        BackupCrypto.encryptFile(plain, encrypted, password.toCharArray())
                        return encrypted
                    } finally {
                        plain.delete()
                    }
                }
                archive.delete()
            }
            toastError(R.string.toast_failure)
            return null
        } finally {
            snapshot.deleteRecursively()
        }
    }

    private sealed interface RestoreResult {
        object Success : RestoreResult
        object NeedPassword : RestoreResult
        data class Error(val message: String) : RestoreResult
    }

    /* Decrypts first when the backup is encrypted: the typed password when
       given, otherwise the stored backup password. Wrong or missing password
       yields NeedPassword and restores nothing. Plain legacy backups restore
       exactly as before. */
    private suspend fun performRestore(
        cacheDir: File,
        zipFile: File,
        typedPassword: CharArray? = null
    ): RestoreResult = withContext(Dispatchers.IO) {
        var plainFile: File? = null
        try {
            val effective = if (BackupCrypto.isEncrypted(zipFile)) {
                val password = typedPassword
                    ?: storedBackupPassword()?.takeIf { it.isNotEmpty() }?.toCharArray()
                    ?: return@withContext RestoreResult.NeedPassword
                val decrypted = File(cacheDir, "decrypted_${System.nanoTime()}.zip")
                try {
                    BackupCrypto.decryptFile(zipFile, decrypted, password)
                } catch (e: BackupCrypto.WrongPasswordException) {
                    return@withContext RestoreResult.NeedPassword
                }
                plainFile = decrypted
                decrypted
            } else {
                zipFile
            }

            val backupDir = File(cacheDir, "restore_${System.nanoTime()}")
            try {
                ZipUtil.restoreToFolder(effective, backupDir.absolutePath)?.let {
                    return@withContext RestoreResult.Error(it)
                }
                val count = MMKV.restoreAllFromDirectory(backupDir.absolutePath)
                if (count <= 0) {
                    return@withContext RestoreResult.Error(getString(R.string.toast_failure))
                }
                _webDavConfig.value = MmkvManager.decodeWebDavConfig()
                _backupPasswordSet.value = !storedBackupPassword().isNullOrEmpty()
                SettingsChangeManager.makeSetupGroupTab()
                SettingsChangeManager.makeRestartService()
                RestoreResult.Success
            } finally {
                backupDir.deleteRecursively()
            }
        } finally {
            plainFile?.delete()
        }
    }

    override fun onCleared() {
        saeidPImportData = null
        super.onCleared()
    }
}
