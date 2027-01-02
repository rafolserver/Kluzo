package de.mm20.launcher2.extensions.security

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.ExtensionManifest
import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import de.mm20.launcher2.services.shizuku.ShizukuValidator
import de.mm20.launcher2.services.termux.TermuxScriptValidator

data class ApprovedExtensionPolicy(
    val extensionId: String,
    val enabled: Boolean,
    val needsReapproval: Boolean,
    val manifest: ExtensionManifest,
)

interface ExtensionPolicyProvider {
    fun getActivePolicy(extensionId: String): ApprovedExtensionPolicy?
}

class CapabilityGate(
    private val policyProvider: ExtensionPolicyProvider,
    private val signatureChecker: SignatureChecker,
) {
    private val schemeRegex = Regex("^[a-z][a-z0-9+.-]{0,31}$")

    fun requireStorageSelf(extensionId: String) {
        requireCapability<ExtensionCapability.StorageSelf>(extensionId, ExtensionCapability.StorageSelf.TYPE)
    }

    fun requireNotificationsLocal(extensionId: String) {
        requireCapability<ExtensionCapability.NotificationsLocal>(
            extensionId,
            ExtensionCapability.NotificationsLocal.TYPE,
        )
    }

    fun requireContactsRead(extensionId: String) {
        requireCapability<ExtensionCapability.ContactsRead>(extensionId, ExtensionCapability.ContactsRead.TYPE)
    }

    fun requireCalendarRead(extensionId: String) {
        requireCapability<ExtensionCapability.CalendarRead>(extensionId, ExtensionCapability.CalendarRead.TYPE)
    }

    fun requireIntentOpen(
        extensionId: String,
        packageName: String,
        uri: String,
        action: String = "android.intent.action.VIEW",
    ) {
        val cap = requireCapability<ExtensionCapability.IntentOpen>(
            extensionId,
            ExtensionCapability.IntentOpen.TYPE,
        )
        if (action !in ExtensionConstants.ALLOWED_INTENT_ACTIONS) {
            throw SecurityException("Intent action '$action' is not allowed for '$extensionId'")
        }
        val validPackage = try {
            ShizukuValidator.validatePackageName(packageName)
        } catch (e: IllegalArgumentException) {
            throw SecurityException("Invalid intent target package '$packageName'", e)
        }
        if (validPackage !in cap.packages) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to open package '$validPackage'"
            )
        }
        val colonIndex = uri.indexOf(':')
        if (colonIndex <= 0) {
            throw SecurityException("Intent URI must contain an explicit scheme for '$extensionId'")
        }
        val scheme = uri.substring(0, colonIndex).lowercase()
        if (!schemeRegex.matches(scheme) || scheme in ExtensionConstants.FORBIDDEN_URI_SCHEMES) {
            throw SecurityException("Intent URI scheme '$scheme' is forbidden for '$extensionId'")
        }
        if (scheme !in cap.schemes) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to open URI scheme '$scheme'"
            )
        }
    }

    fun requireTermuxRun(
        extensionId: String,
        scriptName: String,
        background: Boolean,
    ): String {
        val cap = requireCapability<ExtensionCapability.TermuxRun>(
            extensionId,
            ExtensionCapability.TermuxRun.TYPE,
        )
        val validScript = try {
            TermuxScriptValidator.requireAllowedScript(scriptName, cap.scripts.toSet())
        } catch (e: IllegalArgumentException) {
            throw SecurityException("Invalid Termux script '$scriptName': ${e.message}", e)
        }
        if (background && !cap.allowBackground) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to run Termux script '$validScript' in background"
            )
        }
        return validScript
    }

    fun requireShizukuActivity(
        extensionId: String,
        component: String,
    ): Pair<String, String> {
        val cap = requireCapability<ExtensionCapability.ShizukuActivity>(
            extensionId,
            ExtensionCapability.ShizukuActivity.TYPE,
        )
        return try {
            val (pkg, cls) = ShizukuValidator.parseAndNormalizeComponent(component)
            ShizukuValidator.requireAllowedComponent(pkg, cls, cap.components.toSet())
        } catch (e: IllegalArgumentException) {
            throw SecurityException("Invalid Shizuku component '$component': ${e.message}", e)
        }
    }

    fun requireShizukuPackageControl(
        extensionId: String,
        action: ShizukuPackageAction,
        packageName: String,
    ): String {
        val cap = requireCapability<ExtensionCapability.ShizukuPackageControl>(
            extensionId,
            ExtensionCapability.ShizukuPackageControl.TYPE,
        )
        if (action !in cap.actions) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to perform Shizuku action '${action.name.lowercase()}'"
            )
        }
        return try {
            ShizukuValidator.requireAllowedPackage(packageName, cap.packages.toSet())
        } catch (e: IllegalArgumentException) {
            throw SecurityException("Invalid package name '$packageName': ${e.message}", e)
        }
    }

    fun requireAppProviderRead(
        extensionId: String,
        authority: String,
    ): String {
        val cap = requireCapability<ExtensionCapability.AppProviderRead>(
            extensionId,
            ExtensionCapability.AppProviderRead.TYPE,
        )
        if (authority !in cap.authorities) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to read provider authority '$authority'"
            )
        }
        return verifyProviderSignatureMatch(extensionId, authority)
    }

    fun requireAppProviderAction(
        extensionId: String,
        authority: String,
    ): String {
        val cap = requireCapability<ExtensionCapability.AppProviderAction>(
            extensionId,
            ExtensionCapability.AppProviderAction.TYPE,
        )
        if (authority !in cap.authorities) {
            throw SecurityException(
                "Extension '$extensionId' is not allowed to invoke actions on provider authority '$authority'"
            )
        }
        return verifyProviderSignatureMatch(extensionId, authority)
    }

    private fun verifyProviderSignatureMatch(extensionId: String, authority: String): String {
        val providerPackage = signatureChecker.resolveProviderPackage(authority)
            ?: throw SecurityException(
                "ContentProvider authority '$authority' could not be resolved for '$extensionId'"
            )
        if (!signatureChecker.hasSignatureMatch(providerPackage)) {
            throw SecurityException(
                "Provider '$authority' ($providerPackage) failed mandatory SIGNATURE_MATCH check"
            )
        }
        return providerPackage
    }

    private inline fun <reified T : ExtensionCapability> requireCapability(
        extensionId: String,
        capabilityType: String,
    ): T {
        val policy = policyProvider.getActivePolicy(extensionId)
            ?: throw SecurityException("Extension '$extensionId' is not installed")
        if (policy.needsReapproval) {
            throw SecurityException(
                "Extension '$extensionId' requires re-approval before executing"
            )
        }
        if (!policy.enabled) {
            throw SecurityException("Extension '$extensionId' is disabled")
        }
        return policy.manifest.capabilities.firstOrNull { it is T } as? T
            ?: throw SecurityException(
                "Extension '$extensionId' does not have approved capability '$capabilityType'"
            )
    }
}
