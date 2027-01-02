package de.mm20.launcher2.ui.settings.extensions

import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.model.AuditMode
import de.mm20.launcher2.extensions.model.CapabilityRiskLevel
import de.mm20.launcher2.extensions.model.ExtensionAuditReport
import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.ui.R
import de.mm20.launcher2.ui.component.Banner

@Composable
internal fun ExtensionAuditDialog(
    report: ExtensionAuditReport,
    readOnly: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var showFullHash by remember(report.sha256) { mutableStateOf(false) }

    val titleRes = when {
        readOnly -> R.string.extensions_inspect_button
        report.mode == AuditMode.INSTALL -> R.string.extensions_audit_title_install
        report.mode == AuditMode.UPDATE -> R.string.extensions_audit_title_update
        else -> R.string.extensions_audit_title_reapproval
    }
    val confirmLabelRes = when (report.mode) {
        AuditMode.INSTALL -> R.string.extensions_confirm_install
        AuditMode.UPDATE -> R.string.extensions_confirm_update
        AuditMode.REAPPROVAL -> R.string.extensions_confirm_reapprove
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            topBar = {
                TopAppBar(
                    title = { Text(stringResource(titleRes)) },
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(
                                painter = painterResource(R.drawable.close_24px),
                                contentDescription = stringResource(R.string.extensions_close),
                            )
                        }
                    },
                )
            },
            bottomBar = {
                Surface(
                    tonalElevation = 2.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (readOnly) {
                            Button(
                                onClick = onDismiss,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(stringResource(R.string.extensions_close))
                            }
                        } else {
                            OutlinedButton(
                                onClick = onDismiss,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(R.string.extensions_cancel))
                            }
                            Button(
                                onClick = onConfirm,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(stringResource(confirmLabelRes))
                            }
                        }
                    }
                }
            },
        ) { innerPadding ->
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = report.manifest.name,
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                text = report.manifest.id,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            val versionText = if (report.previousVersion != null &&
                                report.previousVersion != report.manifest.version
                            ) {
                                stringResource(
                                    R.string.extensions_audit_version_change,
                                    report.previousVersion!!,
                                    report.manifest.version,
                                )
                            } else {
                                stringResource(
                                    R.string.extensions_audit_version,
                                    report.manifest.version,
                                )
                            }
                            Text(
                                text = "$versionText · " + stringResource(
                                    R.string.extensions_audit_size,
                                    Formatter.formatShortFileSize(context, report.totalUncompressedBytes),
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (report.manifest.description.isNotBlank()) {
                                Text(
                                    text = report.manifest.description,
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (report.manifest.widget != null) {
                                    AssistChip(
                                        onClick = {},
                                        enabled = false,
                                        label = { Text(stringResource(R.string.extensions_audit_provides_widget)) },
                                    )
                                }
                                if (report.manifest.commands.isNotEmpty()) {
                                    AssistChip(
                                        onClick = {},
                                        enabled = false,
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.extensions_audit_provides_commands,
                                                    report.manifest.commands.size,
                                                )
                                            )
                                        },
                                    )
                                }
                                if (report.assetPaths.isNotEmpty()) {
                                    AssistChip(
                                        onClick = {},
                                        enabled = false,
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.extensions_audit_assets,
                                                    report.assetPaths.size,
                                                )
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Banner(
                        modifier = Modifier.fillMaxWidth(),
                        text = stringResource(R.string.extensions_audit_offline_short),
                        icon = R.drawable.lock_24px,
                        color = MaterialTheme.colorScheme.secondaryContainer,
                    )
                }

                item {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(R.string.extensions_audit_sha256_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                TextButton(onClick = { showFullHash = !showFullHash }) {
                                    Text(
                                        stringResource(
                                            if (showFullHash) {
                                                R.string.extensions_audit_sha256_hide_full
                                            } else {
                                                R.string.extensions_audit_sha256_show_full
                                            }
                                        )
                                    )
                                }
                            }
                            Text(
                                text = if (showFullHash) {
                                    report.sha256
                                } else {
                                    ExtensionIntegrity.formatShortSha256(report.sha256)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                            val prevSha = report.previousSha256
                            if (prevSha != null && prevSha != report.sha256) {
                                Text(
                                    text = stringResource(
                                        R.string.extensions_audit_sha256_previous,
                                        if (showFullHash) prevSha else ExtensionIntegrity.formatShortSha256(prevSha),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                val diff = report.capabilityDiff
                if (diff != null) {
                    item {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.extensions_audit_diff_title),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                if (!diff.hasChanges) {
                                    Text(
                                        text = stringResource(R.string.extensions_audit_diff_none),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                } else {
                                    if (diff.added.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.extensions_audit_diff_added),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                        diff.added.forEach { cap ->
                                            Text(
                                                text = "+ ${capabilityLabel(cap)} (${cap.type})",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        }
                                    }
                                    if (diff.modified.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.extensions_audit_diff_modified),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                        diff.modified.forEach { mod ->
                                            Text(
                                                text = "~ ${capabilityLabel(mod.current)} (${mod.current.type})",
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            val oldScope = mod.previous.scopeLines().joinToString(" · ")
                                            if (oldScope.isNotEmpty()) {
                                                Text(
                                                    text = stringResource(
                                                        R.string.extensions_audit_previous_scope,
                                                        oldScope,
                                                    ),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                    }
                                    if (diff.removed.isNotEmpty()) {
                                        Text(
                                            text = stringResource(R.string.extensions_audit_diff_removed),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        diff.removed.forEach { cap ->
                                            Text(
                                                text = "- ${capabilityLabel(cap)} (${cap.type})",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                item {
                    Text(
                        text = stringResource(R.string.extensions_audit_capabilities_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (report.manifest.capabilities.isEmpty()) {
                    item {
                        Banner(
                            modifier = Modifier.fillMaxWidth(),
                            text = stringResource(R.string.extensions_no_capabilities),
                            icon = R.drawable.check_circle_24px,
                        )
                    }
                } else {
                    items(report.manifest.capabilities, key = { it.type }) { capability ->
                        CapabilityAuditCard(capability)
                    }
                }

                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun CapabilityAuditCard(capability: ExtensionCapability) {
    val riskColor = when (capability.riskLevel) {
        CapabilityRiskLevel.LOW -> MaterialTheme.colorScheme.primary
        CapabilityRiskLevel.MEDIUM -> MaterialTheme.colorScheme.tertiary
        CapabilityRiskLevel.HIGH -> MaterialTheme.colorScheme.error
        CapabilityRiskLevel.CRITICAL -> MaterialTheme.colorScheme.error
    }
    val riskIcon = when (capability.riskLevel) {
        CapabilityRiskLevel.LOW -> R.drawable.check_circle_24px
        CapabilityRiskLevel.MEDIUM -> R.drawable.info_24px
        CapabilityRiskLevel.HIGH -> R.drawable.warning_24px
        CapabilityRiskLevel.CRITICAL -> R.drawable.error_24px
    }
    val riskLabel = when (capability.riskLevel) {
        CapabilityRiskLevel.LOW -> R.string.extensions_risk_low
        CapabilityRiskLevel.MEDIUM -> R.string.extensions_risk_medium
        CapabilityRiskLevel.HIGH -> R.string.extensions_risk_high
        CapabilityRiskLevel.CRITICAL -> R.string.extensions_risk_critical
    }

    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceBright,
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(riskIcon),
                    contentDescription = null,
                    tint = riskColor,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = capabilityLabel(capability),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = "${capability.type} · ${stringResource(riskLabel)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = riskColor,
                    )
                }
            }
            Text(
                text = stringResource(R.string.extensions_audit_reason_label, capability.reason),
                style = MaterialTheme.typography.bodySmall,
            )
            val scopes = capability.scopeLines()
            if (scopes.isNotEmpty()) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                scopes.forEach { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun capabilityLabel(capability: ExtensionCapability): String = when (capability) {
    is ExtensionCapability.StorageSelf -> stringResource(R.string.extensions_cap_storage_self)
    is ExtensionCapability.NotificationsLocal -> stringResource(R.string.extensions_cap_notifications_local)
    is ExtensionCapability.ContactsRead -> stringResource(R.string.extensions_cap_contacts_read)
    is ExtensionCapability.CalendarRead -> stringResource(R.string.extensions_cap_calendar_read)
    is ExtensionCapability.IntentOpen -> stringResource(R.string.extensions_cap_intent_open)
    is ExtensionCapability.TermuxRun -> stringResource(R.string.extensions_cap_termux_run)
    is ExtensionCapability.ShizukuActivity -> stringResource(R.string.extensions_cap_shizuku_activity)
    is ExtensionCapability.ShizukuPackageControl -> stringResource(R.string.extensions_cap_shizuku_package_control)
    is ExtensionCapability.AppProviderRead -> stringResource(R.string.extensions_cap_app_provider_read)
    is ExtensionCapability.AppProviderAction -> stringResource(R.string.extensions_cap_app_provider_action)
}
