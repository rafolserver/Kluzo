package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.services.extensions.sync.ExtensionBackupComponent
import de.mm20.launcher2.services.extensions.sync.KluzoBackupBackend
import de.mm20.launcher2.services.extensions.sync.KluzoFolderBackupInfo
import de.mm20.launcher2.services.extensions.sync.KluzoFolderPrefs
import de.mm20.launcher2.services.extensions.sync.KluzoFolderSyncConstants
import de.mm20.launcher2.services.extensions.sync.KluzoFolderSyncManager
import de.mm20.launcher2.services.extensions.sync.KluzoFolderWorkScheduler
import de.mm20.launcher2.services.extensions.sync.KluzoWallpaperBridge
import de.mm20.launcher2.services.extensions.sync.LocalDirectoryKluzoFolderStorage
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class ExtensionBackupAndFolderSyncTest {

    private lateinit var tempRoot: File
    private val parser = KpackParser()

    private val neverMatchingSignatureChecker = object : SignatureChecker {
        override fun resolveProviderPackage(authority: String): String? = null
        override fun hasSignatureMatch(targetPackage: String): Boolean = false
    }

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("kluzo_sync_test_").toFile()
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun extensionBackup_roundTripPreservesPackageEnabledStateAndSettings() = runTest {
        val env1 = createExtensionEnv("env1")
        val env2 = createExtensionEnv("env2")

        val extA = installSampleExtension(env1, id = "com.rafol.kluzo.sample_a", name = "Sample A", script = "export function renderWidget(){ return null; }")
        val extB = installSampleExtension(env1, id = "com.rafol.kluzo.sample_b", name = "Sample B", script = "export function renderWidget(){ return null; }")
        env1.registry.setEnabled(extB.manifest.id, false)
        env1.storage.set(extA.manifest.id, "totalMl", JsonPrimitive(750))
        env1.settingsStore.updateSetting(extA.manifest.id, "goalMl", JsonPrimitive(2500))

        val backupDir = File(tempRoot, "backup").apply { mkdirs() }
        env1.backupComponent.backup(backupDir)

        val archive = File(backupDir, ExtensionBackupComponent.ARCHIVE_FILE_NAME)
        assertTrue(archive.isFile)

        env2.backupComponent.restore(backupDir)

        val restoredA = env2.registry.getRecord(extA.manifest.id)
        val restoredB = env2.registry.getRecord(extB.manifest.id)
        assertNotNull(restoredA)
        assertNotNull(restoredB)
        assertTrue(restoredA!!.enabled)
        assertFalse(restoredB!!.enabled)
        assertEquals(extA.approvedSha256, restoredA.approvedSha256)
        assertEquals(JsonPrimitive(750), env2.storage.get(extA.manifest.id, "totalMl"))
        assertEquals(
            JsonPrimitive(2500),
            env2.settingsStore.getMergedSettings(extA.manifest.id, restoredA.manifest)["goalMl"],
        )
    }

    @Test
    fun extensionBackup_rejectsTamperedPackageWithMismatchedSha256() = runTest {
        val env1 = createExtensionEnv("tamper1")
        val env2 = createExtensionEnv("tamper2")
        val ext = installSampleExtension(env1, id = "com.rafol.kluzo.tamper", name = "Tamper Test", script = "export const ok = 1;")

        val backupDir = File(tempRoot, "tamper_backup").apply { mkdirs() }
        env1.backupComponent.backup(backupDir)

        val archive = File(backupDir, ExtensionBackupComponent.ARCHIVE_FILE_NAME)
        val tampered = rewriteZipEntry(
            archive = archive,
            targetEntry = "pkg/${ext.manifest.id}/main.js",
            newBytes = "export const ok = 999; // tampered".toByteArray(Charsets.UTF_8),
        )
        archive.writeBytes(tampered)

        env2.backupComponent.restore(backupDir)
        assertTrue(env2.registry.extensions.value.isEmpty())
    }

    @Test
    fun folderSync_writesBackupMetaKpackAndWallpaper_andRotatesAndCleansUp() = runTest {
        val env = createExtensionEnv("sync_env")
        val folderDir = File(tempRoot, "kluzo_folder").apply { mkdirs() }
        val storage = LocalDirectoryKluzoFolderStorage(folderDir, displayName = "Kluzo")
        val prefs = InMemoryKluzoFolderPrefs()
        val fakeBackup = FakeBackupBackend(payload = "v1-backup")
        val fakeWallpaper = FakeWallpaperBridge(captured = byteArrayOf(1, 2, 3, 4))
        val scheduler = FakeWorkScheduler()
        val manager = KluzoFolderSyncManager(
            prefs = prefs,
            storageFactory = { storage },
            backupBackend = fakeBackup,
            registry = env.registry,
            wallpaperBridge = fakeWallpaper,
            workScheduler = scheduler,
            cacheDir = File(tempRoot, "cache1").apply { mkdirs() },
            appVersionNameProvider = { "1.42.2-kluzo.1" },
            deviceNameProvider = { "TestPhone" },
            clock = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC),
            restoreSettleMs = 0L,
            storageByUriString = { if (it == storage.folderUriString) storage else null },
        )

        val extA = installSampleExtension(env, id = "com.rafol.kluzo.one", name = "One", script = "export const a = 1;")
        assertTrue(manager.connectStorage(storage, requireGranted = true, runInitialSync = true))
        assertTrue(scheduler.scheduled)

        assertTrue(File(folderDir, KluzoFolderSyncConstants.BACKUP_FILE_NAME).isFile)
        assertTrue(File(folderDir, KluzoFolderSyncConstants.META_FILE_NAME).isFile)
        assertTrue(File(folderDir, KluzoFolderSyncConstants.WALLPAPER_FILE_NAME).isFile)
        assertTrue(File(folderDir, "${KluzoFolderSyncConstants.EXTENSIONS_SUBDIR}/${extA.manifest.id}.kpack").isFile)
        assertEquals("v1-backup", File(folderDir, KluzoFolderSyncConstants.BACKUP_FILE_NAME).readText())

        // Remove extension and update backup payload to verify rotation + stale .kpack cleanup.
        env.registry.remove(extA.manifest.id)
        fakeBackup.payload = "v2-backup"
        val result2 = manager.syncNow()
        assertTrue(result2.succeeded)
        assertEquals("v1-backup", File(folderDir, KluzoFolderSyncConstants.PREV_BACKUP_FILE_NAME).readText())
        assertEquals("v2-backup", File(folderDir, KluzoFolderSyncConstants.BACKUP_FILE_NAME).readText())
        assertFalse(File(folderDir, "${KluzoFolderSyncConstants.EXTENSIONS_SUBDIR}/${extA.manifest.id}.kpack").exists())
    }

    @Test
    fun folderSync_inspectAndRestoreWithWallpaper_andFallbackOnCorruptPrimary() = runTest {
        val env = createExtensionEnv("restore_env")
        val folderDir = File(tempRoot, "restore_folder").apply { mkdirs() }
        val storage = LocalDirectoryKluzoFolderStorage(folderDir, displayName = "Documents/Kluzo")
        val prefs = InMemoryKluzoFolderPrefs()
        val fakeBackup = FakeBackupBackend(payload = "GOOD_BACKUP")
        val wpBytes = byteArrayOf(9, 8, 7, 6, 5)
        val fakeWallpaper = FakeWallpaperBridge(captured = wpBytes)
        val manager = KluzoFolderSyncManager(
            prefs = prefs,
            storageFactory = { storage },
            backupBackend = fakeBackup,
            registry = env.registry,
            wallpaperBridge = fakeWallpaper,
            workScheduler = FakeWorkScheduler(),
            cacheDir = File(tempRoot, "cache2").apply { mkdirs() },
            appVersionNameProvider = { "1.42.2-kluzo.1" },
            deviceNameProvider = { "TestPhone" },
            clock = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC),
            restoreSettleMs = 0L,
            storageByUriString = { if (it == storage.folderUriString) storage else null },
        )

        installSampleExtension(env, id = "com.rafol.kluzo.agua", name = "Agua", script = "export const x = 1;")
        assertTrue(manager.connectStorage(storage, runInitialSync = true))

        // Rotate once so .prev exists with GOOD_BACKUP, then corrupt primary backup.
        fakeBackup.payload = "CORRUPT"
        assertTrue(manager.syncNow().succeeded)
        File(folderDir, KluzoFolderSyncConstants.BACKUP_FILE_NAME).writeText("NOT_A_VALID_ARCHIVE")

        val inspection = manager.inspectFolder(storage)
        assertTrue(inspection.hasBackup)
        assertTrue(inspection.hasWallpaper)
        assertEquals(1, inspection.extensionSummaries.size)
        assertEquals("Agua", inspection.extensionSummaries.first().name)

        val restoreResult = manager.restoreFromFolder(storage, restoreWallpaper = true)
        assertTrue(restoreResult.succeeded)
        assertTrue(restoreResult.usedFallbackBackup)
        assertTrue(restoreResult.wallpaperRestored)
        assertEquals("GOOD_BACKUP", fakeBackup.lastRestoredPayload)
        assertArrayEquals(wpBytes, fakeWallpaper.lastRestored)
    }

    @Test
    fun folderSync_savePickedWallpaper_updatesFolderAndMetadata() = runTest {
        val env = createExtensionEnv("wp_env")
        val folderDir = File(tempRoot, "wp_folder").apply { mkdirs() }
        val storage = LocalDirectoryKluzoFolderStorage(folderDir, displayName = "Kluzo")
        val fakeWallpaper = FakeWallpaperBridge(captured = null) // Simulate Android 13+ read restriction.
        val manager = KluzoFolderSyncManager(
            prefs = InMemoryKluzoFolderPrefs(),
            storageFactory = { storage },
            backupBackend = FakeBackupBackend("STATE"),
            registry = env.registry,
            wallpaperBridge = fakeWallpaper,
            workScheduler = FakeWorkScheduler(),
            cacheDir = File(tempRoot, "cache3").apply { mkdirs() },
            appVersionNameProvider = { "1.42.2-kluzo.1" },
            deviceNameProvider = { "Pixel" },
            clock = Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC),
            restoreSettleMs = 0L,
            storageByUriString = { if (it == storage.folderUriString) storage else null },
        )

        assertTrue(manager.connectStorage(storage, runInitialSync = true))
        assertFalse(manager.inspectFolder(storage).hasWallpaper)

        val picked = byteArrayOf(42, 43, 44, 45)
        assertTrue(manager.savePickedWallpaper(picked, applyToSystem = true))
        assertArrayEquals(picked, fakeWallpaper.lastRestored)

        val inspection = manager.inspectFolder(storage)
        assertTrue(inspection.hasWallpaper)
        assertEquals(KluzoFolderSyncManager.sha256Hex(picked), inspection.meta?.wallpaperSha256)

        // Subsequent sync when Android blocks reading must preserve existing wallpaper metadata.
        assertTrue(manager.syncNow().succeeded)
        assertTrue(manager.inspectFolder(storage).hasWallpaper)
        assertEquals(KluzoFolderSyncManager.sha256Hex(picked), manager.inspectFolder(storage).meta?.wallpaperSha256)
    }

    @Test
    fun folderSync_skipsSyncWhileRestoring() = runTest {
        val env = createExtensionEnv("suppress_env")
        val folderDir = File(tempRoot, "suppress_folder").apply { mkdirs() }
        val storage = LocalDirectoryKluzoFolderStorage(folderDir, displayName = "Kluzo")
        val fakeBackup = FakeBackupBackend("INIT")
        lateinit var manager: KluzoFolderSyncManager
        var syncDuringRestoreSkipped = false
        val checkingBackend = object : KluzoBackupBackend {
            override suspend fun backupToFile(file: File) = fakeBackup.backupToFile(file)
            override suspend fun readBackupMetaFromFile(file: File) = fakeBackup.readBackupMetaFromFile(file)
            override suspend fun restoreFromFile(file: File) {
                fakeBackup.restoreFromFile(file)
                val nested = manager.syncNow()
                syncDuringRestoreSkipped = nested.skipped
            }
        }
        manager = KluzoFolderSyncManager(
            prefs = InMemoryKluzoFolderPrefs(),
            storageFactory = { storage },
            backupBackend = checkingBackend,
            registry = env.registry,
            wallpaperBridge = FakeWallpaperBridge(null),
            workScheduler = FakeWorkScheduler(),
            cacheDir = File(tempRoot, "cache4").apply { mkdirs() },
            appVersionNameProvider = { "1.42.2-kluzo.1" },
            deviceNameProvider = { "Pixel" },
            restoreSettleMs = 0L,
            storageByUriString = { if (it == storage.folderUriString) storage else null },
        )

        assertTrue(manager.connectStorage(storage, runInitialSync = true))
        val restore = manager.restoreFromFolder(storage, restoreWallpaper = false)
        assertTrue(restore.succeeded)
        assertTrue(syncDuringRestoreSkipped)
        assertNull(manager.state.value.lastError)
    }

    private data class ExtensionEnv(
        val registry: ExtensionRegistry,
        val storage: ExtensionPrivateStorage,
        val settingsStore: ExtensionSettingsStore,
        val backupComponent: ExtensionBackupComponent,
    )

    private fun createExtensionEnv(name: String): ExtensionEnv {
        val root = File(tempRoot, name).apply { mkdirs() }
        val registry = ExtensionRegistry(root)
        val gate = CapabilityGate(registry, neverMatchingSignatureChecker)
        val storage = ExtensionPrivateStorage(registry, gate)
        val settingsStore = ExtensionSettingsStore(registry)
        val backup = ExtensionBackupComponent(registry, storage, settingsStore, parser)
        return ExtensionEnv(registry, storage, settingsStore, backup)
    }

    private fun installSampleExtension(
        env: ExtensionEnv,
        id: String,
        name: String,
        script: String,
    ) = run {
        val manifest = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "$id",
              "name": "$name",
              "version": "1.0.0",
              "description": "Test extension",
              "capabilities": [
                { "type": "storage:self", "reason": "Save state offline" }
              ],
              "settingsSchema": {
                "goalMl": { "type": "integer", "label": "Goal", "default": 2000 }
              }
            }
        """.trimIndent()
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><path d="M12 2L2 22h20z"/></svg>"""
        val zipBytes = ExtensionBackupComponent.buildKpackZipBytes(
            mapOf(
                "manifest.json" to manifest.toByteArray(Charsets.UTF_8),
                "main.js" to script.toByteArray(Charsets.UTF_8),
                "assets/drop.svg" to svg.toByteArray(Charsets.UTF_8),
            )
        )
        val parsed = parser.parse(ByteArrayInputStream(zipBytes))
        env.registry.installApproved(parsed)
    }

    private fun rewriteZipEntry(archive: File, targetEntry: String, newBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipInputStream(archive.inputStream()).use { zin ->
            ZipOutputStream(out).use { zout ->
                while (true) {
                    val entry = zin.nextEntry ?: break
                    zout.putNextEntry(ZipEntry(entry.name).apply { time = 0L })
                    if (entry.name == targetEntry) {
                        zout.write(newBytes)
                    } else {
                        zin.copyTo(zout)
                    }
                    zout.closeEntry()
                    zin.closeEntry()
                }
            }
        }
        return out.toByteArray()
    }

    private class InMemoryKluzoFolderPrefs : KluzoFolderPrefs {
        override var folderTreeUri: String? = null
        override var folderDisplayName: String? = null
        override var autoSyncEnabled: Boolean = true
        override var onboardingCompleted: Boolean = false
        override var lastSyncEpochMs: Long = 0L
        override var lastWallpaperSha256: String? = null
        override var lastError: String? = null
    }

    private class FakeBackupBackend(var payload: String) : KluzoBackupBackend {
        var lastRestoredPayload: String? = null

        override suspend fun backupToFile(file: File) {
            file.parentFile?.mkdirs()
            file.writeText(payload, Charsets.UTF_8)
        }

        override suspend fun restoreFromFile(file: File) {
            lastRestoredPayload = file.readText(Charsets.UTF_8)
        }

        override suspend fun readBackupMetaFromFile(file: File): KluzoFolderBackupInfo? {
            if (!file.isFile) return null
            val text = file.readText(Charsets.UTF_8)
            if (text == "NOT_A_VALID_ARCHIVE") return null
            return KluzoFolderBackupInfo(
                timestampEpochMs = 1_700_000_000_000L,
                deviceName = "TestPhone",
                appVersionName = "1.42.2-kluzo.1",
            )
        }
    }

    private class FakeWallpaperBridge(var captured: ByteArray?) : KluzoWallpaperBridge {
        var lastRestored: ByteArray? = null

        override fun captureSystemWallpaperPng(): ByteArray? = captured

        override fun restoreWallpaper(bytes: ByteArray): Boolean {
            lastRestored = bytes
            return true
        }
    }

    private class FakeWorkScheduler : KluzoFolderWorkScheduler {
        var scheduled: Boolean = false
        override fun schedulePeriodicSync() { scheduled = true }
        override fun cancelPeriodicSync() { scheduled = false }
    }
}
