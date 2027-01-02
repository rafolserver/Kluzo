package de.mm20.launcher2.services.extensions.commands

import de.mm20.launcher2.search.Searchable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

data class ExtensionCommandAction(
    val event: String,
    val payload: JsonElement = JsonObject(emptyMap()),
)

data class ExtensionCommandResult(
    val extensionId: String,
    val extensionName: String,
    val commandId: String,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val icon: String? = null,
    val action: ExtensionCommandAction,
) : Searchable
