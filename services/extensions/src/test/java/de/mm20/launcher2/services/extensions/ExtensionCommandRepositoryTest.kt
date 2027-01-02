package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.extensions.integrity.ExtensionIntegrity
import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.model.ParsedKpack
import de.mm20.launcher2.extensions.runtime.ExtensionExecutionResult
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.services.extensions.commands.ExtensionCommandRepositoryImpl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtensionCommandRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val noSigChecker = object : SignatureChecker {
        override fun resolveProviderPackage(authority: String): String? = null
        override fun hasSignatureMatch(targetPackage: String): Boolean = false
    }

    private fun installExtension(
        registry: ExtensionRegistry,
        manifestJson: String,
        mainJs: String,
    ) {
        val manifestBytes = manifestJson.toByteArray(Charsets.UTF_8)
        val jsBytes = mainJs.toByteArray(Charsets.UTF_8)
        val files = mapOf("manifest.json" to manifestBytes, "main.js" to jsBytes)
        val parsed = ParsedKpack(
            manifest = ManifestValidator.parseAndValidate(manifestJson),
            mainJs = mainJs,
            files = files,
            sha256 = ExtensionIntegrity.computeSha256(files),
            totalUncompressedBytes = (manifestBytes.size + jsBytes.size).toLong(),
        )
        registry.installApproved(parsed)
    }

    @Test
    fun matchesCommandRunsOnQueryAndUpdatesStateOnCommandAction() = runTest {
        val registry = ExtensionRegistry(tempFolder.newFolder("ext"))
        val gate = CapabilityGate(registry, noSigChecker)
        val storage = ExtensionPrivateStorage(registry, gate)
        val settings = ExtensionSettingsStore(registry)
        val sandbox = ExtensionSandboxEngine(registry, gate, storage, settings)
        val coordinator = ExtensionRuntimeCoordinator(
            registry = registry,
            sandbox = sandbox,
            storage = storage,
            settingsStore = settings,
        )
        val repo = ExtensionCommandRepositoryImpl(registry, coordinator, sandbox)

        val manifest = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.cmd_test",
              "name": "Água Teste",
              "version": "1.0.0",
              "capabilities": [
                { "type": "storage:self", "reason": "Salvar total de agua em teste unitario." }
              ],
              "commands": [
                { "id": "agua_add", "prefix": "agua", "pattern": "^agua\\s+(\\d{1,4})$", "description": "Somar ml" }
              ]
            }
        """.trimIndent()

        val js = """
            export function onQuery(query, match, state, ctx) {
              const ml = parseInt(match[1], 10);
              const total = state.total || 0;
              return [{
                id: "add-" + ml,
                title: "Registrar +" + ml + " ml",
                subtitle: "Atual: " + total + " ml",
                icon: "water_drop",
                action: { event: "add", payload: { ml } }
              }];
            }
            export function onCommandAction(event, payload, state, ctx) {
              if (event === "add") {
                const next = { total: (state.total || 0) + payload.ml };
                ctx.storage.set("state", next);
                return next;
              }
              return state;
            }
        """.trimIndent()

        installExtension(registry, manifest, js)

        try {
            val matches = repo.search("agua 300").first()
            assertEquals(1, matches.size)
            assertEquals("Registrar +300 ml", matches.first().title)
            assertEquals("Atual: 0 ml", matches.first().subtitle)

            val actionResult = repo.executeAction(matches.first())
            assertTrue(actionResult is ExtensionExecutionResult.Success)
            assertEquals(300, coordinator.loadState("com.rafol.kluzo.cmd_test")["total"]?.jsonPrimitive?.int)

            val secondMatches = repo.search("agua 200").first()
            assertEquals("Atual: 300 ml", secondMatches.first().subtitle)

            // Rejects > 512 chars
            val tooLong = repo.search("agua " + "1".repeat(510)).first()
            assertTrue(tooLong.isEmpty())

            // Ignores disabled extension
            registry.setEnabled("com.rafol.kluzo.cmd_test", false)
            assertTrue(repo.search("agua 300").first().isEmpty())
        } finally {
            sandbox.closeAll()
        }
    }
}
