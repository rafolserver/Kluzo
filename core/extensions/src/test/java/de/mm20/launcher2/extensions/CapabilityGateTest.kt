package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.ExtensionManifest
import de.mm20.launcher2.extensions.security.ApprovedExtensionPolicy
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.ExtensionPolicyProvider
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CapabilityGateTest {

    private fun gateWith(
        policy: ApprovedExtensionPolicy?,
        providers: Map<String, Pair<String, Boolean>> = emptyMap(),
    ): CapabilityGate {
        val provider = object : ExtensionPolicyProvider {
            override fun getActivePolicy(extensionId: String): ApprovedExtensionPolicy? =
                policy?.takeIf { it.extensionId == extensionId }
        }
        val sig = object : SignatureChecker {
            override fun resolveProviderPackage(authority: String): String? =
                providers[authority]?.first

            override fun hasSignatureMatch(targetPackage: String): Boolean =
                providers.values.firstOrNull { it.first == targetPackage }?.second ?: false
        }
        return CapabilityGate(provider, sig)
    }

    private fun manifestWith(vararg caps: ExtensionCapability) = ExtensionManifest(
        schemaVersion = 1,
        engineApiVersion = 1,
        id = "com.rafol.kluzo.captest",
        name = "Cap Test",
        version = "1.0.0",
        capabilities = caps.toList(),
    )

    private fun expectDenied(label: String, block: () -> Unit) {
        try {
            block()
            fail("Expected SecurityException for: $label")
        } catch (_: SecurityException) {
            // Expected fail-closed behavior
        }
    }

    @Test
    fun `denies all 10 capabilities when none are declared`() {
        val gate = gateWith(
            ApprovedExtensionPolicy("com.rafol.kluzo.captest", true, false, manifestWith())
        )
        expectDenied("storage:self") { gate.requireStorageSelf("com.rafol.kluzo.captest") }
        expectDenied("notifications:local") { gate.requireNotificationsLocal("com.rafol.kluzo.captest") }
        expectDenied("contacts:read") { gate.requireContactsRead("com.rafol.kluzo.captest") }
        expectDenied("calendar:read") { gate.requireCalendarRead("com.rafol.kluzo.captest") }
        expectDenied("intent:open") { gate.requireIntentOpen("com.rafol.kluzo.captest", "com.whatsapp", "whatsapp://send") }
        expectDenied("termux:run") { gate.requireTermuxRun("com.rafol.kluzo.captest", "ok.sh", false) }
        expectDenied("shizuku:activity") { gate.requireShizukuActivity("com.rafol.kluzo.captest", "com.a.b/.Main") }
        expectDenied("shizuku:package_control") {
            gate.requireShizukuPackageControl("com.rafol.kluzo.captest", ShizukuPackageAction.SUSPEND, "com.a.b")
        }
        expectDenied("app_provider:read") { gate.requireAppProviderRead("com.rafol.kluzo.captest", "com.rafol.notes") }
        expectDenied("app_provider:action") { gate.requireAppProviderAction("com.rafol.kluzo.captest", "com.rafol.notes") }
    }

    @Test
    fun `denies when extension is disabled or needs reapproval`() {
        val manifest = manifestWith(ExtensionCapability.StorageSelf("Persist state"))
        val disabledGate = gateWith(ApprovedExtensionPolicy("com.rafol.kluzo.captest", false, false, manifest))
        val reapprovalGate = gateWith(ApprovedExtensionPolicy("com.rafol.kluzo.captest", true, true, manifest))
        val missingGate = gateWith(null)

        expectDenied("disabled") { disabledGate.requireStorageSelf("com.rafol.kluzo.captest") }
        expectDenied("needsReapproval") { reapprovalGate.requireStorageSelf("com.rafol.kluzo.captest") }
        expectDenied("missing") { missingGate.requireStorageSelf("com.rafol.kluzo.captest") }
    }

    @Test
    fun `enforces allowlists for intent termux and shizuku`() {
        val manifest = manifestWith(
            ExtensionCapability.IntentOpen(
                packages = listOf("com.whatsapp"),
                schemes = listOf("whatsapp", "https"),
                reason = "Abrir conversa no WhatsApp.",
            ),
            ExtensionCapability.TermuxRun(
                scripts = listOf("sync.sh"),
                allowBackground = false,
                reason = "Executar script de sincronia.",
            ),
            ExtensionCapability.ShizukuActivity(
                components = listOf("com.example.tool/com.example.tool.SecretActivity"),
                reason = "Abrir atividade oculta.",
            ),
            ExtensionCapability.ShizukuPackageControl(
                actions = listOf(ShizukuPackageAction.SUSPEND),
                packages = listOf("com.example.distraction"),
                reason = "Suspender app em foco.",
            ),
        )
        val gate = gateWith(ApprovedExtensionPolicy("com.rafol.kluzo.captest", true, false, manifest))

        // Allowed
        gate.requireIntentOpen("com.rafol.kluzo.captest", "com.whatsapp", "whatsapp://send?phone=5511999999999")
        assertEquals("sync.sh", gate.requireTermuxRun("com.rafol.kluzo.captest", "sync.sh", background = false))
        assertEquals(
            "com.example.tool" to "com.example.tool.SecretActivity",
            gate.requireShizukuActivity("com.rafol.kluzo.captest", "com.example.tool/.SecretActivity"),
        )
        assertEquals(
            "com.example.distraction",
            gate.requireShizukuPackageControl("com.rafol.kluzo.captest", ShizukuPackageAction.SUSPEND, "com.example.distraction"),
        )

        // Denied
        expectDenied("wrong intent package") {
            gate.requireIntentOpen("com.rafol.kluzo.captest", "com.evil.app", "https://example.com")
        }
        expectDenied("wrong intent scheme") {
            gate.requireIntentOpen("com.rafol.kluzo.captest", "com.whatsapp", "tel:12345")
        }
        expectDenied("forbidden intent action") {
            gate.requireIntentOpen("com.rafol.kluzo.captest", "com.whatsapp", "https://example.com", "android.intent.action.DELETE")
        }
        expectDenied("termux background denied") {
            gate.requireTermuxRun("com.rafol.kluzo.captest", "sync.sh", background = true)
        }
        expectDenied("termux unlisted script") {
            gate.requireTermuxRun("com.rafol.kluzo.captest", "other.sh", background = false)
        }
        expectDenied("shizuku unlisted component") {
            gate.requireShizukuActivity("com.rafol.kluzo.captest", "com.example.tool/.Other")
        }
        expectDenied("shizuku disallowed action") {
            gate.requireShizukuPackageControl("com.rafol.kluzo.captest", ShizukuPackageAction.FORCE_STOP, "com.example.distraction")
        }
        expectDenied("shizuku unlisted package") {
            gate.requireShizukuPackageControl("com.rafol.kluzo.captest", ShizukuPackageAction.SUSPEND, "com.other.app")
        }
    }

    @Test
    fun `app provider read and action enforce SIGNATURE_MATCH`() {
        val manifest = manifestWith(
            ExtensionCapability.AppProviderRead(listOf("com.rafol.own", "com.evil.spoof"), "Ler dados próprios."),
            ExtensionCapability.AppProviderAction(listOf("com.rafol.own", "com.evil.spoof"), "Executar ações próprias."),
        )
        val gate = gateWith(
            policy = ApprovedExtensionPolicy("com.rafol.kluzo.captest", true, false, manifest),
            providers = mapOf(
                "com.rafol.own" to ("com.rafol.notes" to true),
                "com.evil.spoof" to ("com.evil.notes" to false),
            ),
        )

        assertEquals("com.rafol.notes", gate.requireAppProviderRead("com.rafol.kluzo.captest", "com.rafol.own"))
        assertEquals("com.rafol.notes", gate.requireAppProviderAction("com.rafol.kluzo.captest", "com.rafol.own"))

        expectDenied("read signature mismatch") {
            gate.requireAppProviderRead("com.rafol.kluzo.captest", "com.evil.spoof")
        }
        expectDenied("action signature mismatch") {
            gate.requireAppProviderAction("com.rafol.kluzo.captest", "com.evil.spoof")
        }
        expectDenied("read unknown provider") {
            gate.requireAppProviderRead("com.rafol.kluzo.captest", "com.unlisted.provider")
        }
        expectDenied("action unresolvable provider") {
            gate.requireAppProviderAction("com.rafol.kluzo.captest", "com.missing.provider")
        }
    }
}
