package com.v2ray.ang.ui.mobile

import android.os.Bundle
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.SurvivalBundleStore
import com.v2ray.ang.handler.SurvivalOnboarding
import com.v2ray.ang.handler.SurvivalStatus
import com.v2ray.ang.ui.mobile.base.HelperBaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.util.QRCodeDecoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * SaeidPG 2.4.9-Spg16: encrypted survival bundle settings — the status badge (source, updatedAt, bundleVersion),
 * the passphrase (stored Keystore-wrapped), the optional Tier-3 custom mirror URL (blank by default), the refresh
 * button (GitHub → Altare → Custom) and the offline family onboarding QR (shown only after unlocking, generated
 * strictly on-device, never logged or sent).
 *
 * SaeidPG 2.4.9-Spg17: the custom mirror URL is masked exactly like the passphrase — once saved it is never shown
 * in plain text (the field stays empty with a «Saved ✓» hint and a new URL replaces it); «Scan settings QR» beside
 * «Show settings QR» reads the family onboarding QR on the receiving phone and stores its passphrase + mirror;
 * and the whole screen keeps clear of Android's bottom navigation bar.
 */
class SurvivalBundleActivity : HelperBaseComponentActivity() {

    private var scannedQr by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        SurvivalBundleScreen(
            onBackClick = { finish() },
            onScanQrClick = { launchQRCodeScanner { text -> scannedQr = text } },
            scannedQr = scannedQr,
            onScannedQrConsumed = { scannedQr = null }
        )
    }
}

@Composable
fun SurvivalBundleScreen(
    onBackClick: () -> Unit,
    onScanQrClick: () -> Unit = {},
    scannedQr: String? = null,
    onScannedQrConsumed: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<SurvivalStatus?>(null) }
    var passphrase by rememberSaveable { mutableStateOf("") }
    var customUrl by rememberSaveable { mutableStateOf("") }
    var hasCustomUrl by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var hasPassphrase by remember { mutableStateOf(false) }
    var showQr by remember { mutableStateOf(false) }
    var qrBitmap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

    fun reload() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                Triple(SurvivalBundleStore.status(), SurvivalBundleStore.customMirrorUrl().isNotBlank(), SurvivalBundleStore.hasPassphrase())
            }
            status = loaded.first
            hasCustomUrl = loaded.second
            hasPassphrase = loaded.third
        }
    }

    LaunchedEffect(Unit) { reload() }

    // SaeidPG 2.4.9-Spg17: a scanned family QR carries the passphrase and (optionally) the Tier-3 mirror URL; both
    // are stored the same way as typed — the passphrase Keystore-wrapped, the URL in MMKV, never shown again.
    LaunchedEffect(scannedQr) {
        val raw = scannedQr ?: return@LaunchedEffect
        val payload = SurvivalOnboarding.parseQrPayload(raw)
        if (payload == null) {
            message = "این QR مربوط به تنظیمات بستهٔ SaeidPG نیست"
            onScannedQrConsumed()
            return@LaunchedEffect
        }
        val stored = withContext(Dispatchers.IO) {
            val passOk = SurvivalBundleStore.storePassphrase(payload.passphrase)
            val urlOk = payload.customUrl?.let { SurvivalBundleStore.saveCustomMirrorUrl(it) } ?: true
            passOk && urlOk
        }
        message = if (stored) "تنظیمات از QR خوانده و ذخیره شد ✓" else "ذخیرهٔ تنظیمات از QR ممکن نشد"
        onScannedQrConsumed()
        reload()
    }

    fun refresh() {
        if (busy) return
        scope.launch {
            busy = true
            val typed = passphrase.trim()
            if (typed.isNotEmpty()) {
                val stored = withContext(Dispatchers.IO) { SurvivalBundleStore.storePassphrase(typed) }
                if (!stored) {
                    message = "ذخیرهٔ رمز ممکن نشد"
                    busy = false
                    return@launch
                }
                passphrase = ""
            }
            // The field starts empty even when a mirror URL is saved (it is masked), so only a newly typed URL is
            // saved; an empty field leaves the saved one untouched.
            if (customUrl.isNotBlank()) {
                val urlOk = withContext(Dispatchers.IO) { SurvivalBundleStore.saveCustomMirrorUrl(customUrl) }
                if (!urlOk) {
                    message = "آدرس آینهٔ سفارشی باید یک نشانی https با دامنهٔ درست باشد (یا خالی بماند)"
                    busy = false
                    return@launch
                }
                customUrl = ""
            }
            val outcome = SurvivalBundleStore.refresh()
            val loaded = withContext(Dispatchers.IO) {
                Triple(SurvivalBundleStore.status(), SurvivalBundleStore.customMirrorUrl().isNotBlank(), SurvivalBundleStore.hasPassphrase())
            }
            status = loaded.first
            hasCustomUrl = loaded.second
            hasPassphrase = loaded.third
            message = outcome.message
            busy = false
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.title_survival_bundle),
                onBackClick = onBackClick
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val st = status
            Text(
                text = stringResource(R.string.survival_status_title),
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                text = if (st == null) stringResource(R.string.survival_loading) else statusLine(st),
                color = if (st?.warn == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.bodyMedium
            )
            if (st != null && st.message.isNotBlank()) {
                Text(
                    text = st.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (st.warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.survival_passphrase_label),
                style = MaterialTheme.typography.titleSmall
            )
            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                placeholder = {
                    Text(
                        if (hasPassphrase) stringResource(R.string.survival_passphrase_stored)
                        else stringResource(R.string.survival_passphrase_hint)
                    )
                }
            )
            Text(
                text = stringResource(R.string.survival_passphrase_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Text(
                text = stringResource(R.string.survival_custom_mirror_label),
                style = MaterialTheme.typography.titleSmall
            )
            OutlinedTextField(
                value = customUrl,
                onValueChange = { customUrl = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = {
                    Text(
                        if (hasCustomUrl) stringResource(R.string.survival_custom_mirror_stored)
                        else stringResource(R.string.survival_custom_mirror_hint)
                    )
                }
            )
            Text(
                text = stringResource(R.string.survival_custom_mirror_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = { refresh() },
                enabled = !busy && (passphrase.isNotBlank() || hasPassphrase),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(if (busy) R.string.survival_live_refreshing else R.string.survival_live_refresh))
            }
            if (message.isNotBlank()) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val payload = withContext(Dispatchers.IO) {
                                if (SurvivalBundleStore.hasPassphrase()) SurvivalBundleStore.onboardingQrPayload() else null
                            }
                            qrBitmap = if (payload == null) null else withContext(Dispatchers.Default) {
                                QRCodeDecoder.createQRCode(payload, 720)
                            }
                            showQr = true
                        }
                    },
                    enabled = hasPassphrase,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.survival_show_qr), maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onScanQrClick() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.survival_scan_qr), maxLines = 1)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { SurvivalBundleStore.clearPassphrase() }
                            passphrase = ""
                            message = "رمز بسته پاک شد"
                            reload()
                        }
                    },
                    enabled = hasPassphrase,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.survival_clear_passphrase), maxLines = 1)
                }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            withContext(Dispatchers.IO) { SurvivalBundleStore.saveCustomMirrorUrl("") }
                            customUrl = ""
                            message = "آدرس آینهٔ سفارشی پاک شد"
                            reload()
                        }
                    },
                    enabled = hasCustomUrl,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.survival_clear_custom_mirror), maxLines = 1)
                }
            }

            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { SurvivalBundleStore.resetCachedBundle() }
                        message = "بستهٔ کش پاک شد؛ دفعهٔ بعد از منابع تازه خوانده می‌شود"
                        reload()
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.survival_reset_cache))
            }

            Text(
                text = stringResource(R.string.survival_security_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    if (showQr) {
        AlertDialog(
            onDismissRequest = {
                showQr = false
                qrBitmap = null
            },
            title = { Text(stringResource(R.string.survival_qr_title)) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val bmp = qrBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = stringResource(R.string.survival_qr_title),
                            modifier = Modifier.size(240.dp)
                        )
                    } else {
                        Text(stringResource(R.string.survival_qr_unavailable), textAlign = TextAlign.Center)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.survival_qr_note),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showQr = false
                    qrBitmap = null
                }) {
                    Text(stringResource(R.string.action_ok))
                }
            }
        )
    }
}

private fun statusLine(status: SurvivalStatus): String {
    val parts = mutableListOf<String>()
    parts += "منبع: ${status.sourceLabel}"
    if (status.updatedAt.isNotBlank()) parts += "آخرین بروزرسانی: ${status.updatedAt}"
    if (status.bundleVersion > 0) parts += "نسخهٔ بسته: ${status.bundleVersion}"
    if (status.guideVersion.isNotBlank()) parts += "نسخهٔ راهنما: ${status.guideVersion}"
    return parts.joinToString(" · ")
}
