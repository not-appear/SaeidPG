package com.v2ray.ang.ui.mobile.compose

import android.app.Activity
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.extension.toast
import com.v2ray.ang.handler.CleanIpScannerContract
import com.v2ray.ang.ui.mobile.CleanIpScannerActivity

/**
 * SaeidPG 2.4.9-Spg6: launches the shared clean-IP scanner in pick mode and returns the tapped clean IP to
 * [onPicked] (used by the Cloudflare dialMode fields in the editors and dialogs).
 *
 * SaeidPG 2.4.9-Spg7: the picked result is validated through [CleanIpScannerContract.normalizePickedIp],
 * and a launch failure (for any reason, e.g. a broken component registration) shows a toast instead of
 * closing the editor.
 */
@Composable
fun rememberCleanIpScannerPicker(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val raw = result.data?.getStringExtra(CleanIpScannerContract.EXTRA_PICKED_IP)
        val ip = CleanIpScannerContract.normalizePickedIp(raw)
        if (CleanIpScannerContract.isValidPickResult(result.resultCode == Activity.RESULT_OK, raw) && ip != null) {
            onPicked(ip)
        }
    }
    val failureText = R.string.toast_failure
    return remember(launcher, context, failureText) {
        {
            val started = runCatching {
                launcher.launch(
                    Intent(context, CleanIpScannerActivity::class.java)
                        .putExtra(CleanIpScannerContract.EXTRA_PICK_MODE, true)
                )
            }.isSuccess
            if (!started) context.toast(failureText)
        }
    }
}

/** SaeidPG 2.4.9-Spg6: the compact "Scan clean IP" button under the Cloudflare dialMode IPv4 / IPv6 fields. */
@Composable
fun CleanIpScanFieldButton(
    label: String,
    onPicked: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val launch = rememberCleanIpScannerPicker(onPicked)
    TextButton(onClick = launch, modifier = modifier.padding(horizontal = 6.dp)) {
        Icon(
            painter = painterResource(R.drawable.ic_clean_ip_24dp),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelLarge)
    }
}
