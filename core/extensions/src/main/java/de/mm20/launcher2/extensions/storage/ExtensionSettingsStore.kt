package de.mm20.launcher2.extensions.storage

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.ExtensionManifest
import de.mm20.launcher2.extensions.model.ExtensionSettingSchemaEntry
import de.mm20.launcher2.extensions.settings.ExtensionSettingsValidator
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

class ExtensionSettingsStore(
    private val registry: ExtensionRegistry,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = false }
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val changes: SharedFlow<String> = _changes.asSharedFlow()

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
        _changes.tryEmit(extensionId)
    }

    fun updateSettingValidated(
        extensionId: String,
        entry: ExtensionSettingSchemaEntry,
        value: JsonElement,
    ): JsonElement {
        val validated = ExtensionSettingsValidator.validateValue(entry, value)
        updateSetting(extensionId, entry.key, validated)
        return validated
    }

    fun resetSetting(extensionId: String, key: String) {
        val changed = synchronized(lock) {
            val current = readSettingsLocked(extensionId).toMutableMap()
            val removed = current.remove(key) != null
            if (removed) {
                ExtensionRegistry.atomicWriteText(settingsFile(extensionId), JsonObject(current).toString())
            }
            removed
        }
        if (changed) {
            _changes.tryEmit(extensionId)
        }
    }

    fun readRawSettingsBytes(extensionId: String): ByteArray? {
        return synchronized(lock) {
            val file = settingsFile(extensionId)
            if (!file.isFile) return@synchronized null
            if (file.length() > MAX_SETTINGS_BYTES) return@synchronized null
            file.readBytes()
        }
    }

    fun restoreRawSettingsBytes(extensionId: String, bytes: ByteArray) {
        require(bytes.size <= MAX_SETTINGS_BYTES) {
            "Extension '$extensionId' settings exceed maximum size of $MAX_SETTINGS_BYTES bytes"
        }
        val text = bytes.toString(Charsets.UTF_8)
        val parsed = json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("Extension '$extensionId' settings must be a JSON object")
        synchronized(lock) {
            ExtensionRegistry.atomicWriteText(settingsFile(extensionId), parsed.toString())
        }
        _changes.tryEmit(extensionId)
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

    companion object {
        const val MAX_SETTINGS_BYTES = 256 * 1024
    }
}
