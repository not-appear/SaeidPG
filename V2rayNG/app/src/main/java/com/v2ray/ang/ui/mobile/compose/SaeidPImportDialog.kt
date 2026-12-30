package com.v2ray.ang.ui.mobile.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.v2ray.ang.R
import com.v2ray.ang.handler.IranPreset
import com.v2ray.ang.handler.SaeidPImportMode
import com.v2ray.ang.handler.SaeidPImportPreview
import com.v2ray.ang.handler.SaeidPImportResult
import com.v2ray.ang.handler.SaeidPImportScope
import com.v2ray.ang.handler.SaeidPImportSelection
import java.io.File

/**
 * SaeidPG 2.4.9-Spg11: the preview shown before anything of a SaeidP (Windows) backup is written.
 * Counts what the archive holds, lets the owner narrow the import to one group (or the ungrouped
 * profiles), pick Merge or Replace and untick any of the three sections. Shared by the phone and the
 * TV Backup & Restore screens; all rows are focusable for D-pad use.
 */
@Composable
fun SaeidPImportPreviewDialog(
    preview: SaeidPImportPreview,
    isApplying: Boolean,
    onConfirm: (SaeidPImportSelection) -> Unit,
    onDismiss: () -> Unit,
) {
    val scopeAll = "__all__"
    val scopeUngrouped = "__ungrouped__"

    val ungrouped = preview.groups.firstOrNull { it.subId == null }
    val namedGroups = preview.groups.filter { it.subId != null }
    val scopeChoices = buildList {
        add(scopeAll to stringResource(R.string.saeidp_import_scope_all))
        namedGroups.forEach { group ->
            val label = group.label?.takeIf { it.isNotBlank() } ?: group.url.ifBlank { "Group" }
            add(group.subId!! to stringResource(R.string.saeidp_import_scope_group, label, group.totalProfiles))
        }
        ungrouped?.let { add(scopeUngrouped to stringResource(R.string.saeidp_import_scope_ungrouped, it.totalProfiles)) }
    }

    var scopeKey by rememberSaveable(preview) { mutableStateOf(scopeAll) }
    if (scopeChoices.none { it.first == scopeKey }) scopeKey = scopeAll
    var mergeMode by rememberSaveable(preview) { mutableStateOf(true) }
    val subsSelectable = preview.totalProfiles > 0 || preview.subscriptionCount > 0
    val routingSelectable = preview.routingRuleCount > 0 || preview.directExceptionsPresent
    val iranSelectable = preview.iranPresetPresent
    var sectionSubs by rememberSaveable(preview) { mutableStateOf(subsSelectable) }
    var sectionRouting by rememberSaveable(preview) { mutableStateOf(routingSelectable) }
    var sectionIran by rememberSaveable(preview) { mutableStateOf(iranSelectable) }

    val selectedScope: SaeidPImportScope = when (scopeKey) {
        scopeAll -> SaeidPImportScope.All
        scopeUngrouped -> SaeidPImportScope.Ungrouped
        else -> SaeidPImportScope.Group(scopeKey)
    }
    val selectedScopeSubs = subsSelectable && sectionSubs
    val selectedScopeRouting = routingSelectable && sectionRouting
    val selectedScopeIran = iranSelectable && sectionIran
    val canImport = !isApplying && (selectedScopeSubs || selectedScopeRouting || selectedScopeIran)

    val separator = stringResource(R.string.saeidp_import_skipped_separator)
    val skippedText = preview.skippedByKind.entries.joinToString(separator) { "${it.key} ×${it.value}" }
    val iranText = iranModeLabel(preview.iranPresetTargetMode)

    AlertDialog(
        onDismissRequest = { if (!isApplying) onDismiss() },
        title = { Text(stringResource(R.string.title_import_from_saeidp), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                SectionLabel(stringResource(R.string.saeidp_import_summary_head))
                Text(
                    stringResource(
                        R.string.saeidp_import_summary_groups,
                        preview.subscriptionCount,
                        preview.totalProfiles,
                        preview.aetherProfiles,
                        preview.customProfiles
                    ),
                    style = MaterialTheme.typography.bodySmall
                )
                if (preview.skippedProfiles > 0) {
                    Text(
                        stringResource(R.string.saeidp_import_summary_skipped, preview.skippedProfiles, skippedText),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    stringResource(R.string.saeidp_import_summary_routing, preview.routingRuleCount, preview.directExceptionCount),
                    style = MaterialTheme.typography.bodySmall
                )
                if (preview.aetherKeyFiles.isNotEmpty() || preview.customFileCount > 0) {
                    Text(
                        stringResource(R.string.saeidp_import_summary_files, preview.aetherKeyFiles.size, preview.customFileCount),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    stringResource(R.string.saeidp_import_summary_iran, iranText),
                    style = MaterialTheme.typography.bodySmall
                )

                SectionLabel(stringResource(R.string.saeidp_import_scope))
                scopeChoices.forEach { (key, label) ->
                    RadioRow(
                        selected = scopeKey == key,
                        title = label,
                        enabled = !isApplying,
                        onClick = { scopeKey = key }
                    )
                }

                SectionLabel(stringResource(R.string.saeidp_import_mode))
                RadioRow(
                    selected = mergeMode,
                    title = stringResource(R.string.saeidp_import_mode_merge),
                    subtitle = stringResource(R.string.saeidp_import_mode_merge_desc),
                    enabled = !isApplying,
                    onClick = { mergeMode = true }
                )
                RadioRow(
                    selected = !mergeMode,
                    title = stringResource(R.string.saeidp_import_mode_replace),
                    subtitle = stringResource(R.string.saeidp_import_mode_replace_desc),
                    enabled = !isApplying,
                    onClick = { mergeMode = false }
                )

                SectionLabel(stringResource(R.string.saeidp_import_sections))
                CheckboxRow(
                    checked = sectionSubs && subsSelectable,
                    title = stringResource(R.string.saeidp_import_section_subscriptions),
                    subtitle = if (subsSelectable) stringResource(R.string.saeidp_import_section_subscriptions_desc)
                    else stringResource(R.string.saeidp_import_section_unavailable),
                    enabled = subsSelectable && !isApplying,
                    onToggle = { sectionSubs = it }
                )
                CheckboxRow(
                    checked = sectionRouting && routingSelectable,
                    title = stringResource(R.string.saeidp_import_section_routing),
                    subtitle = if (routingSelectable) null else stringResource(R.string.saeidp_import_section_unavailable),
                    enabled = routingSelectable && !isApplying,
                    onToggle = { sectionRouting = it }
                )
                CheckboxRow(
                    checked = sectionIran && iranSelectable,
                    title = stringResource(R.string.saeidp_import_section_iran),
                    subtitle = if (iranSelectable) iranText else stringResource(R.string.saeidp_import_section_iran_missing),
                    enabled = iranSelectable && !isApplying,
                    onToggle = { sectionIran = it }
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onConfirm(
                        SaeidPImportSelection(
                            scope = selectedScope,
                            mode = if (mergeMode) SaeidPImportMode.MERGE else SaeidPImportMode.REPLACE,
                            subscriptionsAndProfiles = selectedScopeSubs,
                            routingAndDirect = selectedScopeRouting,
                            iranPreset = selectedScopeIran,
                        )
                    )
                },
                enabled = canImport
            ) {
                if (isApplying) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(stringResource(R.string.saeidp_import_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isApplying) {
                Text(stringResource(R.string.action_cancel))
            }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

/** The summary shown after an import: what was added, updated, removed or skipped, and the safety backup. */
@Composable
fun SaeidPImportResultDialog(result: SaeidPImportResult, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.saeidp_import_done_title), style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    stringResource(R.string.saeidp_import_done_groups, result.groupsCreated, result.groupsUpdated),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    stringResource(
                        R.string.saeidp_import_done_profiles,
                        result.profilesAdded,
                        result.profilesUpdated,
                        result.profilesRemoved,
                        result.profilesSkipped
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    stringResource(
                        R.string.saeidp_import_done_routing,
                        result.routingRulesImported,
                        result.routingRulesAdded,
                        result.directExceptionsImported
                    ),
                    style = MaterialTheme.typography.bodyMedium
                )
                val iranText = if (result.iranPresetApplied) {
                    iranModeLabel(result.iranPresetMode)
                } else {
                    stringResource(R.string.saeidp_import_done_iran_not)
                }
                Text(
                    stringResource(R.string.saeidp_import_done_iran, iranText),
                    style = MaterialTheme.typography.bodyMedium
                )
                if (result.aetherKeyFilesCopied > 0 || result.aetherKeyFilesKept > 0 || result.customConfigsSaved > 0) {
                    Text(
                        stringResource(
                            R.string.saeidp_import_done_files,
                            result.aetherKeyFilesCopied,
                            result.aetherKeyFilesKept,
                            result.customConfigsSaved
                        ),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                result.safetyBackupPath?.let { path ->
                    Text(
                        stringResource(R.string.saeidp_import_done_safety, File(path).name),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_ok))
            }
        },
        containerColor = MaterialTheme.colorScheme.surface
    )
}

@Composable
private fun iranModeLabel(mode: String?): String = when (mode) {
    IranPreset.MODE_IRAN -> stringResource(R.string.saeidp_import_iran_on)
    IranPreset.MODE_GLOBAL -> stringResource(R.string.saeidp_import_iran_global)
    IranPreset.MODE_OWN -> stringResource(R.string.saeidp_import_iran_own)
    else -> stringResource(R.string.saeidp_import_iran_missing)
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    )
}

@Composable
private fun RadioRow(
    selected: Boolean,
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val outline = if (focused && enabled) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(outline)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .onFocusChanged { focused = it.isFocused }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(modifier = Modifier.width(8.dp))
        RowTexts(title, subtitle, enabled)
    }
}

@Composable
private fun CheckboxRow(
    checked: Boolean,
    title: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    onToggle: (Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val outline = if (focused && enabled) {
        Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape)
    } else {
        Modifier
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(outline)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
            .onFocusChanged { focused = it.isFocused }
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Spacer(modifier = Modifier.width(8.dp))
        RowTexts(title, subtitle, enabled)
    }
}

@Composable
private fun RowScope.RowTexts(title: String, subtitle: String?, enabled: Boolean) {
    Column(modifier = Modifier.weight(1f)) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
