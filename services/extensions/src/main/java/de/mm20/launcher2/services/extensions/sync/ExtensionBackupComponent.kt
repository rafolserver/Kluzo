package de.mm20.launcher2.services.extensions.sync

import android.util.Log
import de.mm20.launcher2.backup.Backupable
import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class BackedUpExtensionEntry(
    val id: String,
    val enabled: Boolean,
    val approvedSha256: String,
    val installedAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

class ExtensionBackupComponent(
    private val registry: ExtensionRegistry,
    private val storage: ExtensionPrivateStorage,
    private val settingsStore: ExtensionSettingsStore,
    private val parser: KpackParser = KpackParser(),
) : Backupable {

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }

    override suspend fun backup(toDir: File) = withContext(Dispatchers.IO) {
        val archiveFile = File(toDir, ARCHIVE_FILE_NAME)
        val tempFile = File(toDir, "$ARCHIVE_FILE_NAME.tmp")
        val records = registry.extensions.value
        val index = ArrayList<BackedUpExtensionEntry>(records.size)

        try {
            tempFile.outputStream().use { out ->
                ZipOutputStream(out).use { zip ->
                    for (record in records) {
                        val verifiedFiles = registry.exportVerifiedPackageFiles(record.id) ?: continue
                        index.add(
                            BackedUpExtensionEntry(
                                id = record.id,
                                enabled = record.enabled,
                                approvedSha256 = record.approvedSha256,
                                installedAtEpochMs = record.installedAtEpochMs,
                                updatedAtEpochMs = record.updatedAtEpochMs,
                            )
                        )

                        for ((relativePath, bytes) in verifiedFiles.toSortedMap()) {
                            writeZipEntry(zip, "$PKG_PREFIX${record.id}/$relativePath", bytes)
                        }

                        storage.readRawStateBytes(record.id)?.let { stateBytes ->
                            writeZipEntry(zip, "$STATE_PREFIX${record.id}.json", stateBytes)
                        }

                        settingsStore.readRawSettingsBytes(record.id)?.let { settingsBytes ->
                            writeZipEntry(zip, "$SETTINGS_PREFIX${record.id}.json", settingsBytes)
                        }
                    }

                    val indexBytes = json.encodeToString(index).toByteArray(Charsets.UTF_8)
                    writeZipEntry(zip, INDEX_ENTRY_NAME, indexBytes)
                }
            }

            if (!tempFile.renameTo(archiveFile)) {
                tempFile.copyTo(archiveFile, overwrite = true)
                tempFile.delete()
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }
    }

    override suspend fun restore(fromDir: File) = withContext(Dispatchers.IO) {
        val archiveFile = File(fromDir, ARCHIVE_FILE_NAME)
        if (!archiveFile.isFile) return@withContext

        val entries = readArchiveSafely(archiveFile)
        val indexBytes = entries[INDEX_ENTRY_NAME] ?: return@withContext
        val index = try {
            json.decodeFromString<List<BackedUpExtensionEntry>>(indexBytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            logWarn("Failed to parse extension backup index: ${e.message}")
            return@withContext
        }

        for (entry in index) {
            if (!ManifestValidator.isValidExtensionId(entry.id)) {
                logWarn("Skipping invalid extension id in backup: ${entry.id}")
                continue
            }

            val pkgPrefix = "$PKG_PREFIX${entry.id}/"
            val pkgFiles = LinkedHashMap<String, ByteArray>()
            for ((path, bytes) in entries) {
                if (path.startsWith(pkgPrefix)) {
                    val relativePath = path.removePrefix(pkgPrefix)
                    if (relativePath.isNotEmpty()) {
                        pkgFiles[relativePath] = bytes
                    }
                }
            }
            if (pkgFiles.isEmpty()) {
                logWarn("Skipping extension '${entry.id}' with no package files in backup")
                continue
            }

            val parsed = try {
                val kpackBytes = buildKpackZipBytes(pkgFiles)
                parser.parse(ByteArrayInputStream(kpackBytes))
            } catch (e: Exception) {
                logWarn("Rejected invalid backed-up .kpack for '${entry.id}': ${e.message}")
                continue
            }

            if (parsed.manifest.id != entry.id) {
                logWarn("Skipping extension '${entry.id}' due to manifest id mismatch (${parsed.manifest.id})")
                continue
            }
            if (!parsed.sha256.equals(entry.approvedSha256, ignoreCase = false)) {
                logWarn("Rejected tampered extension '${entry.id}' (SHA-256 mismatch on restore)")
                continue
            }

            try {
                registry.installApproved(parsed)
                registry.setEnabled(entry.id, entry.enabled)
            } catch (e: Exception) {
                logWarn("Failed to install restored extension '${entry.id}': ${e.message}")
                continue
            }

            entries["$STATE_PREFIX${entry.id}.json"]?.let { stateBytes ->
                try {
                    storage.restoreRawStateBytes(entry.id, stateBytes)
                } catch (e: Exception) {
                    logWarn("Failed to restore state for '${entry.id}': ${e.message}")
                }
            }

            entries["$SETTINGS_PREFIX${entry.id}.json"]?.let { settingsBytes ->
                try {
                    settingsStore.restoreRawSettingsBytes(entry.id, settingsBytes)
                } catch (e: Exception) {
                    logWarn("Failed to restore settings for '${entry.id}': ${e.message}")
                }
            }
        }
    }

    private fun readArchiveSafely(archiveFile: File): Map<String, ByteArray> {
        val result = LinkedHashMap<String, ByteArray>()
        var entryCount = 0
        var totalBytes = 0L

        archiveFile.inputStream().use { input ->
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entryCount++
                    if (entryCount > MAX_BACKUP_ENTRIES) {
                        throw IllegalStateException("Extension backup exceeds max entry count ($MAX_BACKUP_ENTRIES)")
                    }
                    val normalized = entry.name.replace('\\', '/')
                    if (!isSafeEntryName(normalized)) {
                        zip.closeEntry()
                        continue
                    }
                    if (entry.isDirectory) {
                        zip.closeEntry()
                        continue
                    }
                    if (normalized in result) {
                        throw IllegalStateException("Duplicate entry '$normalized' in extension backup")
                    }

                    val buffer = ByteArrayOutputStream()
                    val chunk = ByteArray(8 * 1024)
                    while (true) {
                        val read = zip.read(chunk)
                        if (read < 0) break
                        totalBytes += read
                        if (totalBytes > MAX_BACKUP_UNCOMPRESSED_BYTES) {
                            throw IllegalStateException("Extension backup exceeds max uncompressed size")
                        }
                        buffer.write(chunk, 0, read)
                    }
                    result[normalized] = buffer.toByteArray()
                    zip.closeEntry()
                }
            }
        }
        return result
    }

    private fun isSafeEntryName(name: String): Boolean {
        if (name.isBlank() || name.startsWith("/") || name.indexOf('\u0000') >= 0) return false
        val segments = name.split('/')
        return segments.none { it == ".." || it == "." || it.isEmpty() }
    }

    private fun writeZipEntry(zip: ZipOutputStream, entryName: String, bytes: ByteArray) {
        val entry = ZipEntry(entryName).apply { time = 0L }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun logWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: Throwable) {
            // Avoid failing pure JVM unit tests where android.util.Log is stubbed.
        }
    }

    companion object {
        const val ARCHIVE_FILE_NAME = "kluzo_extensions.zip"
        private const val INDEX_ENTRY_NAME = "index.json"
        private const val PKG_PREFIX = "pkg/"
        private const val STATE_PREFIX = "state/"
        private const val SETTINGS_PREFIX = "settings/"
        private const val MAX_BACKUP_ENTRIES = 2048
        private const val MAX_BACKUP_UNCOMPRESSED_BYTES = 64L * 1024L * 1024L
        private const val TAG = "ExtensionBackup"

        fun buildKpackZipBytes(files: Map<String, ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zip ->
                for ((relativePath, bytes) in files.toSortedMap()) {
                    require(relativePath != ExtensionConstants.ASSETS_DIR_PREFIX && relativePath.isNotBlank())
                    val entry = ZipEntry(relativePath).apply { time = 0L }
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            return out.toByteArray()
        }
    }
}
