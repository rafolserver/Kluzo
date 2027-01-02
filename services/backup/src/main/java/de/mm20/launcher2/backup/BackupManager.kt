package de.mm20.launcher2.backup

import android.content.Context
import android.net.Uri
import android.os.Build
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupManager(
    private val context: Context,
    private val components: List<Backupable>,
) {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val ioMutex = Mutex()

    /**
     * Create a backup
     * @return Uri to the created backup archive
     */
    suspend fun backup(
        uri: Uri
    ) {
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                val outputStream = context.contentResolver.openOutputStream(uri) ?: return@withLock
                outputStream.use { out ->
                    writeBackupToStreamLocked(out)
                }
            }
        }
    }

    suspend fun backupToFile(file: File) {
        withContext(Dispatchers.IO) {
            ioMutex.withLock {
                file.parentFile?.mkdirs()
                val temp = File(file.parentFile, "${file.name}.tmp")
                try {
                    temp.outputStream().use { out ->
                        writeBackupToStreamLocked(out)
                    }
                    if (!temp.renameTo(file)) {
                        temp.copyTo(file, overwrite = true)
                        temp.delete()
                    }
                } catch (e: Throwable) {
                    temp.delete()
                    throw e
                }
            }
        }
    }

    private suspend fun writeBackupToStreamLocked(outputStream: OutputStream) {
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)

        val meta = BackupMetadata(
            appVersionName = packageInfo.versionName ?: "",
            timestamp = System.currentTimeMillis(),
            deviceName = Build.MODEL,
            format = BackupFormat,
        )

        val backupDir = File(context.cacheDir, "backup")
        if (backupDir.exists()) {
            backupDir.deleteRecursively()
        }
        backupDir.mkdirs()

        val metaFile = File(backupDir, "meta")
        meta.writeToFile(metaFile)

        for (component in components) {
            try {
                component.backup(backupDir)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("BackupManager", "Failed to back up ${component::class.java.name}", e)
            }
        }

        createArchive(backupDir, outputStream)
    }

    suspend fun restore(
        uri: Uri,
    ) {
        val job = scope.launch {
            withContext(Dispatchers.IO) {
                ioMutex.withLock {
                    val inputStream = context.contentResolver.openInputStream(uri) ?: return@withLock
                    inputStream.use { input ->
                        restoreFromStreamLocked(input)
                    }
                }
            }
        }
        job.join()
    }

    suspend fun restoreFromFile(file: File) {
        val job = scope.launch {
            withContext(Dispatchers.IO) {
                ioMutex.withLock {
                    file.inputStream().use { input ->
                        restoreFromStreamLocked(input)
                    }
                }
            }
        }
        job.join()
    }

    private suspend fun restoreFromStreamLocked(inputStream: InputStream) {
        val restoreDir = File(context.cacheDir, "restore")
        if (restoreDir.exists()) {
            restoreDir.deleteRecursively()
        }
        restoreDir.mkdirs()
        extractArchive(inputStream, restoreDir)

        for (component in components) {
            // Don't let a single broken component abort the restore (or crash the app)
            try {
                component.restore(restoreDir)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("BackupManager", "Failed to restore ${component::class.java.name}", e)
            }
        }
    }

    suspend fun readBackupMeta(uri: Uri): BackupMetadata? {
        return withContext(Dispatchers.IO) {
            try {
                val inputStream =
                    context.contentResolver.openInputStream(uri) ?: return@withContext null
                inputStream.use { readBackupMetaFromStream(it) }
            } catch (e: IOException) {
                Log.e("BackupManager", "Failed to read backup metadata", e)
                null
            } catch (e: SecurityException) {
                Log.e("BackupManager", "Failed to read backup metadata", e)
                null
            }
        }
    }

    suspend fun readBackupMetaFromFile(file: File): BackupMetadata? {
        return withContext(Dispatchers.IO) {
            try {
                if (!file.isFile) return@withContext null
                file.inputStream().use { readBackupMetaFromStream(it) }
            } catch (e: IOException) {
                Log.e("BackupManager", "Failed to read backup metadata", e)
                null
            }
        }
    }

    private suspend fun readBackupMetaFromStream(inputStream: InputStream): BackupMetadata? {
        ZipInputStream(inputStream).use { zipStream ->
            var entry = zipStream.nextEntry
            while (entry != null) {
                if (entry.name == "meta") {
                    return BackupMetadata.fromInputStream(zipStream)
                }

                zipStream.closeEntry()

                entry = zipStream.nextEntry
            }
        }
        return null
    }

    private suspend fun createArchive(dir: File, outputStream: OutputStream) = withContext(Dispatchers.IO){
        val zipStream = ZipOutputStream(outputStream)

        val fileList = dir.listFiles().orEmpty()

        for (file in fileList) {
            if (!file.isFile) continue
            zipStream.putNextEntry(ZipEntry(file.name))
            file.inputStream().use {
                it.copyTo(zipStream)
            }
            zipStream.closeEntry()
        }
        zipStream.flush()
        zipStream.finish()
    }

    private suspend fun extractArchive(inputStream: InputStream, outDir: File) = withContext(Dispatchers.IO) {
        val canonicalOutDir = outDir.canonicalFile.toPath()
        val zipStream = ZipInputStream(inputStream)
        var entry = zipStream.nextEntry
        while(entry != null) {
            val file = File(outDir, entry.name)
            val canonicalTarget = file.canonicalFile.toPath()
            if (!canonicalTarget.startsWith(canonicalOutDir) || canonicalTarget == canonicalOutDir) {
                Log.w("BackupManager", "Skipping unsafe zip entry: ${entry.name}")
                zipStream.closeEntry()
                entry = zipStream.nextEntry
                continue
            }
            if (entry.isDirectory) {
                file.mkdirs()
                zipStream.closeEntry()
                entry = zipStream.nextEntry
                continue
            }
            file.parentFile?.mkdirs()
            file.outputStream().use {
                zipStream.copyTo(it)
            }
            zipStream.closeEntry()

            entry = zipStream.nextEntry
        }
    }

    fun checkCompatibility(meta: BackupMetadata): BackupCompatibility {
        val format = meta.format.split(".")
        val x = format.getOrNull(0)?.toIntOrNull() ?: return BackupCompatibility.Incompatible
        val y = format.getOrNull(1)?.toIntOrNull() ?: return BackupCompatibility.Incompatible
        if (x != BackupFormatMajor) return BackupCompatibility.Incompatible
        if (y != BackupFormatMinor) return BackupCompatibility.PartiallyCompatible
        return BackupCompatibility.Compatible
    }

    companion object {
        /**
         * Format changelog:
         * - 1.5: added `weight` to favorites
         * - 1.9: migrate from proto to json data store
         */

        private const val BackupFormatMajor = 1
        private const val BackupFormatMinor = 9
        internal const val BackupFormat = "$BackupFormatMajor.$BackupFormatMinor"
    }
}

enum class BackupCompatibility {
    /**
     * Fully compatible, can be fully restored
     */
    Compatible,

    /**
     * Incompatible, cannot be restored
     */
    Incompatible,

    /**
     * Compatible but has been created on a different version and parts of the backup use a different format
     * or were not supported / are not supported anymore so parts of the backup might not be restored.
     */
    PartiallyCompatible
}