package de.mm20.launcher2.extensions

import android.net.Uri
import de.mm20.launcher2.extensions.importer.KpackSafImporter
import de.mm20.launcher2.extensions.model.ExtensionAuditSession
import de.mm20.launcher2.extensions.model.InstalledExtensionRecord
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

class ExtensionManager(
    val registry: ExtensionRegistry,
    val importer: KpackSafImporter,
    val sandbox: ExtensionSandboxEngine,
    val storage: ExtensionPrivateStorage,
    val settingsStore: ExtensionSettingsStore,
    val capabilityGate: CapabilityGate,
) {
    val extensions: StateFlow<List<InstalledExtensionRecord>>
        get() = registry.extensions

    suspend fun inspectFromUri(uri: Uri): ExtensionAuditSession =
        importer.inspectFromUri(uri)

    suspend fun prepareReapprovalAudit(extensionId: String): ExtensionAuditSession =
        withContext(Dispatchers.IO) {
            registry.prepareReapprovalAudit(extensionId)
        }

    suspend fun confirmAudit(session: ExtensionAuditSession): InstalledExtensionRecord =
        withContext(Dispatchers.IO) {
            val parsed = session.parsedKpack
            if (parsed != null) {
                registry.installApproved(parsed)
            } else {
                registry.approveReapproval(
                    extensionId = session.report.manifest.id,
                    expectedSha256 = session.report.sha256,
                )
            }
        }

    suspend fun setEnabled(extensionId: String, enabled: Boolean): InstalledExtensionRecord =
        withContext(Dispatchers.IO) {
            registry.setEnabled(extensionId, enabled)
        }

    suspend fun remove(extensionId: String): Boolean =
        withContext(Dispatchers.IO) {
            registry.remove(extensionId)
        }
}
