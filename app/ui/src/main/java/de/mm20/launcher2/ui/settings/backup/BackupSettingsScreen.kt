package de.mm20.launcher2.ui.settings.backup

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import de.mm20.launcher2.services.extensions.sync.AndroidKluzoWallpaperBridge
import de.mm20.launcher2.services.extensions.sync.KluzoFolderInspection
import de.mm20.launcher2.services.extensions.sync.KluzoFolderSyncManager
import de.mm20.launcher2.ui.R
import de.mm20.launcher2.ui.common.RestoreBackupSheet
import de.mm20.launcher2.ui.component.preferences.Preference
import de.mm20.launcher2.ui.component.preferences.PreferenceCategory
import de.mm20.launcher2.ui.component.preferences.PreferenceScreen
import de.mm20.launcher2.ui.component.preferences.SwitchPreference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import org.koin.compose.koinInject
import java.io.ByteArrayOutputStream
import java.text.DateFormat
import java.util.Date
import de.mm20.launcher2.extensions.R as ExtensionsR

@Serializable
data object BackupSettingsRoute : NavKey

@Composable
fun BackupSettingsScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val folderSyncManager: KluzoFolderSyncManager = koinInject()
    val syncState by folderSyncManager.state.collectAsState()
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }

    var restoreUri by remember { mutableStateOf<Uri?>(null) }
    var showBackupSheet by remember { mutableStateOf(false) }

    var pendingInspection by remember { mutableStateOf<Pair<Uri?, KluzoFolderInspection>?>(null) }
    var isFolderBusy by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        folderSyncManager.refreshPermissionState()
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isFolderBusy = true
            try {
                val inspection = folderSyncManager.inspectTreeUri(uri)
                pendingInspection = uri to inspection
            } finally {
                isFolderBusy = false
            }
        }
    }

    val wallpaperPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            isFolderBusy = true
            try {
                val bytes = withContext(Dispatchers.IO) {
                    readImageBytesBounded(
                        context = context,
                        uri = uri,
                        maxBytes = AndroidKluzoWallpaperBridge.MAX_WALLPAPER_RESTORE_BYTES,
                    )
                }
                val ok = bytes != null && folderSyncManager.savePickedWallpaper(bytes, applyToSystem = true)
                val msg = if (ok) {
                    context.getString(ExtensionsR.string.kluzo_folder_toast_wallpaper_saved)
                } else {
                    context.getString(ExtensionsR.string.kluzo_folder_toast_wallpaper_failed)
                }
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            } finally {
                isFolderBusy = false
            }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = {
            restoreUri = it
        }
    )

    val isConnected = syncState.folderUri != null
    val folderSummary = when {
        !isConnected -> stringResource(ExtensionsR.string.kluzo_folder_not_connected_summary)
        !syncState.hasPermission -> stringResource(ExtensionsR.string.kluzo_folder_permission_lost)
        syncState.isRestoring -> stringResource(ExtensionsR.string.kluzo_folder_restoring)
        syncState.isSyncing -> stringResource(ExtensionsR.string.kluzo_folder_syncing)
        syncState.lastError != null -> stringResource(
            ExtensionsR.string.kluzo_folder_error_prefix,
            syncState.lastError.orEmpty(),
        )
        syncState.lastSyncEpochMs > 0L -> stringResource(
            ExtensionsR.string.kluzo_folder_last_sync,
            dateFormat.format(Date(syncState.lastSyncEpochMs)),
        )
        else -> stringResource(ExtensionsR.string.kluzo_folder_never_synced)
    }

    PreferenceScreen(stringResource(R.string.preference_screen_backup)) {
        item {
            PreferenceCategory(
                title = stringResource(ExtensionsR.string.kluzo_folder_category_title),
            ) {
                Preference(
                    title = syncState.folderDisplayName
                        ?: stringResource(ExtensionsR.string.kluzo_folder_not_connected),
                    summary = folderSummary,
                    enabled = !isFolderBusy && !syncState.isSyncing && !syncState.isRestoring,
                    onClick = { folderPicker.launch(null) },
                )
                if (isConnected) {
                    SwitchPreference(
                        title = stringResource(ExtensionsR.string.kluzo_folder_auto_sync_title),
                        summary = stringResource(ExtensionsR.string.kluzo_folder_auto_sync_summary),
                        value = syncState.autoSyncEnabled,
                        enabled = !isFolderBusy && syncState.hasPermission,
                        onValueChanged = { folderSyncManager.setAutoSyncEnabled(it) },
                    )
                    Preference(
                        title = stringResource(ExtensionsR.string.kluzo_folder_save_now_title),
                        summary = stringResource(ExtensionsR.string.kluzo_folder_save_now_summary),
                        enabled = !isFolderBusy && syncState.hasPermission && !syncState.isSyncing && !syncState.isRestoring,
                        onClick = {
                            scope.launch {
                                val result = folderSyncManager.syncNow(forceWallpaperRecapture = true)
                                val msg = if (result.succeeded) {
                                    context.getString(ExtensionsR.string.kluzo_folder_toast_saved)
                                } else {
                                    context.getString(ExtensionsR.string.kluzo_folder_toast_save_failed)
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    Preference(
                        title = stringResource(ExtensionsR.string.kluzo_folder_restore_now_title),
                        summary = stringResource(ExtensionsR.string.kluzo_folder_restore_now_summary),
                        enabled = !isFolderBusy && syncState.hasPermission && !syncState.isSyncing && !syncState.isRestoring,
                        onClick = {
                            scope.launch {
                                isFolderBusy = true
                                try {
                                    val inspection = folderSyncManager.inspectConnectedFolder()
                                    if (inspection != null) {
                                        pendingInspection = null to inspection
                                    }
                                } finally {
                                    isFolderBusy = false
                                }
                            }
                        },
                    )
                    Preference(
                        title = stringResource(ExtensionsR.string.kluzo_folder_wallpaper_title),
                        summary = stringResource(ExtensionsR.string.kluzo_folder_wallpaper_summary),
                        enabled = !isFolderBusy && syncState.hasPermission && !syncState.isSyncing && !syncState.isRestoring,
                        onClick = { wallpaperPicker.launch("image/*") },
                    )
                    Preference(
                        title = stringResource(ExtensionsR.string.kluzo_folder_disconnect_title),
                        summary = stringResource(ExtensionsR.string.kluzo_folder_disconnect_summary),
                        enabled = !isFolderBusy && !syncState.isSyncing && !syncState.isRestoring,
                        onClick = {
                            folderSyncManager.disconnectFolder()
                            Toast.makeText(
                                context,
                                context.getString(ExtensionsR.string.kluzo_folder_toast_disconnected),
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                    )
                }
            }
        }
        item {
            PreferenceCategory {
                Preference(
                    title = stringResource(id = R.string.preference_backup),
                    summary = stringResource(id = R.string.preference_backup_summary),
                    onClick = {
                        showBackupSheet = true
                    })
                Preference(
                    title = stringResource(id = R.string.preference_restore),
                    summary = stringResource(id = R.string.preference_restore_summary),
                    onClick = {
                        restoreLauncher.launch(arrayOf("*/*"))
                    })
            }
        }
    }

    val inspectionPair = pendingInspection
    if (inspectionPair != null) {
        val (uri, inspection) = inspectionPair
        KluzoFolderInspectDialog(
            inspection = inspection,
            isBusy = isFolderBusy,
            onDismiss = { if (!isFolderBusy) pendingInspection = null },
            onRestore = { restoreWallpaper ->
                scope.launch {
                    isFolderBusy = true
                    try {
                        val result = if (uri != null) {
                            folderSyncManager.restoreFromTreeUri(uri, restoreWallpaper)
                        } else {
                            folderSyncManager.restoreFromConnectedFolder(restoreWallpaper)
                        }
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
                        isFolderBusy = false
                    }
                }
            },
            onConnectAndSave = if (uri != null) {
                {
                    scope.launch {
                        isFolderBusy = true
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
                            isFolderBusy = false
                        }
                    }
                }
            } else {
                null
            },
        )
    }

    val uri = restoreUri
    RestoreBackupSheet(uri = uri, onDismissRequest = { restoreUri = null })

    CreateBackupSheet(
        expanded = showBackupSheet,
        onDismissRequest = {
            showBackupSheet = false
        })
}

private fun readImageBytesBounded(
    context: android.content.Context,
    uri: Uri,
    maxBytes: Int,
): ByteArray? {
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    } catch (_: Throwable) {
        null
    }
}