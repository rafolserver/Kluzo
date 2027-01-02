package de.mm20.launcher2.extensions.storage

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.ExtensionManifest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

class ExtensionSettingsStore(
    private val registry: ExtensionRegistry,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = false }

    fun getMergedSettings(extensionId: String, manifest: ExtensionManifest): JsonObject {
        val persisted = synchronized(lock) { readSettingsLocked(extensionId) }
        val merged = LinkedHashMap<String, JsonElement>()
        for ((key, entry) in manifest.settingsSchema) {
            val existing = persisted[key]
            when {
                existing != null -> merged[key] = existing
                entry.defaultValue != null -> merged[key] = entry.defaultValue
            }
        }
        return JsonObject(merged)
    }

    fun updateSetting(extensionId: String, key: String, value: JsonElement) {
        synchronized(lock) {
            val current = readSettingsLocked(extensionId).toMutableMap()
            current[key] = value
            ExtensionRegistry.atomicWriteText(settingsFile(extensionId), JsonObject(current).toString())
        }
    }

    private fun settingsFile(extensionId: String): File =
        File(registry.extensionDir(extensionId), ExtensionConstants.SETTINGS_FILE_NAME)

    private fun readSettingsLocked(extensionId: String): JsonObject {
        val file = settingsFile(extensionId)
        if (!file.exists()) return JsonObject(emptyMap())
        return try {
            val raw = file.readText(Charsets.UTF_8)
            json.parseToJsonElement(raw) as? JsonObject ?: JsonObject(emptyMap())
        } catch (_: Exception) {
            JsonObject(emptyMap())
        }
    }
}
