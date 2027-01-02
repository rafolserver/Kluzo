package de.mm20.launcher2.extensions.storage

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.security.CapabilityGate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File

class ExtensionPrivateStorage(
    private val registry: ExtensionRegistry,
    private val capabilityGate: CapabilityGate,
) {
    private val lock = Any()
    private val json = Json { ignoreUnknownKeys = false }

    fun get(extensionId: String, key: String): JsonElement? {
        capabilityGate.requireStorageSelf(extensionId)
        validateKey(key)
        return synchronized(lock) {
            readStateLocked(extensionId)[key]
        }
    }

    fun set(extensionId: String, key: String, value: JsonElement) {
        capabilityGate.requireStorageSelf(extensionId)
        validateKey(key)
        synchronized(lock) {
            val current = readStateLocked(extensionId).toMutableMap()
            current[key] = value
            writeStateLocked(extensionId, JsonObject(current))
        }
    }

    fun remove(extensionId: String, key: String) {
        capabilityGate.requireStorageSelf(extensionId)
        validateKey(key)
        synchronized(lock) {
            val current = readStateLocked(extensionId).toMutableMap()
            if (current.remove(key) != null) {
                writeStateLocked(extensionId, JsonObject(current))
            }
        }
    }

    fun readAll(extensionId: String): JsonObject {
        capabilityGate.requireStorageSelf(extensionId)
        return synchronized(lock) {
            readStateLocked(extensionId)
        }
    }

    private fun stateFile(extensionId: String): File =
        File(registry.extensionDir(extensionId), ExtensionConstants.STATE_FILE_NAME)

    private fun readStateLocked(extensionId: String): JsonObject {
        val file = stateFile(extensionId)
        if (!file.exists()) return JsonObject(emptyMap())
        return try {
            val raw = file.readText(Charsets.UTF_8)
            json.parseToJsonElement(raw) as? JsonObject ?: JsonObject(emptyMap())
        } catch (_: Exception) {
            JsonObject(emptyMap())
        }
    }

    private fun writeStateLocked(extensionId: String, state: JsonObject) {
        val serialized = state.toString()
        val byteSize = serialized.toByteArray(Charsets.UTF_8).size
        if (byteSize > ExtensionConstants.MAX_STATE_BYTES) {
            throw IllegalStateException(
                "Extension '$extensionId' state exceeds maximum size of ${ExtensionConstants.MAX_STATE_BYTES} bytes"
            )
        }
        ExtensionRegistry.atomicWriteText(stateFile(extensionId), serialized)
    }

    private fun validateKey(key: String) {
        require(key.isNotBlank() && key.length <= 128 && key.indexOf('\u0000') < 0) {
            "Invalid storage key"
        }
    }
}
