package com.v2ray.ang.ui.mobile

import android.content.Context
import android.os.Bundle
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.core.AetherDelayTester
import com.v2ray.ang.core.CoreConfigContextBuilder
import com.v2ray.ang.core.CoreConfigManager
import com.v2ray.ang.core.CoreNativeManager
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.dto.entities.ProfileEntry
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.extension.toastSuccess
import com.v2ray.ang.handler.FinalMaskCandidate
import com.v2ray.ang.handler.FinalMaskFinder
import com.v2ray.ang.handler.FinalMaskHistoryEntry
import com.v2ray.ang.handler.FinalMaskHistoryStore
import com.v2ray.ang.handler.FinalMaskResult
import com.v2ray.ang.handler.FinalMaskSearchSession
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.ui.mobile.base.BaseComponentActivity
import com.v2ray.ang.ui.mobile.compose.AppTopBar
import com.v2ray.ang.ui.mobile.compose.colorPing
import com.v2ray.ang.ui.mobile.compose.colorPingRed
import com.v2ray.ang.ui.mobile.compose.verticalScrollbar
import com.v2ray.ang.util.LogUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * SaeidPG: the opt-in, on-demand Auto FinalMask Finder.
 *
 * Tests a small curated set of finalMask / noise candidates — or Aether fragment presets for an Aether profile —
 * through the app's existing delay tester, one at a time, without writing anything to storage until the user taps
 * Apply. Nothing runs automatically or in the background. Incompatible families (TLS Fragment on REALITY,
 * Hysteria2, TUIC or QUIC transports) are skipped and labelled with the reason.
 */
class FinalMaskFinderActivity : BaseComponentActivity() {

    private val guid by lazy { intent.getStringExtra(EXTRA_GUID).orEmpty() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    @Composable
    override fun ScreenContent() {
        FinalMaskFinderScreen(guid = guid, onBackClick = { finish() })
    }

    companion object {
        const val EXTRA_GUID = "guid"
    }
}

private suspend fun measureCandidate(
    context: Context,
    guid: String,
    profile: ProfileItem,
    candidate: FinalMaskCandidate,
    batch: String,
): Long {
    val candidateProfile = FinalMaskFinder.applyCandidate(profile, candidate) ?: return -1L
    val url = SettingsManager.getDelayTestUrl()
    return try {
        if (candidateProfile.configType == EConfigType.AETHER &&
            !CoreConfigContextBuilder.isChained(ProfileEntry(guid, candidateProfile))
        ) {
            return AetherDelayTester.measure(context, guid, candidateProfile, url)
        }
        // Copy-on-read transform: the candidate is built into a configuration for this measurement only; the stored
        // profile is never touched here.
        val transform: (ProfileItem) -> ProfileItem = { stored ->
            FinalMaskFinder.applyCandidate(stored, candidate) ?: stored
        }
        val configResult = withContext(Dispatchers.Default) {
            CoreConfigManager.getV2rayConfig4Speedtest(context, guid, transform)
        }
        if (!configResult.status) return -1L
        withContext(Dispatchers.IO) {
            CoreNativeManager.initCoreEnv(context.applicationContext)
            CoreNativeManager.measureOutboundDelay(configResult.content, url, batch)
        }
    } catch (e: Exception) {
        LogUtil.e(com.v2ray.ang.AppConfig.TAG, "FinalMask Finder: measurement failed", e)
        -1L
    }
}

@Composable
fun FinalMaskFinderScreen(guid: String, onBackClick: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    var loaded by remember { mutableStateOf(false) }
    var profile by remember { mutableStateOf<ProfileItem?>(null) }
    var candidates by remember { mutableStateOf<List<FinalMaskCandidate>>(emptyList()) }
    var skipped by remember { mutableStateOf<List<com.v2ray.ang.handler.SkippedMaskGroup>>(emptyList()) }
    var results by remember { mutableStateOf<List<FinalMaskResult>>(emptyList()) }
    var history by remember { mutableStateOf<List<FinalMaskHistoryEntry>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var tested by remember { mutableStateOf(0) }
    var total by remember { mutableStateOf(0) }
    var best by remember { mutableStateOf<FinalMaskResult?>(null) }
    var session by remember { mutableStateOf<FinalMaskSearchSession?>(null) }
    var batchId by remember { mutableStateOf<String?>(null) }
    var appliedTitle by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(guid) {
        val loadedProfile = withContext(Dispatchers.IO) { MmkvManager.decodeServerConfig(guid) }
        val storedHistory = withContext(Dispatchers.IO) { FinalMaskHistoryStore.load(guid) }
        profile = loadedProfile
        if (loadedProfile != null) {
            candidates = FinalMaskFinder.candidatesFor(loadedProfile)
            skipped = FinalMaskFinder.skippedFor(loadedProfile)
        }
        history = storedHistory
        loaded = true
    }

    fun startSearch() {
        val target = profile ?: return
        if (searching || candidates.isEmpty()) return
        searching = true
        tested = 0
        total = candidates.size
        best = null
        results = emptyList()
        appliedTitle = null
        val batch = UUID.randomUUID().toString()
        batchId = batch
        val newSession = FinalMaskSearchSession(
            candidates = candidates,
            measure = { candidate -> measureCandidate(context, guid, target, candidate, batch) },
            onProgress = { done, all, bestNow ->
                scope.launch(Dispatchers.Main.immediate) {
                    tested = done
                    total = all
                    best = bestNow
                }
            },
        )
        session = newSession
        scope.launch {
            val ranked = withContext(Dispatchers.IO) { newSession.run() }
            if (session !== newSession) return@launch
            searching = false
            results = ranked
            val ok = ranked.filter { it.delayMillis >= 0L }
            if (ok.isNotEmpty()) {
                val saved = withContext(Dispatchers.IO) {
                    val now = System.currentTimeMillis()
                    ok.forEach { result ->
                        FinalMaskHistoryStore.save(
                            guid,
                            FinalMaskFinder.historyEntry(result.candidate, result.delayMillis, now)
                        )
                    }
                    FinalMaskHistoryStore.load(guid)
                }
                history = saved
            }
        }
    }

    fun stopSearch() {
        session?.cancel()
        batchId?.let { id -> CoreNativeManager.cancelOutboundDelays(id) }
        searching = false
    }

    fun applyCandidate(candidate: FinalMaskCandidate) {
        scope.launch {
            val current = withContext(Dispatchers.IO) { MmkvManager.decodeServerConfig(guid) }
            if (current == null) {
                context.toastError(R.string.final_mask_finder_not_found)
                return@launch
            }
            val updated = FinalMaskFinder.applyCandidate(current, candidate)
            if (updated == null) {
                context.toastError(R.string.final_mask_finder_incompatible)
                return@launch
            }
            val saved = withContext(Dispatchers.IO) {
                try {
                    MmkvManager.encodeServerConfig(guid, updated)
                    true
                } catch (e: Exception) {
                    LogUtil.e(com.v2ray.ang.AppConfig.TAG, "FinalMask Finder: failed to save profile", e)
                    false
                }
            }
            if (!saved) {
                context.toastError(R.string.toast_failure)
                return@launch
            }
            profile = updated
            appliedTitle = candidate.title
            if (MmkvManager.getSelectServer() == guid) LauncherManager.restartService(context)
            context.toastSuccess(context.getString(R.string.final_mask_finder_applied, candidate.title))
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            AppTopBar(
                title = stringResource(R.string.final_mask_finder_title),
                onBackClick = onBackClick,
                isLoading = searching,
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                // SaeidPG 2.4.9-Spg4: the scroll ends clear of the system navigation bar.
                .navigationBarsPadding()
                .padding(16.dp)
                .verticalScrollbar(scrollState)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (!loaded) {
                Text(stringResource(R.string.final_mask_finder_loading), style = MaterialTheme.typography.bodyMedium)
            } else if (profile == null) {
                Text(
                    stringResource(R.string.final_mask_finder_not_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            } else {
                val current = profile!!
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = current.remarks.ifBlank { stringResource(R.string.final_mask_finder_unnamed) },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${current.configType.name} · ${current.network ?: "tcp"} · ${current.security ?: "none"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.final_mask_finder_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (skipped.isNotEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = stringResource(R.string.final_mask_finder_skipped),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            skipped.forEach { group ->
                                Text(
                                    text = "${group.title}: ${group.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                if (candidates.isEmpty()) {
                    Text(
                        stringResource(R.string.final_mask_finder_no_candidates),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(onClick = { if (searching) stopSearch() else startSearch() }) {
                            Text(
                                stringResource(
                                    if (searching) R.string.final_mask_finder_stop else R.string.final_mask_finder_search
                                )
                            )
                        }
                        best?.let { bestResult ->
                            OutlinedButton(
                                enabled = !searching,
                                onClick = { applyCandidate(bestResult.candidate) }
                            ) {
                                Text(stringResource(R.string.final_mask_finder_apply_best))
                            }
                        }
                    }
                    if (searching || tested > 0) {
                        if (searching) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        Text(
                            text = stringResource(R.string.final_mask_finder_testing, tested, total),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        best?.let { bestResult ->
                            Text(
                                text = stringResource(
                                    R.string.final_mask_finder_best_so_far,
                                    bestResult.candidate.title,
                                    bestResult.delayMillis
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = colorPing
                            )
                        }
                    }
                }

                appliedTitle?.let { title ->
                    Text(
                        text = stringResource(R.string.final_mask_finder_applied, title),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colorPing
                    )
                }

                if (results.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.final_mask_finder_results),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    results.forEach { result ->
                        ResultCard(result = result, searching = searching, onApply = { applyCandidate(result.candidate) })
                    }
                }

                if (history.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.final_mask_finder_history),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            scope.launch {
                                val cleared = withContext(Dispatchers.IO) {
                                    FinalMaskHistoryStore.clear(guid)
                                    FinalMaskHistoryStore.load(guid)
                                }
                                history = cleared
                            }
                        }) {
                            Text(stringResource(R.string.final_mask_finder_clear_history))
                        }
                    }
                    history.forEach { entry ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.title,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (entry.delayMillis >= 0L) "${entry.delayMillis} ms"
                                else stringResource(R.string.final_mask_finder_failed),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (entry.delayMillis >= 0L) colorPing else colorPingRed
                            )
                            TextButton(onClick = {
                                applyCandidate(FinalMaskFinder.candidateFromHistory(entry))
                            }) {
                                Text(stringResource(R.string.final_mask_finder_apply))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ResultCard(result: FinalMaskResult, searching: Boolean, onApply: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = result.candidate.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (result.candidate.detail.isNotBlank()) {
                    Text(
                        text = result.candidate.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(
                text = if (result.delayMillis >= 0L) "${result.delayMillis} ms"
                else stringResource(R.string.final_mask_finder_failed),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (result.delayMillis >= 0L) colorPing else colorPingRed
            )
            TextButton(enabled = !searching && result.delayMillis >= 0L, onClick = onApply) {
                Text(stringResource(R.string.final_mask_finder_apply))
            }
        }
    }
}
