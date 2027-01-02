package de.mm20.launcher2.ui.settings.extensions

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.model.AuditMode
import de.mm20.launcher2.extensions.model.ExtensionAuditReport
import de.mm20.launcher2.extensions.model.InstalledExtensionRecord
import de.mm20.launcher2.ui.R
import de.mm20.launcher2.ui.component.Banner
import de.mm20.launcher2.ui.component.LargeMessage
import de.mm20.launcher2.ui.component.preferences.Preference
import de.mm20.launcher2.ui.component.preferences.PreferenceCategory
import de.mm20.launcher2.ui.component.preferences.PreferenceScreen
import de.mm20.launcher2.ui.locals.LocalBackStack
import kotlinx.serialization.Serializable

@Serializable
data object ExtensionsSettingsRoute : NavKey

@Composable
fun ExtensionsSettingsScreen() {
    val viewModel: ExtensionsSettingsScreenVM = viewModel()
    val backStack = LocalBackStack.current
    val extensions by viewModel.extensions.collectAsState()
    val auditState by viewModel.auditState.collectAsState()
    val feedback by viewModel.feedback.collectAsState()

    var pendingRemove by remember { mutableStateOf<InstalledExtensionRecord?>(null) }
    var inspectingRecord by remember { mutableStateOf<InstalledExtensionRecord?>(null) }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.importKpack(uri)
            }
        },
    )

    val reapprovalList = extensions.filter { it.needsReapproval }
    val enabledList = extensions.filter { !it.needsReapproval && it.enabled }
    val disabledList = extensions.filter { !it.needsReapproval && !it.enabled }

    PreferenceScreen(
        title = { Text(stringResource(R.string.preference_screen_extensions)) },
    ) {
        item {
            Banner(
                modifier = Modifier.fillMaxWidth(),
                text = stringResource(R.string.extensions_offline_notice),
                icon = R.drawable.lock_24px,
                color = MaterialTheme.colorScheme.secondaryContainer,
            )
        }

        item {
            PreferenceCategory {
                Preference(
                    icon = R.drawable.add_24px,
                    title = stringResource(R.string.extensions_import_button),
                    summary = stringResource(R.string.extensions_import_summary),
                    onClick = {
                        importLauncher.launch(
                            arrayOf("application/zip", "application/octet-stream", "*/*")
                        )
                    },
                    controls = if (auditState is ExtensionAuditUiState.Loading) {
                        { CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp) }
                    } else {
                        null
                    },
                )
            }
        }

        if (extensions.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 36.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    LargeMessage(
                        icon = R.drawable.extension_48px,
                        text = stringResource(R.string.extensions_empty_message),
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        } else {
            if (reapprovalList.isNotEmpty()) {
                item {
                    PreferenceCategory(stringResource(R.string.extensions_section_reapproval)) {
                        for (record in reapprovalList) {
                            ExtensionListItem(
                                record = record,
                                onToggle = null,
                                onConfigure = null,
                                onInspect = { inspectingRecord = record },
                                onReapprove = { viewModel.startReapproval(record.id) },
                                onRemove = { pendingRemove = record },
                            )
                        }
                    }
                }
            }
            if (enabledList.isNotEmpty()) {
                item {
                    PreferenceCategory(stringResource(R.string.extensions_section_enabled)) {
                        for (record in enabledList) {
                            ExtensionListItem(
                                record = record,
                                onToggle = { checked -> viewModel.setEnabled(record.id, checked) },
                                onConfigure = if (record.manifest.settingsSchema.isNotEmpty()) {
                                    { backStack.add(ExtensionConfigRoute(record.id)) }
                                } else {
                                    null
                                },
                                onInspect = { inspectingRecord = record },
                                onReapprove = null,
                                onRemove = { pendingRemove = record },
                            )
                        }
                    }
                }
            }
            if (disabledList.isNotEmpty()) {
                item {
                    PreferenceCategory(stringResource(R.string.extensions_section_disabled)) {
                        for (record in disabledList) {
                            ExtensionListItem(
                                record = record,
                                onToggle = { checked -> viewModel.setEnabled(record.id, checked) },
                                onConfigure = if (record.manifest.settingsSchema.isNotEmpty()) {
                                    { backStack.add(ExtensionConfigRoute(record.id)) }
                                } else {
                                    null
                                },
                                onInspect = { inspectingRecord = record },
                                onReapprove = null,
                                onRemove = { pendingRemove = record },
                            )
                        }
                    }
                }
            }
        }
    }

    when (val state = auditState) {
        is ExtensionAuditUiState.Ready -> {
            ExtensionAuditDialog(
                report = state.session.report,
                onConfirm = { viewModel.confirmAudit() },
                onDismiss = { viewModel.dismissAudit() },
            )
        }

        is ExtensionAuditUiState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissAudit() },
                title = { Text(stringResource(R.string.extensions_error_title)) },
                text = { Text(stringResource(R.string.extensions_error_generic, state.message)) },
                confirmButton = {
                    TextButton(onClick = { viewModel.dismissAudit() }) {
                        Text(stringResource(R.string.extensions_ok))
                    }
                },
            )
        }

        else -> Unit
    }

    inspectingRecord?.let { record ->
        val readOnlyReport = remember(record) {
            ExtensionAuditReport(
                mode = AuditMode.INSTALL,
                manifest = record.manifest,
                sha256 = record.approvedSha256,
                totalUncompressedBytes = 0L,
                assetPaths = emptyList(),
                previousVersion = null,
                previousSha256 = null,
                capabilityDiff = null,
            )
        }
        ExtensionAuditDialog(
            report = readOnlyReport,
            readOnly = true,
            onConfirm = { inspectingRecord = null },
            onDismiss = { inspectingRecord = null },
        )
    }

    pendingRemove?.let { record ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.extensions_remove_dialog_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.extensions_remove_dialog_body,
                        record.manifest.name,
                        record.id,
                    )
                )
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text(stringResource(R.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.removeExtension(record)
                        pendingRemove = null
                    }
                ) {
                    Text(
                        stringResource(R.string.extensions_remove_button),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }

    feedback?.let { info ->
        val message = when {
            info.customError != null -> info.customError
            info.removed -> stringResource(R.string.extensions_feedback_removed, info.extensionName)
            info.mode == AuditMode.INSTALL -> stringResource(R.string.extensions_feedback_installed, info.extensionName)
            info.mode == AuditMode.UPDATE -> stringResource(R.string.extensions_feedback_updated, info.extensionName)
            else -> stringResource(R.string.extensions_feedback_reapproved, info.extensionName)
        }
        AlertDialog(
            onDismissRequest = { viewModel.clearFeedback() },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { viewModel.clearFeedback() }) {
                    Text(stringResource(R.string.extensions_ok))
                }
            },
        )
    }
}

@Composable
private fun ExtensionListItem(
    record: InstalledExtensionRecord,
    onToggle: ((Boolean) -> Unit)?,
    onConfigure: (() -> Unit)?,
    onInspect: () -> Unit,
    onReapprove: (() -> Unit)?,
    onRemove: () -> Unit,
) {
    val capCount = record.manifest.capabilities.size
    val capLabel = if (capCount == 1) {
        stringResource(R.string.extensions_capability_count_one, capCount)
    } else {
        stringResource(R.string.extensions_capability_count_many, capCount)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Preference(
            icon = {
                Icon(
                    painter = painterResource(
                        if (record.needsReapproval) R.drawable.warning_24px else R.drawable.deployed_code_24px
                    ),
                    contentDescription = null,
                    tint = if (record.needsReapproval) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            },
            title = { Text(record.manifest.name) },
            summary = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "${record.manifest.version} · $capLabel",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        text = ExtensionIntegrity.formatShortSha256(record.approvedSha256),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (record.needsReapproval) {
                        Text(
                            text = record.lastIntegrityError
                                ?: stringResource(R.string.extensions_integrity_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Row(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (onConfigure != null) {
                            TextButton(onClick = onConfigure) {
                                Text(stringResource(R.string.extensions_configure_button))
                            }
                        }
                        if (onReapprove != null) {
                            TextButton(onClick = onReapprove) {
                                Text(stringResource(R.string.extensions_reapprove_button))
                            }
                        } else {
                            TextButton(onClick = onInspect) {
                                Text(stringResource(R.string.extensions_inspect_button))
                            }
                        }
                        TextButton(onClick = onRemove) {
                            Text(
                                stringResource(R.string.extensions_remove_button),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            },
            onClick = {
                when {
                    onReapprove != null -> onReapprove()
                    onConfigure != null -> onConfigure()
                    else -> onInspect()
                }
            },
            controls = if (onToggle != null) {
                {
                    Switch(
                        checked = record.enabled,
                        onCheckedChange = onToggle,
                        thumbContent = {
                            Icon(
                                painterResource(
                                    if (record.enabled) R.drawable.check_20px else R.drawable.close_20px
                                ),
                                modifier = Modifier.size(SwitchDefaults.IconSize),
                                contentDescription = null,
                            )
                        },
                    )
                }
            } else {
                null
            },
        )
    }
}
