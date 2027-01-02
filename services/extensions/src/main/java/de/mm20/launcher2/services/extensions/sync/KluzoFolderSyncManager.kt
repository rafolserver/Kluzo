package de.mm20.launcher2.services.extensions.sync

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import de.mm20.launcher2.backup.BackupManager
import de.mm20.launcher2.database.AppDatabase
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.preferences.LauncherSettingsObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.koin.core.component.KoinComponent
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.util.concurrent.TimeUnit

interface KluzoFolderPrefs {
    var folderTreeUri: String?
    var folderDisplayName: String?
    var autoSyncEnabled: Boolean
    var onboardingCompleted: Boolean
    var lastSyncEpochMs: Long
    var lastWallpaperSha256: String?
    var lastError: String?
}

class AndroidKluzoFolderPrefs(
    context: Context,
) : KluzoFolderPrefs {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(KluzoFolderSyncConstants.PREFS_NAME, Context.MODE_PRIVATE)

    override var folderTreeUri: String?
        get() = prefs.getString(KEY_URI, null)
        set(value) { prefs.edit().putString(KEY_URI, value).apply() }

    override var folderDisplayName: String?
        get() = prefs.getString(KEY_DISPLAY_NAME, null)
        set(value) { prefs.edit().putString(KEY_DISPLAY_NAME, value).apply() }

    override var autoSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_SYNC, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply() }

    override var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_DONE, false)
        set(value) { prefs.edit().putBoolean(KEY_ONBOARDING_DONE, value).apply() }

    override var lastSyncEpochMs: Long
        get() = prefs.getLong(KEY_LAST_SYNC, 0L)
        set(value) { prefs.edit().putLong(KEY_LAST_SYNC, value).apply() }

    override var lastWallpaperSha256: String?
        get() = prefs.getString(KEY_WALLPAPER_SHA, null)
        set(value) { prefs.edit().putString(KEY_WALLPAPER_SHA, value).apply() }

    override var lastError: String?
        get() = prefs.getString(KEY_LAST_ERROR, null)
        set(value) { prefs.edit().putString(KEY_LAST_ERROR, value).apply() }

    private companion object {
        const val KEY_URI = "folder_tree_uri"
        const val KEY_DISPLAY_NAME = "folder_display_name"
        const val KEY_AUTO_SYNC = "auto_sync_enabled"
        const val KEY_ONBOARDING_DONE = "onboarding_completed"
        const val KEY_LAST_SYNC = "last_sync_epoch_ms"
        const val KEY_WALLPAPER_SHA = "last_wallpaper_sha256"
        const val KEY_LAST_ERROR = "last_error"
    }
}

interface KluzoBackupBackend {
    suspend fun backupToFile(file: File)
    suspend fun restoreFromFile(file: File)
    suspend fun readBackupMetaFromFile(file: File): KluzoFolderBackupInfo?
}

class DefaultKluzoBackupBackend(
    private val backupManager: BackupManager,
) : KluzoBackupBackend {
    override suspend fun backupToFile(file: File) {
        backupManager.backupToFile(file)
    }

    override suspend fun restoreFromFile(file: File) {
        backupManager.restoreFromFile(file)
    }

    override suspend fun readBackupMetaFromFile(file: File): KluzoFolderBackupInfo? {
        val meta = backupManager.readBackupMetaFromFile(file) ?: return null
        return KluzoFolderBackupInfo(
            timestampEpochMs = meta.timestamp,
            deviceName = meta.deviceName,
            appVersionName = meta.appVersionName,
        )
    }
}

interface KluzoFolderWorkScheduler {
    fun schedulePeriodicSync()
    fun cancelPeriodicSync()
}

class WorkManagerKluzoFolderWorkScheduler(
    private val context: Context,
) : KluzoFolderWorkScheduler {
    override fun schedulePeriodicSync() {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<KluzoFolderSyncWorker>(
            KluzoFolderSyncConstants.PERIODIC_INTERVAL_HOURS,
            TimeUnit.HOURS,
        )
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            KluzoFolderSyncConstants.WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    override fun cancelPeriodicSync() {
        WorkManager.getInstance(context).cancelUniqueWork(KluzoFolderSyncConstants.WORK_NAME)
    }
}

class KluzoFolderSyncManager(
    private val prefs: KluzoFolderPrefs,
    private val storageFactory: KluzoFolderStorageFactory,
    private val backupBackend: KluzoBackupBackend,
    private val registry: ExtensionRegistry,
    private val wallpaperBridge: KluzoWallpaperBridge,
    private val workScheduler: KluzoFolderWorkScheduler,
    private val cacheDir: File,
    private val appVersionNameProvider: () -> String,
    private val deviceNameProvider: () -> String = { Build.MODEL ?: "Android" },
    private val clock: Clock = Clock.systemUTC(),
    private val debounceMs: Long = KluzoFolderSyncConstants.DEFAULT_DEBOUNCE_MS,
    private val restoreSettleMs: Long = KluzoFolderSyncConstants.DEFAULT_RESTORE_SETTLE_MS,
    private val takePersistablePermission: (Uri) -> Boolean = { false },
    private val storageByUriString: (String) -> KluzoFolderStorage? = { uriStr ->
        try {
            storageFactory.open(uriStr.toUri())
        } catch (_: Throwable) {
            null
        }
    },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    private val syncMutex = Mutex()

    @Volatile
    private var isDirty: Boolean = false

    @Volatile
    private var suppressAutoSync: Boolean = false

    private var debounceJob: Job? = null

    private val _state = MutableStateFlow(readInitialState())
    val state: StateFlow<KluzoFolderSyncState> = _state.asStateFlow()

    private fun readInitialState(): KluzoFolderSyncState {
        val uriStr = prefs.folderTreeUri
        val hasPerm = uriStr?.let { openSafStorageOrNull(it)?.hasValidAccess() } == true
        return KluzoFolderSyncState(
            folderUri = uriStr,
            folderDisplayName = prefs.folderDisplayName,
            autoSyncEnabled = prefs.autoSyncEnabled,
            onboardingCompleted = prefs.onboardingCompleted,
            lastSyncEpochMs = prefs.lastSyncEpochMs,
            lastError = prefs.lastError,
            hasPermission = hasPerm,
        )
    }

    fun startObserving(
        settingsObserver: LauncherSettingsObserver,
        database: AppDatabase,
        settingsStore: ExtensionSettingsStore,
        privateStorage: ExtensionPrivateStorage,
    ) {
        scope.launch {
            settingsObserver.changes.collect { markChangeDirty() }
        }
        scope.launch {
            database.invalidationTracker.createFlow(*OBSERVED_DB_TABLES, emitInitialState = false).collect {
                markChangeDirty()
            }
        }
        scope.launch {
            registry.extensions.drop(1).collect { markChangeDirty() }
        }
        scope.launch {
            settingsStore.changes.collect { markChangeDirty() }
        }
        scope.launch {
            privateStorage.changes.collect { markChangeDirty() }
        }
    }

    fun markChangeDirty() {
        if (suppressAutoSync || _state.value.isRestoring) return
        if (!prefs.autoSyncEnabled || prefs.folderTreeUri.isNullOrBlank()) return
        isDirty = true
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(debounceMs)
            if (isDirty && !suppressAutoSync) {
                syncNow()
            }
        }
    }

    fun flushIfDirty() {
        if (!isDirty || suppressAutoSync || _state.value.isRestoring) return
        if (!prefs.autoSyncEnabled || prefs.folderTreeUri.isNullOrBlank()) return
        debounceJob?.cancel()
        scope.launch {
            syncNow()
        }
    }

    fun dismissOnboarding() {
        prefs.onboardingCompleted = true
        _state.update { it.copy(onboardingCompleted = true) }
    }

    fun setAutoSyncEnabled(enabled: Boolean) {
        prefs.autoSyncEnabled = enabled
        _state.update { it.copy(autoSyncEnabled = enabled) }
        if (enabled && prefs.folderTreeUri != null) {
            workScheduler.schedulePeriodicSync()
        } else if (!enabled) {
            workScheduler.cancelPeriodicSync()
        }
    }

    fun disconnectFolder() {
        debounceJob?.cancel()
        isDirty = false
        prefs.folderTreeUri = null
        prefs.folderDisplayName = null
        prefs.lastError = null
        workScheduler.cancelPeriodicSync()
        _state.update {
            it.copy(
                folderUri = null,
                folderDisplayName = null,
                hasPermission = false,
                lastError = null,
            )
        }
    }

    fun refreshPermissionState() {
        val uriStr = prefs.folderTreeUri
        val hasPerm = uriStr?.let { openSafStorageOrNull(it)?.hasValidAccess() } == true
        _state.update { it.copy(hasPermission = hasPerm) }
    }

    suspend fun inspectTreeUri(treeUri: Uri): KluzoFolderInspection {
        val granted = takePersistablePermission(treeUri)
        val storage = storageFactory.open(treeUri)
        val inspection = inspectFolder(storage)
        return if (granted || inspection.hasValidAccess) inspection
        else inspection.copy(hasValidAccess = false)
    }

    suspend fun inspectConnectedFolder(): KluzoFolderInspection? {
        val storage = currentStorage() ?: return null
        return inspectFolder(storage)
    }

    suspend fun inspectFolder(storage: KluzoFolderStorage): KluzoFolderInspection {
        val access = storage.hasValidAccess()
        val children = if (access) storage.listChildNames().toSet() else emptySet()
        val hasPrimary = KluzoFolderSyncConstants.BACKUP_FILE_NAME in children
        val hasPrev = KluzoFolderSyncConstants.PREV_BACKUP_FILE_NAME in children
        val hasWallpaper = KluzoFolderSyncConstants.WALLPAPER_FILE_NAME in children

        val meta = if (access && KluzoFolderSyncConstants.META_FILE_NAME in children) {
            storage.readBytes(KluzoFolderSyncConstants.META_FILE_NAME)?.let { bytes ->
                try {
                    json.decodeFromString<KluzoFolderMeta>(bytes.toString(Charsets.UTF_8))
                } catch (_: Throwable) {
                    null
                }
            }
        } else {
            null
        }

        val fallbackBackupMeta = if (access && meta == null && (hasPrimary || hasPrev)) {
            val probeFile = File(cacheDir, "kluzo_inspect_probe.kvaesitso")
            try {
                val targetName = if (hasPrimary) {
                    KluzoFolderSyncConstants.BACKUP_FILE_NAME
                } else {
                    KluzoFolderSyncConstants.PREV_BACKUP_FILE_NAME
                }
                if (storage.readToFile(targetName, probeFile)) {
                    backupBackend.readBackupMetaFromFile(probeFile)
                } else {
                    null
                }
            } finally {
                probeFile.delete()
            }
        } else {
            null
        }

        return KluzoFolderInspection(
            folderDisplayName = storage.displayName,
            hasBackup = hasPrimary || hasPrev,
            meta = meta,
            fallbackBackupMeta = fallbackBackupMeta,
            hasWallpaper = hasWallpaper,
            extensionSummaries = meta?.extensions.orEmpty(),
            hasValidAccess = access,
        )
    }

    suspend fun connectFolder(treeUri: Uri, runInitialSync: Boolean = true): Boolean {
        val granted = takePersistablePermission(treeUri)
        val storage = storageFactory.open(treeUri)
        return connectStorage(storage, requireGranted = granted || storage.hasValidAccess(), runInitialSync = runInitialSync)
    }

    suspend fun connectStorage(
        storage: KluzoFolderStorage,
        requireGranted: Boolean = storage.hasValidAccess(),
        runInitialSync: Boolean = true,
    ): Boolean {
        if (!requireGranted || !storage.hasValidAccess()) {
            _state.update { it.copy(hasPermission = false, lastError = "Sem permissão de escrita na pasta.") }
            return false
        }
        prefs.folderTreeUri = storage.folderUriString
        prefs.folderDisplayName = storage.displayName
        prefs.onboardingCompleted = true
        prefs.lastError = null
        _state.update {
            it.copy(
                folderUri = storage.folderUriString,
                folderDisplayName = storage.displayName,
                onboardingCompleted = true,
                hasPermission = true,
                lastError = null,
            )
        }
        if (prefs.autoSyncEnabled) {
            workScheduler.schedulePeriodicSync()
        }
        if (runInitialSync) {
            return syncNow().succeeded
        }
        return true
    }

    suspend fun restoreFromTreeUri(
        treeUri: Uri,
        restoreWallpaper: Boolean = true,
    ): KluzoFolderRestoreResult {
        val granted = takePersistablePermission(treeUri)
        val storage = storageFactory.open(treeUri)
        if (!granted && !storage.hasValidAccess()) {
            return KluzoFolderRestoreResult(succeeded = false, error = "Sem permissão de acesso à pasta.")
        }
        return restoreFromFolder(storage, restoreWallpaper = restoreWallpaper)
    }

    suspend fun restoreFromConnectedFolder(
        restoreWallpaper: Boolean = true,
    ): KluzoFolderRestoreResult {
        val storage = currentStorage()
            ?: return KluzoFolderRestoreResult(succeeded = false, error = "Nenhuma pasta conectada.")
        return restoreFromFolder(storage, restoreWallpaper = restoreWallpaper)
    }

    suspend fun restoreFromFolder(
        storage: KluzoFolderStorage,
        restoreWallpaper: Boolean = true,
    ): KluzoFolderRestoreResult {
        if (!storage.hasValidAccess()) {
            return KluzoFolderRestoreResult(succeeded = false, error = "Sem acesso à pasta selecionada.")
        }

        debounceJob?.cancel()
        isDirty = false
        suppressAutoSync = true

        prefs.folderTreeUri = storage.folderUriString
        prefs.folderDisplayName = storage.displayName
        prefs.onboardingCompleted = true
        _state.update {
            it.copy(
                folderUri = storage.folderUriString,
                folderDisplayName = storage.displayName,
                onboardingCompleted = true,
                hasPermission = true,
                isRestoring = true,
                lastError = null,
            )
        }

        var usedFallback = false
        var wallpaperRestored = false
        val tempPrimary = File(cacheDir, "kluzo_restore_primary.kvaesitso")
        val tempPrev = File(cacheDir, "kluzo_restore_prev.kvaesitso")

        return try {
            syncMutex.withLock {
                var restoredArchive = false

                if (storage.readToFile(KluzoFolderSyncConstants.BACKUP_FILE_NAME, tempPrimary)) {
                    val meta = backupBackend.readBackupMetaFromFile(tempPrimary)
                    if (meta != null) {
                        backupBackend.restoreFromFile(tempPrimary)
                        restoredArchive = true
                    }
                }

                if (!restoredArchive && storage.readToFile(KluzoFolderSyncConstants.PREV_BACKUP_FILE_NAME, tempPrev)) {
                    val meta = backupBackend.readBackupMetaFromFile(tempPrev)
                    if (meta != null) {
                        backupBackend.restoreFromFile(tempPrev)
                        restoredArchive = true
                        usedFallback = true
                    }
                }

                if (!restoredArchive) {
                    val msg = "Nenhum backup válido encontrado na pasta."
                    prefs.lastError = msg
                    _state.update { it.copy(lastError = msg) }
                    return@withLock KluzoFolderRestoreResult(succeeded = false, error = msg)
                }

                if (restoreWallpaper) {
                    val wpBytes = storage.readBytes(KluzoFolderSyncConstants.WALLPAPER_FILE_NAME)
                    if (wpBytes != null && wpBytes.isNotEmpty()) {
                        wallpaperRestored = wallpaperBridge.restoreWallpaper(wpBytes)
                        prefs.lastWallpaperSha256 = sha256Hex(wpBytes)
                    }
                }

                prefs.lastError = null
                val now = clock.millis()
                prefs.lastSyncEpochMs = now
                _state.update { it.copy(lastSyncEpochMs = now, lastError = null) }

                if (prefs.autoSyncEnabled) {
                    workScheduler.schedulePeriodicSync()
                }

                KluzoFolderRestoreResult(
                    succeeded = true,
                    usedFallbackBackup = usedFallback,
                    wallpaperRestored = wallpaperRestored,
                )
            }
        } catch (e: Throwable) {
            val msg = e.message ?: "Erro ao restaurar da pasta."
            prefs.lastError = msg
            _state.update { it.copy(lastError = msg) }
            KluzoFolderRestoreResult(succeeded = false, error = msg)
        } finally {
            tempPrimary.delete()
            tempPrev.delete()
            if (restoreSettleMs > 0L) {
                delay(restoreSettleMs)
            }
            suppressAutoSync = false
            isDirty = false
            _state.update { it.copy(isRestoring = false) }
        }
    }

    suspend fun syncNow(forceWallpaperRecapture: Boolean = false): KluzoFolderSyncResult {
        if (suppressAutoSync || _state.value.isRestoring) {
            return KluzoFolderSyncResult(succeeded = false, skipped = true)
        }
        val storage = currentStorage()
            ?: return KluzoFolderSyncResult(succeeded = false, skipped = true)

        if (!storage.hasValidAccess()) {
            val msg = "Permissão da pasta perdida. Selecione a pasta novamente."
            prefs.lastError = msg
            _state.update { it.copy(hasPermission = false, lastError = msg) }
            return KluzoFolderSyncResult(succeeded = false, error = msg)
        }

        return syncMutex.withLock {
            if (suppressAutoSync) {
                return@withLock KluzoFolderSyncResult(succeeded = false, skipped = true)
            }

            isDirty = false
            _state.update { it.copy(isSyncing = true, lastError = null) }
            val stagingFile = File(cacheDir, "kluzo_sync_staging.kvaesitso")
            val prevTempFile = File(cacheDir, "kluzo_sync_prev_copy.kvaesitso")

            try {
                // Step A: Build verified backup locally first.
                backupBackend.backupToFile(stagingFile)

                val rootChildren = storage.listChildNames().toSet()

                // Step B: Crash-safe rotation of previous backup.
                if (KluzoFolderSyncConstants.BACKUP_FILE_NAME in rootChildren) {
                    if (storage.readToFile(KluzoFolderSyncConstants.BACKUP_FILE_NAME, prevTempFile)) {
                        storage.writeFromFile(
                            KluzoFolderSyncConstants.PREV_BACKUP_FILE_NAME,
                            KluzoFolderSyncConstants.MIME_BACKUP,
                            prevTempFile,
                        )
                    }
                }

                // Step C: Write latest backup archive.
                val wroteBackup = storage.writeFromFile(
                    KluzoFolderSyncConstants.BACKUP_FILE_NAME,
                    KluzoFolderSyncConstants.MIME_BACKUP,
                    stagingFile,
                )
                if (!wroteBackup) {
                    val msg = "Falha ao gravar backup na pasta."
                    prefs.lastError = msg
                    _state.update { it.copy(lastError = msg) }
                    return@withLock KluzoFolderSyncResult(succeeded = false, error = msg)
                }

                // Step D: Read previous metadata (for incremental .kpack mirroring and wallpaper persistence).
                val previousMeta = readMeta(storage)
                val previousHashes = previousMeta?.extensions?.associate { it.id to it.sha256 }.orEmpty()
                val existingExtFiles = storage.listChildNames(KluzoFolderSyncConstants.EXTENSIONS_SUBDIR).toSet()
                val expectedExtFiles = mutableSetOf<String>()
                val extSummaries = mutableListOf<KluzoFolderExtensionSummary>()

                for (record in registry.extensions.value) {
                    val verifiedFiles = registry.exportVerifiedPackageFiles(record.id) ?: continue
                    val fileName = "${record.id}.kpack"
                    expectedExtFiles.add(fileName)
                    val changed = previousHashes[record.id] != record.approvedSha256 || fileName !in existingExtFiles
                    if (changed) {
                        val kpackBytes = ExtensionBackupComponent.buildKpackZipBytes(verifiedFiles)
                        storage.writeBytes(
                            fileName = fileName,
                            mimeType = KluzoFolderSyncConstants.MIME_KPACK,
                            bytes = kpackBytes,
                            subdirectory = KluzoFolderSyncConstants.EXTENSIONS_SUBDIR,
                        )
                    }
                    extSummaries.add(
                        KluzoFolderExtensionSummary(
                            id = record.id,
                            name = record.manifest.name,
                            version = record.manifest.version,
                            sha256 = record.approvedSha256,
                            capabilityCount = record.manifest.capabilities.size,
                        )
                    )
                }

                // Remove stale .kpack files for uninstalled extensions.
                for (existingName in existingExtFiles) {
                    if (existingName.endsWith(".kpack") && existingName !in expectedExtFiles) {
                        storage.deleteChild(existingName, KluzoFolderSyncConstants.EXTENSIONS_SUBDIR)
                    }
                }

                // Step E: Wallpaper capture (preserve previously saved wallpaper when Android restricts direct reads).
                val wallpaperExists = KluzoFolderSyncConstants.WALLPAPER_FILE_NAME in rootChildren
                var hasWallpaper = wallpaperExists
                var wallpaperSha = if (wallpaperExists) {
                    prefs.lastWallpaperSha256 ?: previousMeta?.wallpaperSha256
                } else {
                    null
                }
                var wallpaperCaptured = false

                val capturedWallpaper = wallpaperBridge.captureSystemWallpaperPng()
                if (capturedWallpaper != null && capturedWallpaper.isNotEmpty()) {
                    val newSha = sha256Hex(capturedWallpaper)
                    if (forceWallpaperRecapture || !wallpaperExists || newSha != prefs.lastWallpaperSha256) {
                        val ok = storage.writeBytes(
                            KluzoFolderSyncConstants.WALLPAPER_FILE_NAME,
                            KluzoFolderSyncConstants.MIME_PNG,
                            capturedWallpaper,
                        )
                        if (ok) {
                            hasWallpaper = true
                            wallpaperSha = newSha
                            prefs.lastWallpaperSha256 = newSha
                            wallpaperCaptured = true
                        }
                    }
                }

                // Step F: Write kluzo-meta.json last so it commits the snapshot.
                val now = clock.millis()
                val meta = KluzoFolderMeta(
                    updatedAtEpochMs = now,
                    appVersionName = appVersionNameProvider(),
                    deviceName = deviceNameProvider(),
                    hasWallpaper = hasWallpaper,
                    wallpaperSha256 = wallpaperSha,
                    extensions = extSummaries.sortedBy { it.name.lowercase() },
                )
                val metaBytes = json.encodeToString(meta).toByteArray(Charsets.UTF_8)
                storage.writeBytes(
                    KluzoFolderSyncConstants.META_FILE_NAME,
                    KluzoFolderSyncConstants.MIME_JSON,
                    metaBytes,
                )

                prefs.lastSyncEpochMs = now
                prefs.lastError = null
                _state.update {
                    it.copy(
                        lastSyncEpochMs = now,
                        lastError = null,
                        hasPermission = true,
                    )
                }

                KluzoFolderSyncResult(
                    succeeded = true,
                    timestampEpochMs = now,
                    wallpaperCaptured = wallpaperCaptured,
                )
            } catch (e: Throwable) {
                val msg = e.message ?: "Erro ao salvar na pasta do Kluzo."
                prefs.lastError = msg
                _state.update { it.copy(lastError = msg) }
                KluzoFolderSyncResult(succeeded = false, error = msg)
            } finally {
                stagingFile.delete()
                prevTempFile.delete()
                _state.update { it.copy(isSyncing = false) }
            }
        }
    }

    suspend fun savePickedWallpaper(
        imageBytes: ByteArray,
        applyToSystem: Boolean = true,
    ): Boolean {
        if (imageBytes.isEmpty() || imageBytes.size > AndroidKluzoWallpaperBridge.MAX_WALLPAPER_RESTORE_BYTES) {
            return false
        }
        val storage = currentStorage() ?: return false
        if (!storage.hasValidAccess()) return false

        return syncMutex.withLock {
            val wrote = storage.writeBytes(
                KluzoFolderSyncConstants.WALLPAPER_FILE_NAME,
                KluzoFolderSyncConstants.MIME_PNG,
                imageBytes,
            )
            if (!wrote) return@withLock false

            if (applyToSystem) {
                wallpaperBridge.restoreWallpaper(imageBytes)
            }

            val sha = sha256Hex(imageBytes)
            prefs.lastWallpaperSha256 = sha

            val existingMeta = readMeta(storage)
            val now = clock.millis()
            val updatedMeta = (existingMeta ?: KluzoFolderMeta(
                updatedAtEpochMs = now,
                appVersionName = appVersionNameProvider(),
                deviceName = deviceNameProvider(),
            )).copy(
                updatedAtEpochMs = now,
                hasWallpaper = true,
                wallpaperSha256 = sha,
            )
            storage.writeBytes(
                KluzoFolderSyncConstants.META_FILE_NAME,
                KluzoFolderSyncConstants.MIME_JSON,
                json.encodeToString(updatedMeta).toByteArray(Charsets.UTF_8),
            )
            prefs.lastSyncEpochMs = now
            _state.update { it.copy(lastSyncEpochMs = now, lastError = null) }
            true
        }
    }

    private fun readMeta(storage: KluzoFolderStorage): KluzoFolderMeta? {
        val bytes = storage.readBytes(KluzoFolderSyncConstants.META_FILE_NAME) ?: return null
        return try {
            json.decodeFromString<KluzoFolderMeta>(bytes.toString(Charsets.UTF_8))
        } catch (_: Throwable) {
            null
        }
    }

    private fun currentStorage(): KluzoFolderStorage? {
        val uriStr = prefs.folderTreeUri ?: return null
        return openSafStorageOrNull(uriStr)
    }

    private fun openSafStorageOrNull(uriStr: String): KluzoFolderStorage? {
        return storageByUriString(uriStr)
    }

    companion object {
        private val OBSERVED_DB_TABLES = arrayOf(
            "Theme",
            "Shapes",
            "Transparencies",
            "Typography",
            "Widget",
            "Searchable",
            "CustomAttributes",
            "SearchAction",
        )

        fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val hex = CharArray(digest.size * 2)
            val digits = "0123456789abcdef"
            for (i in digest.indices) {
                val b = digest[i].toInt() and 0xFF
                hex[i * 2] = digits[b ushr 4]
                hex[i * 2 + 1] = digits[b and 0x0F]
            }
            return String(hex)
        }

        fun createDefault(
            context: Context,
            backupManager: BackupManager,
            registry: ExtensionRegistry,
            settingsObserver: LauncherSettingsObserver,
            database: AppDatabase,
            settingsStore: ExtensionSettingsStore,
            privateStorage: ExtensionPrivateStorage,
        ): KluzoFolderSyncManager {
            val appContext = context.applicationContext
            val manager = KluzoFolderSyncManager(
                prefs = AndroidKluzoFolderPrefs(appContext),
                storageFactory = SafKluzoFolderStorageFactory(appContext),
                backupBackend = DefaultKluzoBackupBackend(backupManager),
                registry = registry,
                wallpaperBridge = AndroidKluzoWallpaperBridge(appContext),
                workScheduler = WorkManagerKluzoFolderWorkScheduler(appContext),
                cacheDir = appContext.cacheDir,
                appVersionNameProvider = {
                    try {
                        appContext.packageManager.getPackageInfo(appContext.packageName, 0).versionName.orEmpty()
                    } catch (_: Throwable) {
                        ""
                    }
                },
                takePersistablePermission = { uri ->
                    try {
                        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        appContext.contentResolver.takePersistableUriPermission(uri, flags)
                        true
                    } catch (_: Throwable) {
                        false
                    }
                },
            )
            manager.startObserving(
                settingsObserver = settingsObserver,
                database = database,
                settingsStore = settingsStore,
                privateStorage = privateStorage,
            )
            return manager
        }
    }
}

class KluzoFolderSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {
    override suspend fun doWork(): Result {
        val manager = getKoin().getOrNull<KluzoFolderSyncManager>() ?: return Result.success()
        val result = manager.syncNow()
        return when {
            result.succeeded || result.skipped -> Result.success()
            runAttemptCount < 2 -> Result.retry()
            else -> Result.failure()
        }
    }
}
