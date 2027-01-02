package de.mm20.launcher2.extensions.runtime

import com.dokar.quickjs.ModuleContent
import com.dokar.quickjs.ModuleImportType
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.QuickJsException
import com.dokar.quickjs.QuickJsInterruptedException
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.evaluate
import com.dokar.quickjs.moduleLoader
import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.ExtensionIntegrityException
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.services.shizuku.ShizukuClient
import de.mm20.launcher2.services.shizuku.ShizukuOperationResult
import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import de.mm20.launcher2.services.termux.TermuxBridge
import de.mm20.launcher2.services.termux.TermuxDispatchResult
import de.mm20.launcher2.services.termux.TermuxScriptRequest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.Clock
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

data class SandboxConfig(
    val executionTimeoutMs: Long = ExtensionConstants.DEFAULT_EXECUTION_TIMEOUT_MS,
    val heapLimitBytes: Long = ExtensionConstants.DEFAULT_HEAP_LIMIT_BYTES,
    val maxStackSizeBytes: Long = ExtensionConstants.DEFAULT_MAX_STACK_SIZE_BYTES,
    val idleTimeoutMs: Long = ExtensionConstants.DEFAULT_IDLE_TIMEOUT_MS,
)

sealed class ExtensionExecutionResult {
    data class Success(val value: JsonElement) : ExtensionExecutionResult()
    data class Timeout(val timeoutMs: Long) : ExtensionExecutionResult()
    data class OutOfMemory(val heapLimitBytes: Long) : ExtensionExecutionResult()
    data class SecurityDenied(val message: String) : ExtensionExecutionResult()
    data class IntegrityFailed(val error: ExtensionIntegrityException) : ExtensionExecutionResult()
    data class ScriptError(
        val message: String,
        val fileName: String? = null,
        val lineNumber: Int? = null,
    ) : ExtensionExecutionResult()
}

class ExtensionSandboxEngine(
    private val registry: ExtensionRegistry,
    private val capabilityGate: CapabilityGate,
    private val privateStorage: ExtensionPrivateStorage,
    private val settingsStore: ExtensionSettingsStore,
    private val bridges: ExtensionBridgeBundle = ExtensionBridgeBundle(),
    private val termuxBridge: TermuxBridge? = null,
    private val shizukuClient: ShizukuClient? = null,
    private val config: SandboxConfig = SandboxConfig(),
    private val clock: Clock = Clock.systemUTC(),
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val json = Json { ignoreUnknownKeys = false }
    private val runtimes = ConcurrentHashMap<String, ManagedRuntime>()

    init {
        registry.onExtensionInvalidated = { extensionId ->
            evictContextNonBlocking(extensionId)
        }
    }

    val activeContextCount: Int
        get() = runtimes.size

    fun hasActiveContext(extensionId: String): Boolean =
        runtimes.containsKey(extensionId)

    suspend fun render(
        extensionId: String,
        state: JsonObject = JsonObject(emptyMap()),
    ): ExtensionExecutionResult = invokeExport(extensionId, "render", listOf(state))

    suspend fun onEvent(
        extensionId: String,
        event: String,
        payload: JsonElement = JsonObject(emptyMap()),
        state: JsonObject = JsonObject(emptyMap()),
    ): ExtensionExecutionResult =
        invokeExport(extensionId, "onEvent", listOf(JsonPrimitive(event), payload, state))

    suspend fun onQuery(
        extensionId: String,
        query: String,
        match: List<String>,
        state: JsonObject = JsonObject(emptyMap()),
    ): ExtensionExecutionResult = invokeExport(
        extensionId,
        "onQuery",
        listOf(
            JsonPrimitive(query),
            JsonArray(match.map(::JsonPrimitive)),
            state,
        ),
    )

    suspend fun onCommandAction(
        extensionId: String,
        event: String,
        payload: JsonElement = JsonObject(emptyMap()),
        state: JsonObject = JsonObject(emptyMap()),
    ): ExtensionExecutionResult =
        invokeExport(extensionId, "onCommandAction", listOf(JsonPrimitive(event), payload, state))

    suspend fun onTermuxResult(
        extensionId: String,
        requestId: String,
        result: JsonObject,
        state: JsonObject = JsonObject(emptyMap()),
    ): ExtensionExecutionResult = invokeExport(
        extensionId,
        "onTermuxResult",
        listOf(JsonPrimitive(requestId), result, state),
    )

    suspend fun recycleIdleContexts(): Int {
        val now = clock.millis()
        var recycled = 0
        for ((extensionId, runtime) in runtimes.entries.toList()) {
            if (!runtime.mutex.tryLock()) continue
            try {
                val idleFor = now - runtime.lastUsedAtMs
                if (idleFor >= config.idleTimeoutMs && runtimes.remove(extensionId, runtime)) {
                    runtime.closeQuietly()
                    recycled++
                }
            } finally {
                runtime.mutex.unlock()
            }
        }
        return recycled
    }

    suspend fun evictContext(extensionId: String) {
        val runtime = runtimes.remove(extensionId) ?: return
        runtime.mutex.withLock {
            runtime.closeQuietly()
        }
    }

    suspend fun closeAll() {
        val snapshot = runtimes.values.toList()
        runtimes.clear()
        for (runtime in snapshot) {
            runtime.mutex.withLock {
                runtime.closeQuietly()
            }
        }
    }

    private fun evictContextNonBlocking(extensionId: String) {
        val runtime = runtimes.remove(extensionId) ?: return
        runtime.closeQuietly()
    }

    private suspend fun invokeExport(
        extensionId: String,
        functionName: String,
        args: List<JsonElement>,
    ): ExtensionExecutionResult = withContext(dispatcher) {
        val runtime = try {
            getOrCreateRuntime(extensionId)
        } catch (e: ExtensionIntegrityException) {
            return@withContext ExtensionExecutionResult.IntegrityFailed(e)
        } catch (e: SecurityException) {
            return@withContext ExtensionExecutionResult.SecurityDenied(e.message ?: "Access denied")
        } catch (e: QuickJsInterruptedException) {
            return@withContext ExtensionExecutionResult.Timeout(config.executionTimeoutMs)
        } catch (e: QuickJsException) {
            if (isOutOfMemoryError(e)) {
                return@withContext ExtensionExecutionResult.OutOfMemory(effectiveHeapLimit())
            }
            return@withContext ExtensionExecutionResult.ScriptError(
                message = e.message ?: "Failed to load extension",
                fileName = e.fileName,
                lineNumber = e.lineNumber,
            )
        }

        val payloadJson = JsonObject(
            mapOf(
                "fn" to JsonPrimitive(functionName),
                "args" to JsonArray(args),
            )
        ).toString()

        runtime.mutex.withLock {
            if (runtime.quickJs.isClosed) {
                runtimes.remove(extensionId, runtime)
                return@withContext ExtensionExecutionResult.ScriptError("Extension runtime was closed")
            }

            runtime.pendingSecurityError.set(null)
            runtime.pendingPayloadJson.set(payloadJson)
            runtime.lastUsedAtMs = clock.millis()

            try {
                val rawResult = withTimeout(config.executionTimeoutMs + 1_000L) {
                    runtime.quickJs.evaluate<String>(
                        code = "globalThis.__kluzo_dispatch()",
                        filename = "kluzo-dispatch.js",
                        asModule = false,
                    )
                }
                val parsed = if (rawResult.isBlank()) {
                    JsonNull
                } else {
                    json.parseToJsonElement(rawResult)
                }
                ExtensionExecutionResult.Success(parsed)
            } catch (_: QuickJsInterruptedException) {
                runtimes.remove(extensionId, runtime)
                runtime.closeQuietly()
                ExtensionExecutionResult.Timeout(config.executionTimeoutMs)
            } catch (_: TimeoutCancellationException) {
                runtime.quickJs.interruptEvaluation()
                runtimes.remove(extensionId, runtime)
                runtime.closeQuietly()
                ExtensionExecutionResult.Timeout(config.executionTimeoutMs)
            } catch (e: SecurityException) {
                ExtensionExecutionResult.SecurityDenied(e.message ?: "Security policy denied call")
            } catch (e: QuickJsException) {
                val securityMessage = runtime.pendingSecurityError.get()
                when {
                    isOutOfMemoryError(e) -> {
                        runtimes.remove(extensionId, runtime)
                        runtime.closeQuietly()
                        ExtensionExecutionResult.OutOfMemory(effectiveHeapLimit())
                    }

                    securityMessage != null -> {
                        ExtensionExecutionResult.SecurityDenied(securityMessage)
                    }

                    else -> {
                        ExtensionExecutionResult.ScriptError(
                            message = e.message ?: "JavaScript execution error",
                            fileName = e.fileName,
                            lineNumber = e.lineNumber,
                        )
                    }
                }
            } catch (e: Exception) {
                val securityMessage = runtime.pendingSecurityError.get()
                if (securityMessage != null) {
                    ExtensionExecutionResult.SecurityDenied(securityMessage)
                } else {
                    ExtensionExecutionResult.ScriptError(e.message ?: "Unexpected extension error")
                }
            } finally {
                runtime.pendingPayloadJson.set("null")
                runtime.pendingSecurityError.set(null)
                runtime.lastUsedAtMs = clock.millis()
            }
        }
    }

    private suspend fun getOrCreateRuntime(extensionId: String): ManagedRuntime {
        // Always verify SHA-256 on disk before trusting or reusing cached runtime state.
        val verified = registry.verifyAndLoadCode(extensionId)
        val existing = runtimes[extensionId]
        if (existing != null &&
            !existing.quickJs.isClosed &&
            existing.approvedSha256 == verified.record.approvedSha256
        ) {
            return existing
        }
        if (existing != null) {
            runtimes.remove(extensionId, existing)
            existing.closeQuietly()
        }

        val moduleLoader = moduleLoader {
            load { name, type ->
                if (type == ModuleImportType.Js && name == ExtensionConstants.MAIN_MODULE_NAME) {
                    ModuleContent.Source(verified.mainJs)
                } else {
                    null
                }
            }
        }

        val quickJs = QuickJs.create(
            jobDispatcher = dispatcher,
            moduleLoader = moduleLoader,
        )

        val runtime = ManagedRuntime(
            extensionId = extensionId,
            approvedSha256 = verified.record.approvedSha256,
            quickJs = quickJs,
            lastUsedAtMs = clock.millis(),
        )

        val hostBindingName = "__kluzo_host_${generateRandomHex(16)}"
        val hostSecret = generateRandomHex(32)
        val secretClaimed = java.util.concurrent.atomic.AtomicBoolean(false)

        try {
            quickJs.memoryLimit = effectiveHeapLimit()
            quickJs.maxStackSize = config.maxStackSizeBytes
            quickJs.evaluationTimeoutMillis = config.executionTimeoutMs

            bindHostFunctions(
                quickJs = quickJs,
                runtime = runtime,
                manifest = verified.record.manifest,
                hostBindingName = hostBindingName,
                hostSecret = hostSecret,
                secretClaimed = secretClaimed,
            )

            // Claim the one-shot secret and lock host calls inside a closure before evaluating any extension code.
            quickJs.evaluate<Unit>(
                code = buildBootstrapCtxJs(hostBindingName),
                filename = "kluzo-bootstrap.js",
                asModule = false,
            )

            withTimeout(config.executionTimeoutMs + 1_000L) {
                quickJs.evaluate<Any?>(
                    code = LOAD_EXTENSION_MODULE_JS,
                    filename = "kluzo-loader.mjs",
                    asModule = true,
                )
            }
        } catch (e: Throwable) {
            runtime.closeQuietly()
            throw e
        }

        val raced = runtimes.putIfAbsent(extensionId, runtime)
        if (raced != null && !raced.quickJs.isClosed && raced.approvedSha256 == verified.record.approvedSha256) {
            runtime.closeQuietly()
            return raced
        }
        if (raced != null) {
            runtimes.replace(extensionId, raced, runtime)
            raced.closeQuietly()
        }
        return runtime
    }

    private fun bindHostFunctions(
        quickJs: QuickJs,
        runtime: ManagedRuntime,
        manifest: de.mm20.launcher2.extensions.model.ExtensionManifest,
        hostBindingName: String,
        hostSecret: String,
        secretClaimed: java.util.concurrent.atomic.AtomicBoolean,
    ) {
        val extId = runtime.extensionId
        val expectedSecretBytes = hostSecret.toByteArray(Charsets.US_ASCII)

        fun verifySecret(args: Array<Any?>) {
            val supplied = args.firstOrNull()?.toString() ?: ""
            val matches = java.security.MessageDigest.isEqual(
                expectedSecretBytes,
                supplied.toByteArray(Charsets.US_ASCII),
            )
            if (!matches) {
                val msg = "Direct access to host bridge is forbidden for '$extId'"
                runtime.pendingSecurityError.set(msg)
                throw SecurityException(msg)
            }
        }

        fun <T> guard(args: Array<Any?>, block: () -> T): T = try {
            verifySecret(args)
            block()
        } catch (e: SecurityException) {
            runtime.pendingSecurityError.set(e.message ?: "Capability denied for '$extId'")
            throw e
        }

        quickJs.define(hostBindingName) {
            function("takeHostSecret") {
                if (!secretClaimed.compareAndSet(false, true)) {
                    val msg = "Host bridge secret already claimed for '$extId'"
                    runtime.pendingSecurityError.set(msg)
                    throw SecurityException(msg)
                }
                hostSecret
            }
            function("takePayloadJson") { args ->
                verifySecret(args)
                runtime.pendingPayloadJson.get() ?: "null"
            }
            function("now") { args ->
                verifySecret(args)
                clock.instant().toString()
            }
            function("localDate") { args ->
                verifySecret(args)
                clock.instant().atZone(zoneIdProvider()).toLocalDate().toString()
            }
            function("timezoneOffsetMin") { args ->
                verifySecret(args)
                zoneIdProvider().rules.getOffset(clock.instant()).totalSeconds / 60
            }
            function("getSettingsJson") { args ->
                verifySecret(args)
                settingsStore.getMergedSettings(extId, manifest).toString()
            }
            function("toast") { args ->
                verifySecret(args)
                val raw = args.getOrNull(1)?.toString().orEmpty()
                bridges.toastSink.showToast(extId, sanitizeToastMessage(raw))
                true
            }
            function("storageGet") { args ->
                guard(args) {
                    val key = args.getOrNull(1)?.toString().orEmpty()
                    privateStorage.get(extId, key)?.toString() ?: "null"
                }
            }
            function("storageSet") { args ->
                guard(args) {
                    val key = args.getOrNull(1)?.toString().orEmpty()
                    val rawValue = args.getOrNull(2)?.toString() ?: "null"
                    val element = json.parseToJsonElement(rawValue)
                    privateStorage.set(extId, key, element)
                    true
                }
            }
            function("storageRemove") { args ->
                guard(args) {
                    val key = args.getOrNull(1)?.toString().orEmpty()
                    privateStorage.remove(extId, key)
                    true
                }
            }
            function("notificationsShow") { args ->
                guard(args) {
                    capabilityGate.requireNotificationsLocal(extId)
                    val options = parseJsonObjectArg(args.getOrNull(1))
                    bridges.notifications.show(extId, options)
                    true
                }
            }
            function("notificationsSchedule") { args ->
                guard(args) {
                    capabilityGate.requireNotificationsLocal(extId)
                    val options = parseJsonObjectArg(args.getOrNull(1))
                    bridges.notifications.schedule(extId, options)
                    true
                }
            }
            function("notificationsCancel") { args ->
                guard(args) {
                    capabilityGate.requireNotificationsLocal(extId)
                    val id = args.getOrNull(1)?.toString().orEmpty()
                    bridges.notifications.cancel(extId, id)
                    true
                }
            }
            function("contactsSearch") { args ->
                guard(args) {
                    capabilityGate.requireContactsRead(extId)
                    val query = args.getOrNull(1)?.toString().orEmpty()
                    val limit = (args.getOrNull(2) as? Number)?.toInt() ?: 10
                    bridges.contacts.search(query, limit).toString()
                }
            }
            function("contactsGetByLookupKey") { args ->
                guard(args) {
                    capabilityGate.requireContactsRead(extId)
                    val key = args.getOrNull(1)?.toString().orEmpty()
                    bridges.contacts.getByLookupKey(key)?.toString() ?: "null"
                }
            }
            function("calendarGetEvents") { args ->
                guard(args) {
                    capabilityGate.requireCalendarRead(extId)
                    val startMs = (args.getOrNull(1) as? Number)?.toLong() ?: 0L
                    val endMs = (args.getOrNull(2) as? Number)?.toLong() ?: 0L
                    bridges.calendar.getEvents(startMs, endMs).toString()
                }
            }
            function("intentOpen") { args ->
                guard(args) {
                    val spec = parseJsonObjectArg(args.getOrNull(1))
                    val pkg = spec["package"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val action = spec["action"]?.jsonPrimitive?.contentOrNull
                        ?: "android.intent.action.VIEW"
                    val uri = spec["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val extras = spec["extras"] as? JsonObject
                    capabilityGate.requireIntentOpen(extId, pkg, uri, action)
                    bridges.intent.open(pkg, action, uri, extras)
                    true
                }
            }
            function("termuxRun") { args ->
                guard(args) {
                    val spec = parseJsonObjectArg(args.getOrNull(1))
                    val script = spec["script"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val background = spec["background"]?.jsonPrimitive?.booleanOrNull ?: true
                    val validScript = capabilityGate.requireTermuxRun(extId, script, background)
                    val bridge = termuxBridge
                        ?: return@guard JsonObject(
                            mapOf(
                                "dispatched" to JsonPrimitive(false),
                                "reason" to JsonPrimitive("BRIDGE_UNAVAILABLE"),
                            )
                        ).toString()

                    val requestId = spec["requestId"]?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                        ?: "req-${clock.millis()}"
                    val scriptArgs = (spec["args"] as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?: emptyList()
                    val allowedScripts = manifest.capabilities
                        .filterIsInstance<de.mm20.launcher2.extensions.model.ExtensionCapability.TermuxRun>()
                        .first().scripts.toSet()
                    val allowBackground = manifest.capabilities
                        .filterIsInstance<de.mm20.launcher2.extensions.model.ExtensionCapability.TermuxRun>()
                        .first().allowBackground
                    val dispatch = bridge.enqueueScript(
                        request = TermuxScriptRequest(
                            extensionId = extId,
                            requestId = requestId,
                            scriptName = validScript,
                            arguments = scriptArgs,
                            background = background,
                            label = spec["label"]?.jsonPrimitive?.contentOrNull,
                            description = spec["description"]?.jsonPrimitive?.contentOrNull,
                        ),
                        allowedScripts = allowedScripts,
                        allowBackground = allowBackground,
                    )
                    when (dispatch) {
                        is TermuxDispatchResult.Dispatched -> JsonObject(
                            mapOf(
                                "dispatched" to JsonPrimitive(true),
                                "requestId" to JsonPrimitive(dispatch.requestId),
                                "scriptPath" to JsonPrimitive(dispatch.scriptPath),
                            )
                        ).toString()

                        is TermuxDispatchResult.Failure -> JsonObject(
                            mapOf(
                                "dispatched" to JsonPrimitive(false),
                                "reason" to JsonPrimitive(dispatch.reason.name),
                                "message" to JsonPrimitive(dispatch.message),
                            )
                        ).toString()
                    }
                }
            }
            function("shizukuStartActivity") { args ->
                guard(args) {
                    val spec = parseJsonObjectArg(args.getOrNull(1))
                    val component = spec["component"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val (pkg, cls) = capabilityGate.requireShizukuActivity(extId, component)
                    val client = shizukuClient
                        ?: return@guard shizukuUnavailableJson()
                    val allowed = manifest.capabilities
                        .filterIsInstance<de.mm20.launcher2.extensions.model.ExtensionCapability.ShizukuActivity>()
                        .first().components.toSet()
                    val result = runBlocking {
                        client.startHiddenActivity("$pkg/$cls", null, allowed)
                    }
                    shizukuResultJson(result)
                }
            }
            function("shizukuSetPackageSuspended") { args ->
                guard(args) {
                    val pkg = args.getOrNull(1)?.toString().orEmpty()
                    val suspended = (args.getOrNull(2) as? Boolean) ?: false
                    val action = if (suspended) {
                        ShizukuPackageAction.SUSPEND
                    } else {
                        ShizukuPackageAction.UNSUSPEND
                    }
                    val validPkg = capabilityGate.requireShizukuPackageControl(extId, action, pkg)
                    val client = shizukuClient
                        ?: return@guard shizukuUnavailableJson()
                    val cap = manifest.capabilities
                        .filterIsInstance<de.mm20.launcher2.extensions.model.ExtensionCapability.ShizukuPackageControl>()
                        .first()
                    val result = runBlocking {
                        client.setPackageSuspended(
                            packageName = validPkg,
                            suspended = suspended,
                            allowedPackages = cap.packages.toSet(),
                            allowedActions = cap.actions.toSet(),
                        )
                    }
                    shizukuResultJson(result)
                }
            }
            function("shizukuForceStopPackage") { args ->
                guard(args) {
                    val pkg = args.getOrNull(1)?.toString().orEmpty()
                    val validPkg = capabilityGate.requireShizukuPackageControl(
                        extId,
                        ShizukuPackageAction.FORCE_STOP,
                        pkg,
                    )
                    val client = shizukuClient
                        ?: return@guard shizukuUnavailableJson()
                    val cap = manifest.capabilities
                        .filterIsInstance<de.mm20.launcher2.extensions.model.ExtensionCapability.ShizukuPackageControl>()
                        .first()
                    val result = runBlocking {
                        client.forceStopPackage(
                            packageName = validPkg,
                            allowedPackages = cap.packages.toSet(),
                            allowedActions = cap.actions.toSet(),
                        )
                    }
                    shizukuResultJson(result)
                }
            }
            function("appProviderQuery") { args ->
                guard(args) {
                    val spec = parseJsonObjectArg(args.getOrNull(1))
                    val authority = spec["authority"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    capabilityGate.requireAppProviderRead(extId, authority)
                    val path = spec["path"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val projection = (spec["projection"] as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    val selection = spec["selection"]?.jsonPrimitive?.contentOrNull
                    val selectionArgs = (spec["selectionArgs"] as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    bridges.appProvider.query(authority, path, projection, selection, selectionArgs).toString()
                }
            }
            function("appProviderCall") { args ->
                guard(args) {
                    val spec = parseJsonObjectArg(args.getOrNull(1))
                    val authority = spec["authority"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    capabilityGate.requireAppProviderAction(extId, authority)
                    val method = spec["method"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val arg = spec["arg"]?.jsonPrimitive?.contentOrNull
                    val extras = spec["extras"] as? JsonObject
                    bridges.appProvider.call(authority, method, arg, extras)?.toString() ?: "null"
                }
            }
        }
    }

    private fun parseJsonObjectArg(raw: Any?): JsonObject {
        val text = raw?.toString() ?: return JsonObject(emptyMap())
        return (json.parseToJsonElement(text) as? JsonObject) ?: JsonObject(emptyMap())
    }

    private fun shizukuUnavailableJson(): String = JsonObject(
        mapOf(
            "ok" to JsonPrimitive(false),
            "reason" to JsonPrimitive("BRIDGE_UNAVAILABLE"),
        )
    ).toString()

    private fun shizukuResultJson(result: ShizukuOperationResult): String = when (result) {
        is ShizukuOperationResult.Success -> JsonObject(
            mapOf(
                "ok" to JsonPrimitive(true),
                "detail" to JsonPrimitive(result.detail),
            )
        ).toString()

        is ShizukuOperationResult.Failure -> JsonObject(
            mapOf(
                "ok" to JsonPrimitive(false),
                "reason" to JsonPrimitive(result.reason.name),
                "message" to JsonPrimitive(result.message),
            )
        ).toString()
    }

    private fun effectiveHeapLimit(): Long =
        config.heapLimitBytes.coerceIn(1024L * 1024L, ExtensionConstants.MAX_HEAP_LIMIT_BYTES)

    private fun isOutOfMemoryError(e: QuickJsException): Boolean {
        val msg = e.message?.lowercase().orEmpty()
        return msg.contains("out of memory") || msg.contains("cannot allocate")
    }

    private class ManagedRuntime(
        val extensionId: String,
        val approvedSha256: String,
        val quickJs: QuickJs,
        @Volatile var lastUsedAtMs: Long,
    ) {
        val mutex = Mutex()
        val pendingPayloadJson = AtomicReference("null")
        val pendingSecurityError = AtomicReference<String?>(null)

        fun closeQuietly() {
            try {
                if (!quickJs.isClosed) {
                    quickJs.close()
                }
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private val SECURE_RANDOM = java.security.SecureRandom()
        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        private fun generateRandomHex(numBytes: Int): String {
            val bytes = ByteArray(numBytes)
            SECURE_RANDOM.nextBytes(bytes)
            val chars = CharArray(numBytes * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                chars[i * 2] = HEX_CHARS[v ushr 4]
                chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(chars)
        }

        private fun buildBootstrapCtxJs(hostBindingName: String): String = """
            (() => {
              const host = globalThis["$hostBindingName"];
              const secret = host.takeHostSecret();

              const parseJson = (raw, fallback) => {
                if (typeof raw !== "string" || raw.length === 0) return fallback;
                return JSON.parse(raw);
              };

              const ctx = Object.freeze({
                now: () => host.now(secret),
                localDate: () => host.localDate(secret),
                get timezoneOffsetMin() { return host.timezoneOffsetMin(secret); },
                get settings() { return parseJson(host.getSettingsJson(secret), {}); },
                ui: Object.freeze({
                  toast: (message) => { host.toast(secret, String(message == null ? "" : message)); },
                }),
                storage: Object.freeze({
                  get: (key) => parseJson(host.storageGet(secret, String(key == null ? "" : key)), null),
                  set: (key, value) => { host.storageSet(secret, String(key == null ? "" : key), JSON.stringify(value === undefined ? null : value)); },
                  remove: (key) => { host.storageRemove(secret, String(key == null ? "" : key)); },
                }),
                notifications: Object.freeze({
                  show: (options) => { host.notificationsShow(secret, JSON.stringify(options || {})); },
                  schedule: (options) => { host.notificationsSchedule(secret, JSON.stringify(options || {})); },
                  cancel: (id) => { host.notificationsCancel(secret, String(id == null ? "" : id)); },
                }),
                contacts: Object.freeze({
                  search: (query, limit) => parseJson(host.contactsSearch(secret, String(query == null ? "" : query), limit == null ? 10 : Number(limit)), []),
                  getByLookupKey: (key) => parseJson(host.contactsGetByLookupKey(secret, String(key == null ? "" : key)), null),
                }),
                calendar: Object.freeze({
                  getEvents: (startMs, endMs) => parseJson(host.calendarGetEvents(secret, Number(startMs || 0), Number(endMs || 0)), []),
                }),
                intent: Object.freeze({
                  open: (spec) => { host.intentOpen(secret, JSON.stringify(spec || {})); },
                }),
                termux: Object.freeze({
                  run: (spec) => parseJson(host.termuxRun(secret, JSON.stringify(spec || {})), null),
                }),
                shizuku: Object.freeze({
                  startActivity: (spec) => parseJson(host.shizukuStartActivity(secret, JSON.stringify(spec || {})), null),
                  setPackageSuspended: (pkg, suspended) => parseJson(host.shizukuSetPackageSuspended(secret, String(pkg == null ? "" : pkg), Boolean(suspended)), null),
                  forceStopPackage: (pkg) => parseJson(host.shizukuForceStopPackage(secret, String(pkg == null ? "" : pkg)), null),
                }),
                appProvider: Object.freeze({
                  query: (spec) => parseJson(host.appProviderQuery(secret, JSON.stringify(spec || {})), []),
                  call: (spec) => parseJson(host.appProviderCall(secret, JSON.stringify(spec || {})), null),
                }),
              });

              Object.defineProperty(globalThis, "__kluzo_dispatch", {
                value: () => {
                  const req = parseJson(host.takePayloadJson(secret), null);
                  if (!req) return "null";
                  const exportsObj = globalThis.__kluzo_exports;
                  const fn = exportsObj && exportsObj[req.fn];
                  if (typeof fn !== "function") {
                    throw new Error("Extension does not export function '" + req.fn + "'");
                  }
                  const args = Array.isArray(req.args) ? req.args.slice() : [];
                  args.push(ctx);
                  const result = fn.apply(null, args);
                  return JSON.stringify(result === undefined ? null : result);
                },
                writable: false,
                configurable: false,
                enumerable: false,
              });
            })();
        """.trimIndent()

        private val LOAD_EXTENSION_MODULE_JS = """
            import * as __ext from "${ExtensionConstants.MAIN_MODULE_NAME}";
            globalThis.__kluzo_exports = Object.freeze({
              render: typeof __ext.render === "function" ? __ext.render : null,
              onEvent: typeof __ext.onEvent === "function" ? __ext.onEvent : null,
              onQuery: typeof __ext.onQuery === "function" ? __ext.onQuery : null,
              onCommandAction: typeof __ext.onCommandAction === "function" ? __ext.onCommandAction : null,
              onTermuxResult: typeof __ext.onTermuxResult === "function" ? __ext.onTermuxResult : null,
            });
        """.trimIndent()
    }
}
