package de.mm20.launcher2.extensions.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class ExtensionManifest(
    val schemaVersion: Int,
    val engineApiVersion: Int,
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val capabilities: List<ExtensionCapability> = emptyList(),
    val settingsSchema: Map<String, ExtensionSettingSchemaEntry> = emptyMap(),
    val widget: ExtensionWidgetDeclaration? = null,
    val commands: List<ExtensionCommandDeclaration> = emptyList(),
)

@Serializable
data class ExtensionWidgetDeclaration(
    val label: String,
    val defaultHeightDp: Int = 168,
    val refreshOnResume: Boolean = true,
)

@Serializable
data class ExtensionCommandDeclaration(
    val id: String,
    val prefix: String,
    val pattern: String,
    val description: String = "",
)

@Serializable
enum class SettingFieldType(val wireName: String) {
    STRING("string"),
    INTEGER("integer"),
    NUMBER("number"),
    BOOLEAN("boolean"),
    ENUM("enum"),
    TIME("time"),
    STRING_LIST("string_list"),
    CONTACT_ALIAS_MAP("contact_alias_map");

    companion object {
        fun fromWireName(value: String): SettingFieldType? =
            entries.firstOrNull { it.wireName == value }
    }
}

@Serializable
data class SettingEnumOption(
    val value: String,
    val label: String,
)

@Serializable
data class ExtensionSettingSchemaEntry(
    val key: String,
    val type: SettingFieldType,
    val label: String,
    val description: String? = null,
    val defaultValue: JsonElement? = null,
    val min: Double? = null,
    val max: Double? = null,
    val options: List<SettingEnumOption> = emptyList(),
)
