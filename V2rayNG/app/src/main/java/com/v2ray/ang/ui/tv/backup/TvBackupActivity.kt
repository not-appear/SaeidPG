package com.v2ray.ang.ui.tv.backup

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.v2ray.ang.R
import com.v2ray.ang.extension.toast
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.SaeidPImportPreviewDialog
import com.v2ray.ang.ui.mobile.compose.SaeidPImportResultDialog
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.vm.BackupViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class TvBackupActivity : BaseComponentActivity() {
    private val viewModel: BackupViewModel by viewModels()
    private val createBackup = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) viewModel.exportBackupToUri(cacheDir, getString(R.string.app_name), uri)
    }
    private val openBackup = registerForActivityResult(BackupPicker()) { uri ->
        if (uri != null) viewModel.restoreFromUri(cacheDir, uri)
    }
    private val openSaeidP = registerForActivityResult(BackupPicker()) { uri ->
        if (uri != null) viewModel.prepareSaeidPImport(cacheDir, uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.viewModelEvent.collect { event ->
                    when (event) {
                        is BackupViewModel.BackupViewModelEvent.ShareFile -> shareFile(event.filePath)
                        BackupViewModel.BackupViewModelEvent.RestoreSuccess -> {
                            withContext(Dispatchers.IO) { SettingsManager.initApp(this@TvBackupActivity) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    override fun ScreenContent() {
        val loading by viewModel.isLoading.collectAsStateWithLifecycle()
        val config by viewModel.webDavConfig.collectAsStateWithLifecycle()
        val saeidPPreview by viewModel.saeidPImportPreview.collectAsStateWithLifecycle()
        val saeidPResult by viewModel.saeidPImportResult.collectAsStateWithLifecycle()
        TvBackupScreen(loading, config, onBack = ::finish, onBackup = ::backup, onRestore = ::restore,
            onImportSaeidP = { launchPicker(openSaeidP, "*/*") },
            onShare = { viewModel.shareBackup(cacheDir, getString(R.string.app_name)) },
            onRepair = viewModel::cleanupProfileStorage, onSaveWebDav = viewModel::saveWebDavConfig)
        saeidPPreview?.let { preview ->
            SaeidPImportPreviewDialog(
                preview = preview,
                isApplying = loading,
                onConfirm = { selection -> viewModel.applySaeidPImport(cacheDir, selection) },
                onDismiss = viewModel::dismissSaeidPImportPreview
            )
        }
        saeidPResult?.let { result ->
            SaeidPImportResultDialog(result = result, onDismiss = viewModel::dismissSaeidPImportResult)
        }
    }

    private fun backup(location: TvBackupLocation) {
        val appName = getString(R.string.app_name)
        when (location) {
            TvBackupLocation.Local -> launchPicker(createBackup, viewModel.generateBackupFileName(appName))
            TvBackupLocation.WebDav -> viewModel.backupViaWebDav(cacheDir, appName)
        }
    }

    private fun restore(location: TvBackupLocation) {
        when (location) {
            TvBackupLocation.Local -> launchPicker(openBackup, "*/*")
            TvBackupLocation.WebDav -> viewModel.restoreViaWebDav(cacheDir)
        }
    }

    private fun launchPicker(launcher: ActivityResultLauncher<String>, input: String) {
        try {
            launcher.launch(input)
        } catch (e: ActivityNotFoundException) {
            LogUtil.e(message = "No file manager for local backup or restore", throwable = e)
            toast(R.string.toast_require_file_manager)
        }
    }

    private class BackupPicker : ActivityResultContracts.GetContent() {
        override fun createIntent(context: Context, input: String): Intent =
            Intent.createChooser(super.createIntent(context, input), context.getString(R.string.title_file_chooser))
    }

    private fun shareFile(path: String) {
        val uri = FileProvider.getUriForFile(this, "${packageName}.cache", File(path))
        val share = Intent(Intent.ACTION_SEND).setType("application/zip")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_STREAM, uri)
        startActivity(Intent.createChooser(share, getString(R.string.title_configuration_share)))
    }
}
