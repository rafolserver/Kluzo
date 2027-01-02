package de.mm20.launcher2.extensions.model

import kotlinx.serialization.Serializable

@Serializable
data class InstalledExtensionRecord(
    val id: String,
    val manifest: ExtensionManifest,
    val approvedSha256: String,
    val enabled: Boolean,
    val needsReapproval: Boolean = false,
    val lastIntegrityError: String? = null,
    val installedAtEpochMs: Long,
    val updatedAtEpochMs: Long,
)

enum class AuditMode {
    INSTALL,
    UPDATE,
    REAPPROVAL,
}

data class ModifiedCapability(
    val previous: ExtensionCapability,
    val current: ExtensionCapability,
)

data class CapabilityDiff(
    val added: List<ExtensionCapability>,
    val removed: List<ExtensionCapability>,
    val modified: List<ModifiedCapability>,
    val unchanged: List<ExtensionCapability>,
) {
    val hasChanges: Boolean
        get() = added.isNotEmpty() || removed.isNotEmpty() || modified.isNotEmpty()
}

data class ExtensionAuditReport(
    val mode: AuditMode,
    val manifest: ExtensionManifest,
    val sha256: String,
    val totalUncompressedBytes: Long,
    val assetPaths: List<String>,
    val previousVersion: String?,
    val previousSha256: String?,
    val capabilityDiff: CapabilityDiff?,
)

data class ParsedKpack(
    val manifest: ExtensionManifest,
    val mainJs: String,
    val files: Map<String, ByteArray>,
    val sha256: String,
    val totalUncompressedBytes: Long,
)

data class ExtensionAuditSession(
    val report: ExtensionAuditReport,
    val parsedKpack: ParsedKpack?,
)

data class VerifiedExtensionCode(
    val record: InstalledExtensionRecord,
    val mainJs: String,
    val files: Map<String, ByteArray>,
)
