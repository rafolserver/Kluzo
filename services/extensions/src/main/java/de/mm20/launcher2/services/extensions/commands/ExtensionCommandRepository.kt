package de.mm20.launcher2.services.extensions.commands

import de.mm20.launcher2.extensions.runtime.ExtensionExecutionResult
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.ui.UiTreeValidator
import de.mm20.launcher2.services.extensions.ExtensionRuntimeCoordinator
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

interface ExtensionCommandRepository {
    fun search(query: String): Flow<List<ExtensionCommandResult>>
    suspend fun executeAction(result: ExtensionCommandResult): ExtensionExecutionResult
}

class ExtensionCommandRepositoryImpl(
    private val registry: ExtensionRegistry,
    private val coordinator: ExtensionRuntimeCoordinator,
    private val sandbox: ExtensionSandboxEngine,
    private val maxResultsPerCommand: Int = DEFAULT_MAX_RESULTS_PER_COMMAND,
) : ExtensionCommandRepository {

    override fun search(query: String): Flow<List<ExtensionCommandResult>> = flow {
        if (query.isBlank() || query.length > SafeRegexMatcher.MAX_COMMAND_QUERY_LENGTH) {
            emit(emptyList())
            return@flow
        }

        val activeExtensions = registry.extensions.value.filter {
            it.enabled && !it.needsReapproval && it.manifest.commands.isNotEmpty()
        }
        if (activeExtensions.isEmpty()) {
            emit(emptyList())
            return@flow
        }

        val collected = mutableListOf<ExtensionCommandResult>()
        for (record in activeExtensions) {
            val matchingCommands = record.manifest.commands.mapNotNull { cmd ->
                if (!query.startsWith(cmd.prefix, ignoreCase = true)) {
                    return@mapNotNull null
                }
                when (val outcome = SafeRegexMatcher.match(cmd.pattern, query)) {
                    is RegexMatchOutcome.Matched -> cmd to outcome.groups
                    RegexMatchOutcome.NoMatch, is RegexMatchOutcome.Rejected -> null
                }
            }
            if (matchingCommands.isEmpty()) continue

            val state = coordinator.loadState(record.id)
            for ((cmd, groups) in matchingCommands) {
                val execResult = try {
                    sandbox.onQuery(
                        extensionId = record.id,
                        query = query,
                        match = groups,
                        state = state,
                    )
                } catch (_: Throwable) {
                    continue
                }
                if (execResult is ExtensionExecutionResult.Success) {
                    val items = parseCommandResults(
                        extensionId = record.id,
                        extensionName = record.manifest.name,
                        commandId = cmd.id,
                        raw = execResult.value,
                    )
                    collected.addAll(items)
                }
            }
        }
        emit(collected)
    }

    override suspend fun executeAction(result: ExtensionCommandResult): ExtensionExecutionResult {
        return coordinator.dispatchCommandAction(
            extensionId = result.extensionId,
            event = result.action.event,
            payload = result.action.payload,
        )
    }

    private fun parseCommandResults(
        extensionId: String,
        extensionName: String,
        commandId: String,
        raw: kotlinx.serialization.json.JsonElement,
    ): List<ExtensionCommandResult> {
        val array = raw as? JsonArray ?: return emptyList()
        val parsed = ArrayList<ExtensionCommandResult>(minOf(array.size, maxResultsPerCommand))
        for ((index, element) in array.withIndex()) {
            if (parsed.size >= maxResultsPerCommand) break
            val obj = element as? JsonObject ?: continue
            val title = (obj["title"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.trim()?.take(MAX_TITLE_LENGTH)
                ?.takeIf { it.isNotEmpty() }
                ?: continue
            val id = (obj["id"] as? JsonPrimitive)?.contentOrNull
                ?.trim()?.take(MAX_ID_LENGTH)
                ?.takeIf { it.isNotEmpty() }
                ?: "$commandId-$index"
            val subtitle = (obj["subtitle"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.trim()?.take(MAX_SUBTITLE_LENGTH)
                ?.takeIf { it.isNotEmpty() }
            val icon = (obj["icon"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.trim()
                ?.takeIf { UiTreeValidator.isValidIconReference(it) }
            val actionObj = obj["action"] as? JsonObject ?: continue
            val event = (actionObj["event"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                ?.trim()
                ?.takeIf { it.isNotEmpty() && it.length <= MAX_EVENT_LENGTH }
                ?: continue
            val payload = actionObj["payload"] ?: JsonObject(emptyMap())

            parsed.add(
                ExtensionCommandResult(
                    extensionId = extensionId,
                    extensionName = extensionName,
                    commandId = commandId,
                    id = id,
                    title = title,
                    subtitle = subtitle,
                    icon = icon,
                    action = ExtensionCommandAction(event = event, payload = payload),
                )
            )
        }
        return parsed
    }

    companion object {
        const val DEFAULT_MAX_RESULTS_PER_COMMAND = 10
        private const val MAX_TITLE_LENGTH = 160
        private const val MAX_SUBTITLE_LENGTH = 280
        private const val MAX_ID_LENGTH = 128
        private const val MAX_EVENT_LENGTH = 64
    }
}
