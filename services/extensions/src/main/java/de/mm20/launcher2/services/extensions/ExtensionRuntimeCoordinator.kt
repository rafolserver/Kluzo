package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.ExtensionIntegrityException
import de.mm20.launcher2.extensions.runtime.ExtensionExecutionResult
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.extensions.ui.UiAction
import de.mm20.launcher2.extensions.ui.UiNode
import de.mm20.launcher2.extensions.ui.UiTreeValidationException
import de.mm20.launcher2.extensions.ui.UiTreeValidator
import de.mm20.launcher2.services.extensions.reminders.ReminderWorkBackend
import de.mm20.launcher2.services.extensions.reminders.WorkManagerReminderBackend
import de.mm20.launcher2.services.termux.TermuxBridge
import de.mm20.launcher2.services.termux.TermuxExecutionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

sealed interface WidgetRenderOutcome {
    data class Success(val root: UiNode) : WidgetRenderOutcome
    data class Missing(val extensionId: String) : WidgetRenderOutcome
    data class Disabled(val extensionId: String) : WidgetRenderOutcome
    data class NeedsReapproval(val extensionId: String, val message: String) : WidgetRenderOutcome
    data class Timeout(val timeoutMs: Long) : WidgetRenderOutcome
    data class OutOfMemory(val heapLimitBytes: Long) : WidgetRenderOutcome
    data class SecurityDenied(val message: String) : WidgetRenderOutcome
    data class InvalidUi(val message: String) : WidgetRenderOutcome
    data class ScriptError(val message: String) : WidgetRenderOutcome
}

class ExtensionRuntimeCoordinator(
    private val registry: ExtensionRegistry,
    private val sandbox: ExtensionSandboxEngine,
    private val storage: ExtensionPrivateStorage,
    private val settingsStore: ExtensionSettingsStore,
    private val termuxBridge: TermuxBridge? = null,
    private val reminderBackend: ReminderWorkBackend? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    private val inMemoryStates = ConcurrentHashMap<String, JsonObject>()
    private val stateUpdates = MutableSharedFlow<String>(extraBufferCapacity = 64)
    private val updateCounter = AtomicLong(0L)
    private val lastActiveIds = ConcurrentHashMap.newKeySet<String>()

    init {
        registry.extensions.value
            .filter { it.enabled && !it.needsReapproval }
            .forEach { lastActiveIds.add(it.id) }

        scope.launch {
            registry.extensions.collect { records ->
                val activeNow = records.filter { it.enabled && !it.needsReapproval }.map { it.id }.toSet()
                val installedNow = records.map { it.id }.toSet()
                for (removedOrDisabled in lastActiveIds.toList()) {
                    if (removedOrDisabled !in activeNow) {
                        inMemoryStates.remove(removedOrDisabled)
                        if (removedOrDisabled !in installedNow && reminderBackend is WorkManagerReminderBackend) {
                            reminderBackend.cancelAllForExtension(removedOrDisabled)
                        }
                    }
                }
                lastActiveIds.clear()
                lastActiveIds.addAll(activeNow)
            }
        }

        if (termuxBridge != null) {
            scope.launch {
                termuxBridge.results.collect { event ->
                    handleTermuxResult(event)
                }
            }
        }
    }

    fun observeUpdates(extensionId: String): Flow<Long> = merge(
        stateUpdates.filter { it == extensionId },
        settingsStore.changes.filter { it == extensionId },
        registry.extensions.map { extensionId },
    )
        .onStart { emit(extensionId) }
        .map { updateCounter.incrementAndGet() }

    fun loadState(extensionId: String): JsonObject {
        val record = registry.getRecord(extensionId) ?: return JsonObject(emptyMap())
        val hasStorage = record.manifest.capabilities.any { it is ExtensionCapability.StorageSelf }
        if (hasStorage && record.enabled && !record.needsReapproval) {
            return try {
                (storage.get(extensionId, STATE_KEY) as? JsonObject) ?: JsonObject(emptyMap())
            } catch (_: SecurityException) {
                JsonObject(emptyMap())
            }
        }
        return inMemoryStates[extensionId] ?: JsonObject(emptyMap())
    }

    private fun saveState(extensionId: String, state: JsonObject) {
        val record = registry.getRecord(extensionId) ?: return
        val hasStorage = record.manifest.capabilities.any { it is ExtensionCapability.StorageSelf }
        if (hasStorage && record.enabled && !record.needsReapproval) {
            try {
                storage.set(extensionId, STATE_KEY, state)
                return
            } catch (_: SecurityException) {
                // Fall through to in-memory cache if capability check denied.
            }
        }
        inMemoryStates[extensionId] = state
    }

    suspend fun renderWidget(extensionId: String): WidgetRenderOutcome {
        val record = registry.getRecord(extensionId) ?: return WidgetRenderOutcome.Missing(extensionId)
        if (record.needsReapproval) {
            return WidgetRenderOutcome.NeedsReapproval(
                extensionId = extensionId,
                message = record.lastIntegrityError ?: "Integrity verification failed",
            )
        }
        if (!record.enabled) {
            return WidgetRenderOutcome.Disabled(extensionId)
        }

        val state = loadState(extensionId)
        return when (val result = sandbox.render(extensionId, state)) {
            is ExtensionExecutionResult.Success -> {
                try {
                    WidgetRenderOutcome.Success(UiTreeValidator.parseAndValidate(result.value))
                } catch (e: UiTreeValidationException) {
                    WidgetRenderOutcome.InvalidUi(e.message ?: "Invalid UI tree")
                }
            }

            is ExtensionExecutionResult.Timeout -> WidgetRenderOutcome.Timeout(result.timeoutMs)
            is ExtensionExecutionResult.OutOfMemory -> WidgetRenderOutcome.OutOfMemory(result.heapLimitBytes)
            is ExtensionExecutionResult.SecurityDenied -> WidgetRenderOutcome.SecurityDenied(result.message)
            is ExtensionExecutionResult.IntegrityFailed -> WidgetRenderOutcome.NeedsReapproval(
                extensionId = extensionId,
                message = result.error.message ?: "Integrity verification failed",
            )
            is ExtensionExecutionResult.ScriptError -> WidgetRenderOutcome.ScriptError(result.message)
        }
    }

    suspend fun dispatchWidgetEvent(
        extensionId: String,
        action: UiAction,
    ): ExtensionExecutionResult {
        val currentState = loadState(extensionId)
        val result = sandbox.onEvent(
            extensionId = extensionId,
            event = action.event,
            payload = action.payload,
            state = currentState,
        )
        persistIfStateObject(extensionId, result)
        stateUpdates.tryEmit(extensionId)
        return result
    }

    suspend fun dispatchCommandAction(
        extensionId: String,
        event: String,
        payload: JsonElement,
    ): ExtensionExecutionResult {
        val currentState = loadState(extensionId)
        val result = sandbox.onCommandAction(
            extensionId = extensionId,
            event = event,
            payload = payload,
            state = currentState,
        )
        persistIfStateObject(extensionId, result)
        stateUpdates.tryEmit(extensionId)
        return result
    }

    suspend fun handleTermuxResult(event: TermuxExecutionEvent): ExtensionExecutionResult? {
        val record = registry.getRecord(event.extensionId) ?: return null
        if (!record.enabled || record.needsReapproval) return null

        val resultJson = JsonObject(
            mapOf(
                "exitCode" to JsonPrimitive(event.result.exitCode),
                "stdout" to JsonPrimitive(event.result.stdout),
                "stderr" to JsonPrimitive(event.result.stderr),
                "errCode" to JsonPrimitive(event.result.errCode),
                "errmsg" to JsonPrimitive(event.result.errmsg),
                "timedOut" to JsonPrimitive(event.result.timedOut),
                "stdoutTruncated" to JsonPrimitive(event.result.stdoutTruncated),
                "stderrTruncated" to JsonPrimitive(event.result.stderrTruncated),
            )
        )
        val currentState = loadState(event.extensionId)
        val execResult = try {
            sandbox.onTermuxResult(
                extensionId = event.extensionId,
                requestId = event.requestId,
                result = resultJson,
                state = currentState,
            )
        } catch (e: ExtensionIntegrityException) {
            return ExtensionExecutionResult.IntegrityFailed(e)
        }
        persistIfStateObject(event.extensionId, execResult)
        stateUpdates.tryEmit(event.extensionId)
        return execResult
    }

    fun notifyStateChanged(extensionId: String) {
        stateUpdates.tryEmit(extensionId)
    }

    private fun persistIfStateObject(extensionId: String, result: ExtensionExecutionResult) {
        if (result is ExtensionExecutionResult.Success && result.value is JsonObject) {
            saveState(extensionId, result.value as JsonObject)
        }
    }

    companion object {
        const val STATE_KEY = "state"
    }
}
