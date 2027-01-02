package de.mm20.launcher2.services.extensions.sync

import kotlinx.serialization.Serializable

@Serializable
data class KluzoFolderExtensionSummary(
    val id: String,
    val name: String,
    val version: String,
    val sha256: String,
    val capabilityCount: Int,
)

@Serializable
data class KluzoFolderMeta(
    val schemaVersion: Int = 1,
    val updatedAtEpochMs: Long,
    val appVersionName: String,
    val deviceName: String,
    val backupFileName: String = KluzoFolderSyncConstants.BACKUP_FILE_NAME,
    val hasWallpaper: Boolean = false,
    val wallpaperSha256: String? = null,
    val extensions: List<KluzoFolderExtensionSummary> = emptyList(),
)

data class KluzoFolderBackupInfo(
    val timestampEpochMs: Long,
    val deviceName: String,
    val appVersionName: String,
)

data class KluzoFolderInspection(
    val folderDisplayName: String,
    val hasBackup: Boolean,
    val meta: KluzoFolderMeta?,
    val fallbackBackupMeta: KluzoFolderBackupInfo?,
    val hasWallpaper: Boolean,
    val extensionSummaries: List<KluzoFolderExtensionSummary>,
    val hasValidAccess: Boolean = true,
)

data class KluzoFolderSyncState(
    val folderUri: String? = null,
    val folderDisplayName: String? = null,
    val autoSyncEnabled: Boolean = true,
    val onboardingCompleted: Boolean = false,
    val isSyncing: Boolean = false,
    val isRestoring: Boolean = false,
    val lastSyncEpochMs: Long = 0L,
    val lastError: String? = null,
    val hasPermission: Boolean = false,
)

data class KluzoFolderSyncResult(
    val succeeded: Boolean,
    val skipped: Boolean = false,
    val timestampEpochMs: Long = 0L,
    val error: String? = null,
    val wallpaperCaptured: Boolean = false,
)

data class KluzoFolderRestoreResult(
    val succeeded: Boolean,
    val usedFallbackBackup: Boolean = false,
    val wallpaperRestored: Boolean = false,
    val error: String? = null,
)

object KluzoFolderSyncConstants {
    const val BACKUP_FILE_NAME = "kluzo-backup.kvaesitso"
    const val PREV_BACKUP_FILE_NAME = "kluzo-backup.prev.kvaesitso"
    const val META_FILE_NAME = "kluzo-meta.json"
    const val WALLPAPER_FILE_NAME = "kluzo-wallpaper.png"
    const val EXTENSIONS_SUBDIR = "extensions"

    const val MIME_BACKUP = "application/octet-stream"
    const val MIME_KPACK = "application/octet-stream"
    const val MIME_JSON = "application/json"
    const val MIME_PNG = "image/png"

    const val WORK_NAME = "kluzo_folder_auto_sync"
    const val PREFS_NAME = "kluzo_folder_sync_prefs"
    const val DEFAULT_DEBOUNCE_MS = 15_000L
    const val DEFAULT_RESTORE_SETTLE_MS = 3_000L
    const val PERIODIC_INTERVAL_HOURS = 6L
}
