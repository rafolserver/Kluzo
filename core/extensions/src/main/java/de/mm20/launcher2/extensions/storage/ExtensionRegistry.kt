package de.mm20.launcher2.extensions.storage

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.integrity.IntegrityResult
import de.mm20.launcher2.extensions.kpack.SvgSanitizer
import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.model.AuditMode
import de.mm20.launcher2.extensions.model.CapabilityDiff
import de.mm20.launcher2.extensions.model.ExtensionAuditReport
import de.mm20.launcher2.extensions.model.ExtensionAuditSession
import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.ExtensionIntegrityException
import de.mm20.launcher2.extensions.model.InstalledExtensionRecord
import de.mm20.launcher2.extensions.model.InvalidManifestException
import de.mm20.launcher2.extensions.model.ModifiedCapability
import de.mm20.launcher2.extensions.model.ParsedKpack
import de.mm20.launcher2.extensions.model.VerifiedExtensionCode
import de.mm20.launcher2.extensions.security.ApprovedExtensionPolicy
import de.mm20.launcher2.extensions.security.ExtensionPolicyProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Clock

class ExtensionRegistry(
    private val rootDir: File,
    private val clock: Clock = Clock.systemUTC(),
) : ExtensionPolicyProvider {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = false
    }

    private val lock = Any()
    private val registryFile = File(rootDir, ExtensionConstants.REGISTRY_FILE_NAME)
    private val _extensions = MutableStateFlow<List<InstalledExtensionRecord>>(emptyList())
    val extensions: StateFlow<List<InstalledExtensionRecord>> = _extensions.asStateFlow()

    @Volatile
    var onExtensionInvalidated: ((String) -> Unit)? = null

    init {
        rootDir.mkdirs()
        synchronized(lock) {
            _extensions.value = loadRecordsLocked()
        }
    }

    override fun getActivePolicy(extensionId: String): ApprovedExtensionPolicy? {
        val record = _extensions.value.firstOrNull { it.id == extensionId } ?: return null
        return ApprovedExtensionPolicy(
            extensionId = record.id,
            enabled = record.enabled,
            needsReapproval = record.needsReapproval,
            manifest = record.manifest,
        )
    }

    fun getRecord(extensionId: String): InstalledExtensionRecord? =
        _extensions.value.firstOrNull { it.id == extensionId }

    fun extensionDir(extensionId: String): File {
        require(ManifestValidator.isValidExtensionId(extensionId)) {
            "Invalid extension id '$extensionId'"
        }
        val dir = File(rootDir, extensionId)
        val canonicalRoot = rootDir.canonicalFile.toPath()
        val canonicalDir = dir.canonicalFile.toPath()
        if (!canonicalDir.startsWith(canonicalRoot) || canonicalDir == canonicalRoot) {
            throw SecurityException("Extension directory escapes private root for '$extensionId'")
        }
        return dir
    }

    fun packageDir(extensionId: String): File =
        File(extensionDir(extensionId), ExtensionConstants.PACKAGE_DIR_NAME)

    fun buildAuditSession(parsed: ParsedKpack): ExtensionAuditSession {
        val existing = getRecord(parsed.manifest.id)
        val mode = if (existing == null) AuditMode.INSTALL else AuditMode.UPDATE
        val diff = existing?.let { computeCapabilityDiff(it.manifest.capabilities, parsed.manifest.capabilities) }
        val assetPaths = parsed.files.keys
            .filter { it.startsWith(ExtensionConstants.ASSETS_DIR_PREFIX) }
            .sorted()

        return ExtensionAuditSession(
            report = ExtensionAuditReport(
                mode = mode,
                manifest = parsed.manifest,
                sha256 = parsed.sha256,
                totalUncompressedBytes = parsed.totalUncompressedBytes,
                assetPaths = assetPaths,
                previousVersion = existing?.manifest?.version,
                previousSha256 = existing?.approvedSha256,
                capabilityDiff = diff,
            ),
            parsedKpack = parsed,
        )
    }

    fun installApproved(parsed: ParsedKpack): InstalledExtensionRecord {
        val extensionId = parsed.manifest.id
        require(ManifestValidator.isValidExtensionId(extensionId)) {
            "Invalid extension id '$extensionId'"
        }
        val now = clock.millis()

        val record = synchronized(lock) {
            val extDir = extensionDir(extensionId)
            extDir.mkdirs()

            val stagingDir = File(extDir, ExtensionConstants.PACKAGE_STAGING_DIR_NAME)
            val pkgDir = File(extDir, ExtensionConstants.PACKAGE_DIR_NAME)
            val backupDir = File(extDir, ExtensionConstants.PACKAGE_BACKUP_DIR_NAME)

            stagingDir.deleteRecursively()
            backupDir.deleteRecursively()
            stagingDir.mkdirs()

            for ((relativePath, bytes) in parsed.files) {
                if (!ExtensionIntegrity.isAllowedRelativePath(relativePath)) {
                    stagingDir.deleteRecursively()
                    throw SecurityException("Disallowed file '$relativePath' during extension install")
                }
                val target = File(stagingDir, relativePath)
                target.parentFile?.mkdirs()
                target.writeBytes(bytes)
            }

            when (val check = ExtensionIntegrity.verifyPackageDirectory(stagingDir, parsed.sha256)) {
                is IntegrityResult.Valid -> Unit
                is IntegrityResult.Invalid -> {
                    stagingDir.deleteRecursively()
                    throw ExtensionIntegrityException(
                        extensionId = extensionId,
                        expectedSha256 = parsed.sha256,
                        actualSha256 = check.actualSha256,
                        message = "Staged install failed integrity check: ${check.reason}",
                    )
                }
            }

            val hadExistingPkg = pkgDir.exists()
            if (hadExistingPkg && !pkgDir.renameTo(backupDir)) {
                stagingDir.deleteRecursively()
                throw IOException("Failed to prepare atomic package swap for '$extensionId'")
            }
            if (!stagingDir.renameTo(pkgDir)) {
                if (hadExistingPkg) backupDir.renameTo(pkgDir)
                stagingDir.deleteRecursively()
                throw IOException("Failed to finalize package directory for '$extensionId'")
            }
            backupDir.deleteRecursively()

            val currentList = _extensions.value.toMutableList()
            val previous = currentList.firstOrNull { it.id == extensionId }
            val updated = InstalledExtensionRecord(
                id = extensionId,
                manifest = parsed.manifest,
                approvedSha256 = parsed.sha256,
                enabled = true,
                needsReapproval = false,
                lastIntegrityError = null,
                installedAtEpochMs = previous?.installedAtEpochMs ?: now,
                updatedAtEpochMs = now,
            )
            currentList.removeAll { it.id == extensionId }
            currentList.add(updated)
            val sorted = currentList.sortedBy { it.manifest.name.lowercase() }
            saveRecordsLocked(sorted)
            _extensions.value = sorted
            updated
        }

        onExtensionInvalidated?.invoke(extensionId)
        return record
    }

    fun setEnabled(extensionId: String, enabled: Boolean): InstalledExtensionRecord {
        val result = synchronized(lock) {
            val currentList = _extensions.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == extensionId }
            if (index < 0) {
                throw IllegalArgumentException("Extension '$extensionId' is not installed")
            }
            val existing = currentList[index]
            if (enabled) {
                if (existing.needsReapproval) {
                    throw ExtensionIntegrityException(
                        extensionId = extensionId,
                        expectedSha256 = existing.approvedSha256,
                        actualSha256 = null,
                        message = "Extension '$extensionId' requires re-approval before enabling",
                    )
                }
                val check = ExtensionIntegrity.verifyPackageDirectory(
                    packageDir(extensionId),
                    existing.approvedSha256,
                )
                if (check is IntegrityResult.Invalid) {
                    val flagged = existing.copy(
                        enabled = false,
                        needsReapproval = true,
                        lastIntegrityError = check.reason,
                        updatedAtEpochMs = clock.millis(),
                    )
                    currentList[index] = flagged
                    saveRecordsLocked(currentList)
                    _extensions.value = currentList
                    onExtensionInvalidated?.invoke(extensionId)
                    throw ExtensionIntegrityException(
                        extensionId = extensionId,
                        expectedSha256 = existing.approvedSha256,
                        actualSha256 = check.actualSha256,
                        message = check.reason,
                    )
                }
            }
            val updated = existing.copy(
                enabled = enabled,
                updatedAtEpochMs = clock.millis(),
            )
            currentList[index] = updated
            saveRecordsLocked(currentList)
            _extensions.value = currentList
            updated
        }
        if (!enabled) {
            onExtensionInvalidated?.invoke(extensionId)
        }
        return result
    }

    fun prepareReapprovalAudit(extensionId: String): ExtensionAuditSession {
        val existing = getRecord(extensionId)
            ?: throw IllegalArgumentException("Extension '$extensionId' is not installed")
        val files = readAndValidateDiskPackage(extensionId)
        val manifestBytes = files[ExtensionConstants.MANIFEST_ENTRY]
            ?: throw InvalidManifestException("Missing manifest.json for '$extensionId'")
        val manifest = ManifestValidator.parseAndValidate(manifestBytes.toString(Charsets.UTF_8))
        val sha256 = ExtensionIntegrity.computeSha256(files)
        val totalBytes = files.values.sumOf { it.size.toLong() }
        val assetPaths = files.keys
            .filter { it.startsWith(ExtensionConstants.ASSETS_DIR_PREFIX) }
            .sorted()
        val diff = computeCapabilityDiff(existing.manifest.capabilities, manifest.capabilities)

        return ExtensionAuditSession(
            report = ExtensionAuditReport(
                mode = AuditMode.REAPPROVAL,
                manifest = manifest,
                sha256 = sha256,
                totalUncompressedBytes = totalBytes,
                assetPaths = assetPaths,
                previousVersion = existing.manifest.version,
                previousSha256 = existing.approvedSha256,
                capabilityDiff = diff,
            ),
            parsedKpack = null,
        )
    }

    fun approveReapproval(extensionId: String, expectedSha256: String): InstalledExtensionRecord {
        val updated = synchronized(lock) {
            val currentList = _extensions.value.toMutableList()
            val index = currentList.indexOfFirst { it.id == extensionId }
            if (index < 0) {
                throw IllegalArgumentException("Extension '$extensionId' is not installed")
            }
            val existing = currentList[index]
            val files = readAndValidateDiskPackage(extensionId)
            val actualSha256 = ExtensionIntegrity.computeSha256(files)
            if (!ExtensionIntegrity.matchesConstantTime(expectedSha256, actualSha256)) {
                throw ExtensionIntegrityException(
                    extensionId = extensionId,
                    expectedSha256 = expectedSha256,
                    actualSha256 = actualSha256,
                    message = "Extension files changed again during re-approval",
                )
            }
            val manifest = ManifestValidator.parseAndValidate(
                files.getValue(ExtensionConstants.MANIFEST_ENTRY).toString(Charsets.UTF_8)
            )
            if (manifest.id != extensionId) {
                throw InvalidManifestException(
                    "Manifest id '${manifest.id}' does not match installed extension '$extensionId'"
                )
            }
            val record = existing.copy(
                manifest = manifest,
                approvedSha256 = actualSha256,
                enabled = true,
                needsReapproval = false,
                lastIntegrityError = null,
                updatedAtEpochMs = clock.millis(),
            )
            currentList[index] = record
            val sorted = currentList.sortedBy { it.manifest.name.lowercase() }
            saveRecordsLocked(sorted)
            _extensions.value = sorted
            record
        }
        onExtensionInvalidated?.invoke(extensionId)
        return updated
    }

    fun remove(extensionId: String): Boolean {
        val removed = synchronized(lock) {
            val currentList = _extensions.value.toMutableList()
            val didRemove = currentList.removeAll { it.id == extensionId }
            if (!didRemove) return@synchronized false
            saveRecordsLocked(currentList)
            _extensions.value = currentList
            if (ManifestValidator.isValidExtensionId(extensionId)) {
                extensionDir(extensionId).deleteRecursively()
            }
            true
        }
        if (removed) {
            onExtensionInvalidated?.invoke(extensionId)
        }
        return removed
    }

    fun verifyAndLoadCode(extensionId: String): VerifiedExtensionCode {
        val record = synchronized(lock) {
            _extensions.value.firstOrNull { it.id == extensionId }
        } ?: throw SecurityException("Extension '$extensionId' is not installed")

        if (record.needsReapproval) {
            throw ExtensionIntegrityException(
                extensionId = extensionId,
                expectedSha256 = record.approvedSha256,
                actualSha256 = null,
                message = record.lastIntegrityError ?: "Extension '$extensionId' requires re-approval",
            )
        }
        if (!record.enabled) {
            throw SecurityException("Extension '$extensionId' is disabled")
        }

        val check = ExtensionIntegrity.verifyPackageDirectory(packageDir(extensionId), record.approvedSha256)
        when (check) {
            is IntegrityResult.Valid -> {
                val mainJs = check.files.getValue(ExtensionConstants.MAIN_JS_ENTRY).toString(Charsets.UTF_8)
                return VerifiedExtensionCode(
                    record = record,
                    mainJs = mainJs,
                    files = check.files,
                )
            }

            is IntegrityResult.Invalid -> {
                synchronized(lock) {
                    val currentList = _extensions.value.toMutableList()
                    val idx = currentList.indexOfFirst { it.id == extensionId }
                    if (idx >= 0) {
                        currentList[idx] = currentList[idx].copy(
                            enabled = false,
                            needsReapproval = true,
                            lastIntegrityError = check.reason,
                            updatedAtEpochMs = clock.millis(),
                        )
                        saveRecordsLocked(currentList)
                        _extensions.value = currentList
                    }
                }
                onExtensionInvalidated?.invoke(extensionId)
                throw ExtensionIntegrityException(
                    extensionId = extensionId,
                    expectedSha256 = record.approvedSha256,
                    actualSha256 = check.actualSha256,
                    message = check.reason,
                )
            }
        }
    }

    fun exportVerifiedPackageFiles(extensionId: String): Map<String, ByteArray>? {
        val record = synchronized(lock) {
            _extensions.value.firstOrNull { it.id == extensionId }
        } ?: return null
        if (record.needsReapproval) return null
        val pkgDir = packageDir(extensionId)
        if (!pkgDir.isDirectory) return null
        return when (val check = ExtensionIntegrity.verifyPackageDirectory(pkgDir, record.approvedSha256)) {
            is IntegrityResult.Valid -> check.files
            is IntegrityResult.Invalid -> null
        }
    }

    fun computeCapabilityDiff(
        previous: List<ExtensionCapability>,
        current: List<ExtensionCapability>,
    ): CapabilityDiff {
        val prevMap = previous.associateBy { it.type }
        val currMap = current.associateBy { it.type }

        val added = mutableListOf<ExtensionCapability>()
        val removed = mutableListOf<ExtensionCapability>()
        val modified = mutableListOf<ModifiedCapability>()
        val unchanged = mutableListOf<ExtensionCapability>()

        for (cap in current) {
            val prev = prevMap[cap.type]
            when {
                prev == null -> added.add(cap)
                prev.scopeKey() != cap.scopeKey() || prev.reason != cap.reason ->
                    modified.add(ModifiedCapability(previous = prev, current = cap))
                else -> unchanged.add(cap)
            }
        }
        for (prev in previous) {
            if (prev.type !in currMap) {
                removed.add(prev)
            }
        }
        return CapabilityDiff(
            added = added,
            removed = removed,
            modified = modified,
            unchanged = unchanged,
        )
    }

    private fun readAndValidateDiskPackage(extensionId: String): Map<String, ByteArray> {
        val pkgDir = packageDir(extensionId)
        val probe = ExtensionIntegrity.verifyPackageDirectory(pkgDir, "0".repeat(64))
        val files = when (probe) {
            is IntegrityResult.Valid -> probe.files
            is IntegrityResult.Invalid -> {
                if (probe.actualSha256 == null) {
                    throw ExtensionIntegrityException(
                        extensionId = extensionId,
                        expectedSha256 = "",
                        actualSha256 = null,
                        message = probe.reason,
                    )
                }
                // Re-read using the actual hash once structure/allowlist/size already passed.
                when (val recheck = ExtensionIntegrity.verifyPackageDirectory(pkgDir, probe.actualSha256)) {
                    is IntegrityResult.Valid -> recheck.files
                    is IntegrityResult.Invalid -> throw ExtensionIntegrityException(
                        extensionId = extensionId,
                        expectedSha256 = probe.actualSha256,
                        actualSha256 = recheck.actualSha256,
                        message = recheck.reason,
                    )
                }
            }
        }
        for ((path, bytes) in files) {
            if (path.startsWith(ExtensionConstants.ASSETS_DIR_PREFIX)) {
                SvgSanitizer.sanitize(bytes, path)
            }
        }
        return files
    }

    private fun loadRecordsLocked(): List<InstalledExtensionRecord> {
        if (!registryFile.exists()) return emptyList()
        return try {
            val content = registryFile.readText(Charsets.UTF_8)
            if (content.isBlank()) emptyList()
            else json.decodeFromString<List<InstalledExtensionRecord>>(content)
                .sortedBy { it.manifest.name.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveRecordsLocked(records: List<InstalledExtensionRecord>) {
        rootDir.mkdirs()
        val encoded = json.encodeToString(records)
        atomicWriteText(registryFile, encoded)
    }

    companion object {
        internal fun atomicWriteText(target: File, content: String) {
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, "${target.name}.tmp")
            temp.writeText(content, Charsets.UTF_8)
            try {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    temp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        }
    }
}
