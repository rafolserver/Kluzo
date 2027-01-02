package de.mm20.launcher2.ui.settings.backup

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.mm20.launcher2.services.extensions.sync.KluzoFolderInspection
import de.mm20.launcher2.services.extensions.sync.KluzoFolderSyncManager
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import de.mm20.launcher2.extensions.R as ExtensionsR

@Composable
fun KluzoFolderOnboardingDialog(
    folderSyncManager: KluzoFolderSyncManager,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by folderSyncManager.state.collectAsState()

    var pendingInspection by remember { mutableStateOf<Pair<Uri?, KluzoFolderInspection>?>(null) }
    var isBusy by remember { mutableStateOf(false) }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            try {
                val inspection = folderSyncManager.inspectTreeUri(uri)
                pendingInspection = uri to inspection
            } finally {
                isBusy = false
            }
        }
    }

    val inspectionPair = pendingInspection
    if (inspectionPair != null) {
        val (uri, inspection) = inspectionPair
        KluzoFolderInspectDialog(
            inspection = inspection,
            isBusy = isBusy,
            onDismiss = { if (!isBusy) pendingInspection = null },
            onRestore = { restoreWallpaper ->
                if (uri == null) return@KluzoFolderInspectDialog
                scope.launch {
                    isBusy = true
                    try {
                        val result = folderSyncManager.restoreFromTreeUri(uri, restoreWallpaper)
                        val msg = when {
                            result.succeeded && result.usedFallbackBackup ->
                                context.getString(ExtensionsR.string.kluzo_folder_toast_restored_fallback)
                            result.succeeded ->
                                context.getString(ExtensionsR.string.kluzo_folder_toast_restored)
                            else ->
                                context.getString(
                                    ExtensionsR.string.kluzo_folder_toast_restore_failed,
                                    result.error.orEmpty(),
                                )
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        pendingInspection = null
                    } finally {
                        isBusy = false
                    }
                }
            },
            onConnectAndSave = {
                if (uri == null) return@KluzoFolderInspectDialog
                scope.launch {
                    isBusy = true
                    try {
                        val ok = folderSyncManager.connectFolder(uri, runInitialSync = true)
                        val msg = if (ok) {
                            context.getString(ExtensionsR.string.kluzo_folder_toast_connected)
                        } else {
                            context.getString(ExtensionsR.string.kluzo_folder_toast_save_failed)
                        }
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        pendingInspection = null
                    } finally {
                        isBusy = false
                    }
                }
            },
        )
        return
    }

    if (!state.onboardingCompleted && state.folderUri == null) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) folderSyncManager.dismissOnboarding() },
            title = {
                Text(stringResource(ExtensionsR.string.kluzo_folder_onboarding_title))
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = stringResource(ExtensionsR.string.kluzo_folder_onboarding_body),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (isBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text(
                                text = stringResource(ExtensionsR.string.kluzo_folder_syncing),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = { folderPicker.launch(null) },
                ) {
                    Text(stringResource(ExtensionsR.string.kluzo_folder_pick_button))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBusy,
                    onClick = { folderSyncManager.dismissOnboarding() },
                ) {
                    Text(stringResource(ExtensionsR.string.kluzo_folder_later_button))
                }
            },
        )
    }
}

@Composable
fun KluzoFolderInspectDialog(
    inspection: KluzoFolderInspection,
    isBusy: Boolean,
    onDismiss: () -> Unit,
    onRestore: (restoreWallpaper: Boolean) -> Unit,
    onConnectAndSave: (() -> Unit)?,
) {
    var restoreWallpaper by remember(inspection) { mutableStateOf(inspection.hasWallpaper) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (inspection.hasBackup) ExtensionsR.string.kluzo_folder_inspect_title_found
                    else ExtensionsR.string.kluzo_folder_inspect_title_empty,
                )
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (inspection.hasBackup) {
                    Text(
                        text = stringResource(
                            ExtensionsR.string.kluzo_folder_inspect_folder_label,
                            inspection.folderDisplayName,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    val updatedMs = inspection.meta?.updatedAtEpochMs
                        ?: inspection.fallbackBackupMeta?.timestampEpochMs
                    if (updatedMs != null && updatedMs > 0L) {
                        Text(
                            text = stringResource(
                                ExtensionsR.string.kluzo_folder_inspect_updated,
                                dateFormat.format(Date(updatedMs)),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    val deviceName = inspection.meta?.deviceName?.takeIf { it.isNotBlank() }
                        ?: inspection.fallbackBackupMeta?.deviceName?.takeIf { it.isNotBlank() }
                    if (deviceName != null) {
                        Text(
                            text = stringResource(
                                ExtensionsR.string.kluzo_folder_inspect_device,
                                deviceName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        text = stringResource(
                            ExtensionsR.string.kluzo_folder_inspect_extensions_count,
                            inspection.extensionSummaries.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (inspection.extensionSummaries.isNotEmpty()) {
                        val names = inspection.extensionSummaries.joinToString(", ") { it.name }
                        Text(
                            text = names,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = stringResource(
                            if (inspection.hasWallpaper) ExtensionsR.string.kluzo_folder_inspect_wallpaper_yes
                            else ExtensionsR.string.kluzo_folder_inspect_wallpaper_no,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (inspection.hasWallpaper) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = restoreWallpaper,
                                enabled = !isBusy,
                                onCheckedChange = { restoreWallpaper = it },
                            )
                            Text(
                                text = stringResource(ExtensionsR.string.kluzo_folder_inspect_restore_wallpaper),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    if (onConnectAndSave != null) {
                        TextButton(
                            enabled = !isBusy,
                            onClick = onConnectAndSave,
                        ) {
                            Text(stringResource(ExtensionsR.string.kluzo_folder_inspect_save_button))
                        }
                    }
                } else {
                    Text(
                        text = stringResource(
                            ExtensionsR.string.kluzo_folder_inspect_empty_body,
                            inspection.folderDisplayName,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                if (isBusy) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(
                                if (inspection.hasBackup) ExtensionsR.string.kluzo_folder_restoring
                                else ExtensionsR.string.kluzo_folder_syncing,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (inspection.hasBackup) {
                TextButton(
                    enabled = !isBusy,
                    onClick = { onRestore(restoreWallpaper && inspection.hasWallpaper) },
                ) {
                    Text(stringResource(ExtensionsR.string.kluzo_folder_inspect_restore_button))
                }
            } else if (onConnectAndSave != null) {
                TextButton(
                    enabled = !isBusy,
                    onClick = onConnectAndSave,
                ) {
                    Text(stringResource(ExtensionsR.string.kluzo_folder_inspect_save_button))
                }
            }
        },
        dismissButton = {
            TextButton(
                enabled = !isBusy,
                onClick = onDismiss,
            ) {
                Text(stringResource(ExtensionsR.string.extensions_cancel))
            }
        },
    )
}
