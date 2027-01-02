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
import de.mm20.launcher2.services.termux.TermuxBridge
import de.mm20.launcher2.services.termux.TermuxCommandResult
import de.mm20.launcher2.services.termux.TermuxDispatchResult
import de.mm20.launcher2.services.termux.TermuxExecutionEvent
import de.mm20.launcher2.services.termux.TermuxScriptRequest
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TermuxResultRouterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val noSigChecker = object : SignatureChecker {
        override fun resolveProviderPackage(authority: String): String? = null
        override fun hasSignatureMatch(targetPackage: String): Boolean = false
    }

    private class FakeTermuxBridge : TermuxBridge {
        private val _results = MutableSharedFlow<TermuxExecutionEvent>(extraBufferCapacity = 8)
        override val results: SharedFlow<TermuxExecutionEvent> = _results.asSharedFlow()
        override fun isTermuxInstalled(): Boolean = true
        override fun hasRunCommandPermission(): Boolean = true
        override fun enqueueScript(
            request: TermuxScriptRequest,
            allowedScripts: Set<String>,
            allowBackground: Boolean,
            onComplete: ((TermuxCommandResult) -> Unit)?,
        ): TermuxDispatchResult = TermuxDispatchResult.Dispatched(request.requestId, "/mock/${request.scriptName}")

        override suspend fun executeScript(
            request: TermuxScriptRequest,
            allowedScripts: Set<String>,
            allowBackground: Boolean,
        ): Pair<TermuxDispatchResult, TermuxCommandResult?> =
            TermuxDispatchResult.Dispatched(request.requestId, "/mock/${request.scriptName}") to null
    }

    @Test
    fun deliversTermuxResultToQuickJsOnTermuxResultAndPersistsState() = runTest {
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
            termuxBridge = FakeTermuxBridge(),
        )

        val manifestJson = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.termux_router",
              "name": "Termux Router Test",
              "version": "1.0.0",
              "capabilities": [
                { "type": "storage:self", "reason": "Guardar saida retornada do script Termux." }
              ]
            }
        """.trimIndent()
        val mainJs = """
            export function onTermuxResult(requestId, result, state, ctx) {
              const next = {
                lastRequestId: requestId,
                lastStdout: result.stdout,
                lastExitCode: result.exitCode,
              };
              ctx.storage.set("state", next);
              return next;
            }
        """.trimIndent()
        val files = mapOf(
            "manifest.json" to manifestJson.toByteArray(Charsets.UTF_8),
            "main.js" to mainJs.toByteArray(Charsets.UTF_8),
        )
        registry.installApproved(
            ParsedKpack(
                manifest = ManifestValidator.parseAndValidate(manifestJson),
                mainJs = mainJs,
                files = files,
                sha256 = ExtensionIntegrity.computeSha256(files),
                totalUncompressedBytes = files.values.sumOf { it.size.toLong() },
            )
        )

        try {
            val outcome = coordinator.handleTermuxResult(
                TermuxExecutionEvent(
                    extensionId = "com.rafol.kluzo.termux_router",
                    requestId = "req-42",
                    scriptName = "status.sh",
                    result = TermuxCommandResult(
                        exitCode = 0,
                        stdout = "ok-from-termux",
                        stderr = "",
                        errCode = 0,
                        errmsg = "",
                    ),
                )
            )
            assertTrue(outcome is ExtensionExecutionResult.Success)
            val saved = coordinator.loadState("com.rafol.kluzo.termux_router")
            assertEquals("req-42", saved["lastRequestId"]?.jsonPrimitive?.content)
            assertEquals("ok-from-termux", saved["lastStdout"]?.jsonPrimitive?.content)
            assertEquals(0, saved["lastExitCode"]?.jsonPrimitive?.int)
        } finally {
            sandbox.closeAll()
        }
    }
}
