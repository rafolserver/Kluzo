package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.model.AuditMode
import de.mm20.launcher2.extensions.model.ExtensionIntegrityException
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExtensionIntegrityAndRegistryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val parser = KpackParser()

    private val dummySignatures = object : SignatureChecker {
        override fun resolveProviderPackage(authority: String): String? = null
        override fun hasSignatureMatch(targetPackage: String): Boolean = false
    }

    @Test
    fun `tampering single byte disables extension and requires reapproval`() {
        val registry = ExtensionRegistry(tempFolder.newFolder("exts"))
        val parsed = parser.parse(
            ByteArrayInputStream(
                buildKpack(
                    manifestJson = manifestV1(),
                    mainJs = "export function render(s, ctx) { return { type: 'text', value: 'hi' }; }",
                )
            )
        )
        registry.installApproved(parsed)

        val mainFile = File(registry.packageDir("com.rafol.kluzo.test"), "main.js")
        mainFile.writeText("export function render(s, ctx) { return { type: 'text', value: 'HI' }; }")

        try {
            registry.verifyAndLoadCode("com.rafol.kluzo.test")
            fail("Expected ExtensionIntegrityException")
        } catch (_: ExtensionIntegrityException) {
            // Expected
        }

        val record = registry.getRecord("com.rafol.kluzo.test")!!
        assertFalse(record.enabled)
        assertTrue(record.needsReapproval)
        assertNotNull(record.lastIntegrityError)

        // Enabling while needsReapproval must fail closed.
        try {
            registry.setEnabled("com.rafol.kluzo.test", true)
            fail("Expected ExtensionIntegrityException")
        } catch (_: ExtensionIntegrityException) {
            // Expected
        }

        // Re-approval flow inspects disk, computes new hash, and unlocks only after explicit approval.
        val reapproval = registry.prepareReapprovalAudit("com.rafol.kluzo.test")
        assertEquals(AuditMode.REAPPROVAL, reapproval.report.mode)
        assertTrue(reapproval.report.sha256 != parsed.sha256)

        val reapproved = registry.approveReapproval("com.rafol.kluzo.test", reapproval.report.sha256)
        assertTrue(reapproved.enabled)
        assertFalse(reapproved.needsReapproval)
        assertEquals(reapproval.report.sha256, reapproved.approvedSha256)
    }

    @Test
    fun `extra unexpected file inside pkg directory fails integrity check`() {
        val registry = ExtensionRegistry(tempFolder.newFolder("exts2"))
        val parsed = parser.parse(
            ByteArrayInputStream(
                buildKpack(manifestV1(), "export function render() { return null; }")
            )
        )
        registry.installApproved(parsed)

        File(registry.packageDir("com.rafol.kluzo.test"), "sneaky.js").writeText("evil()")

        try {
            registry.verifyAndLoadCode("com.rafol.kluzo.test")
            fail("Expected ExtensionIntegrityException")
        } catch (_: ExtensionIntegrityException) {
            // Expected
        }
    }

    @Test
    fun `update computes capability diff and preserves private state json`() {
        val registry = ExtensionRegistry(tempFolder.newFolder("exts3"))
        val gate = CapabilityGate(registry, dummySignatures)
        val storage = ExtensionPrivateStorage(registry, gate)

        val v1 = parser.parse(
            ByteArrayInputStream(
                buildKpack(manifestV1(), "export function render() { return { v: 1 }; }")
            )
        )
        registry.installApproved(v1)
        storage.set("com.rafol.kluzo.test", "counter", JsonPrimitive(42))

        val v2Manifest = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.test",
              "name": "Test Ext",
              "version": "1.1.0",
              "capabilities": [
                { "type": "storage:self", "reason": "Guardar contador diário." },
                { "type": "contacts:read", "reason": "Procurar contatos locais." }
              ]
            }
        """.trimIndent()
        val v2 = parser.parse(
            ByteArrayInputStream(
                buildKpack(v2Manifest, "export function render() { return { v: 2 }; }")
            )
        )

        val session = registry.buildAuditSession(v2)
        assertEquals(AuditMode.UPDATE, session.report.mode)
        assertEquals("1.0.0", session.report.previousVersion)
        assertEquals(1, session.report.capabilityDiff?.added?.size)
        assertEquals("contacts:read", session.report.capabilityDiff?.added?.first()?.type)
        assertEquals(1, session.report.capabilityDiff?.unchanged?.size)

        registry.installApproved(v2)
        assertEquals(JsonPrimitive(42), storage.get("com.rafol.kluzo.test", "counter"))
        assertEquals(v2.sha256, registry.verifyAndLoadCode("com.rafol.kluzo.test").record.approvedSha256)
    }

    @Test
    fun `private storage enforces 5MB limit`() {
        val registry = ExtensionRegistry(tempFolder.newFolder("exts4"))
        val gate = CapabilityGate(registry, dummySignatures)
        val storage = ExtensionPrivateStorage(registry, gate)
        val parsed = parser.parse(
            ByteArrayInputStream(buildKpack(manifestV1(), "export function render() { return null; }"))
        )
        registry.installApproved(parsed)

        val oversized = "x".repeat(ExtensionConstants.MAX_STATE_BYTES + 100)
        try {
            storage.set("com.rafol.kluzo.test", "blob", JsonPrimitive(oversized))
            fail("Expected IllegalStateException for state > 5 MB")
        } catch (_: IllegalStateException) {
            // Expected
        }
    }

    @Test
    fun `remove deletes extension directory and record`() {
        val registry = ExtensionRegistry(tempFolder.newFolder("exts5"))
        val parsed = parser.parse(
            ByteArrayInputStream(buildKpack(manifestV1(), "export function render() { return null; }"))
        )
        registry.installApproved(parsed)
        val dir = registry.extensionDir("com.rafol.kluzo.test")
        assertTrue(dir.exists())

        assertTrue(registry.remove("com.rafol.kluzo.test"))
        assertFalse(dir.exists())
        assertEquals(0, registry.extensions.value.size)
        assertEquals(
            "abcdef012345…012345abcdef",
            ExtensionIntegrity.formatShortSha256("abcdef012345" + "9".repeat(40) + "012345abcdef"),
        )
    }

    private fun manifestV1(): String = """
        {
          "schemaVersion": 1,
          "engineApiVersion": 1,
          "id": "com.rafol.kluzo.test",
          "name": "Test Ext",
          "version": "1.0.0",
          "capabilities": [
            { "type": "storage:self", "reason": "Guardar contador diário." }
          ]
        }
    """.trimIndent()

    private fun buildKpack(manifestJson: String, mainJs: String): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("main.js"))
            zip.write(mainJs.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return baos.toByteArray()
    }
}
