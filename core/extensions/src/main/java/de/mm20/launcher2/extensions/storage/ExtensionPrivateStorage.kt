package de.mm20.launcher2.extensions.storage

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.security.CapabilityGate
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val changes: SharedFlow<String> = _changes.asSharedFlow()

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
        _changes.tryEmit(extensionId)
    }

    fun remove(extensionId: String, key: String) {
        capabilityGate.requireStorageSelf(extensionId)
        validateKey(key)
        val removed = synchronized(lock) {
            val current = readStateLocked(extensionId).toMutableMap()
            if (current.remove(key) != null) {
                writeStateLocked(extensionId, JsonObject(current))
                true
            } else {
                false
            }
        }
        if (removed) {
            _changes.tryEmit(extensionId)
        }
    }

    fun readAll(extensionId: String): JsonObject {
        capabilityGate.requireStorageSelf(extensionId)
        return synchronized(lock) {
            readStateLocked(extensionId)
        }
    }

    fun readRawStateBytes(extensionId: String): ByteArray? {
        return synchronized(lock) {
            val file = stateFile(extensionId)
            if (!file.isFile) return@synchronized null
            if (file.length() > ExtensionConstants.MAX_STATE_BYTES) return@synchronized null
            file.readBytes()
        }
    }

    fun restoreRawStateBytes(extensionId: String, bytes: ByteArray) {
        require(bytes.size <= ExtensionConstants.MAX_STATE_BYTES) {
            "Extension '$extensionId' state exceeds maximum size of ${ExtensionConstants.MAX_STATE_BYTES} bytes"
        }
        val text = bytes.toString(Charsets.UTF_8)
        val parsed = json.parseToJsonElement(text) as? JsonObject
            ?: throw IllegalArgumentException("Extension '$extensionId' state must be a JSON object")
        synchronized(lock) {
            ExtensionRegistry.atomicWriteText(stateFile(extensionId), parsed.toString())
        }
        _changes.tryEmit(extensionId)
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
