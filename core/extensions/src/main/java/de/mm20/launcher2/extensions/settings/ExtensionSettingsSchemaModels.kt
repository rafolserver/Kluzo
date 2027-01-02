package de.mm20.launcher2.extensions.settings

import de.mm20.launcher2.extensions.model.ExtensionSettingSchemaEntry
import de.mm20.launcher2.extensions.model.SettingFieldType
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull

@Serializable
data class ContactAliasEntry(
    val contactId: String,
    val lookupKey: String,
    val displayName: String,
    val phone: String,
)

object ContactAliasMapCodec {
    const val MAX_ALIAS_LENGTH = 32
    const val MAX_ENTRIES = 128

    fun normalizeAlias(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.isNotEmpty() && trimmed.length <= MAX_ALIAS_LENGTH) {
            "Alias must be 1..$MAX_ALIAS_LENGTH characters"
        }
        require(!trimmed.contains(':') && !trimmed.contains('\n') && !trimmed.contains('\r')) {
            "Alias must not contain ':' or line breaks"
        }
        return trimmed
    }

    fun decode(element: JsonElement?): Map<String, ContactAliasEntry> {
        val obj = element as? JsonObject ?: return emptyMap()
        val result = LinkedHashMap<String, ContactAliasEntry>(obj.size)
        for ((alias, value) in obj) {
            val entryObj = value as? JsonObject ?: continue
            val contactId = entryObj["contactId"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val lookupKey = entryObj["lookupKey"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val displayName = entryObj["displayName"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val phone = entryObj["phone"]?.let { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            if (alias.isNotBlank() && phone.isNotBlank()) {
                result[alias] = ContactAliasEntry(
                    contactId = contactId,
                    lookupKey = lookupKey,
                    displayName = displayName.ifBlank { phone },
                    phone = phone,
                )
            }
        }
        return result
    }

    fun encode(map: Map<String, ContactAliasEntry>): JsonObject {
        val entries = LinkedHashMap<String, JsonElement>(map.size)
        for ((rawAlias, entry) in map) {
            val alias = normalizeAlias(rawAlias)
            val phone = entry.phone.trim()
            require(phone.isNotEmpty()) { "Phone must not be blank for alias '$alias'" }
            entries[alias] = JsonObject(
                mapOf(
                    "contactId" to JsonPrimitive(entry.contactId.trim()),
                    "lookupKey" to JsonPrimitive(entry.lookupKey.trim()),
                    "displayName" to JsonPrimitive(entry.displayName.trim().ifBlank { phone }),
                    "phone" to JsonPrimitive(phone),
                )
            )
        }
        return JsonObject(entries)
    }

    fun upsert(
        current: Map<String, ContactAliasEntry>,
        rawAlias: String,
        entry: ContactAliasEntry,
    ): Map<String, ContactAliasEntry> {
        val alias = normalizeAlias(rawAlias)
        val phone = entry.phone.trim()
        require(phone.isNotEmpty()) { "Phone must not be blank" }
        val updated = LinkedHashMap<String, ContactAliasEntry>(current.size + 1)
        for ((existingKey, existingValue) in current) {
            if (!existingKey.equals(alias, ignoreCase = true)) {
                updated[existingKey] = existingValue
            }
        }
        if (updated.size >= MAX_ENTRIES) {
            throw IllegalArgumentException("Contact alias map supports at most $MAX_ENTRIES entries")
        }
        updated[alias] = entry.copy(
            contactId = entry.contactId.trim(),
            lookupKey = entry.lookupKey.trim(),
            displayName = entry.displayName.trim().ifBlank { phone },
            phone = phone,
        )
        return updated
    }

    fun remove(
        current: Map<String, ContactAliasEntry>,
        alias: String,
    ): Map<String, ContactAliasEntry> {
        val updated = LinkedHashMap<String, ContactAliasEntry>(current.size)
        for ((k, v) in current) {
            if (!k.equals(alias.trim(), ignoreCase = true)) {
                updated[k] = v
            }
        }
        return updated
    }
}

object ExtensionSettingsValidator {
    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")
    private const val MAX_STRING_LENGTH = 1_000
    private const val MAX_LIST_ITEMS = 128

    fun validateValue(
        entry: ExtensionSettingSchemaEntry,
        value: JsonElement,
    ): JsonElement {
        val key = entry.key
        return when (entry.type) {
            SettingFieldType.STRING -> {
                val p = value as? JsonPrimitive
                require(p != null && p.isString) { "Setting '$key' must be a string" }
                require(p.content.length <= MAX_STRING_LENGTH) {
                    "Setting '$key' exceeds $MAX_STRING_LENGTH characters"
                }
                p
            }

            SettingFieldType.INTEGER -> {
                val p = value as? JsonPrimitive
                val v = if (p != null && !p.isString) p.intOrNull else null
                require(v != null) { "Setting '$key' must be an integer" }
                if (entry.min != null) {
                    require(v >= entry.min) { "Setting '$key' must be >= ${entry.min}" }
                }
                if (entry.max != null) {
                    require(v <= entry.max) { "Setting '$key' must be <= ${entry.max}" }
                }
                JsonPrimitive(v)
            }

            SettingFieldType.NUMBER -> {
                val p = value as? JsonPrimitive
                val v = if (p != null && !p.isString) p.doubleOrNull else null
                require(v != null && v.isFinite()) { "Setting '$key' must be a finite number" }
                if (entry.min != null) {
                    require(v >= entry.min) { "Setting '$key' must be >= ${entry.min}" }
                }
                if (entry.max != null) {
                    require(v <= entry.max) { "Setting '$key' must be <= ${entry.max}" }
                }
                JsonPrimitive(v)
            }

            SettingFieldType.BOOLEAN -> {
                val p = value as? JsonPrimitive
                val v = if (p != null && !p.isString) p.booleanOrNull else null
                require(v != null) { "Setting '$key' must be a boolean" }
                JsonPrimitive(v)
            }

            SettingFieldType.ENUM -> {
                val p = value as? JsonPrimitive
                require(p != null && p.isString) { "Setting '$key' must be a string enum value" }
                require(entry.options.any { it.value == p.content }) {
                    "Setting '$key' value '${p.content}' is not in allowed options"
                }
                p
            }

            SettingFieldType.TIME -> {
                val p = value as? JsonPrimitive
                require(p != null && p.isString && TIME_REGEX.matches(p.content)) {
                    "Setting '$key' must match HH:mm (24h)"
                }
                p
            }

            SettingFieldType.STRING_LIST -> {
                val arr = value as? JsonArray
                require(arr != null) { "Setting '$key' must be a JSON array of strings" }
                require(arr.size <= MAX_LIST_ITEMS) {
                    "Setting '$key' supports at most $MAX_LIST_ITEMS items"
                }
                val normalized = arr.mapIndexed { idx, item ->
                    val p = item as? JsonPrimitive
                    require(p != null && p.isString) {
                        "Setting '$key'[$idx] must be a string"
                    }
                    require(p.content.length <= MAX_STRING_LENGTH) {
                        "Setting '$key'[$idx] exceeds $MAX_STRING_LENGTH characters"
                    }
                    p
                }
                JsonArray(normalized)
            }

            SettingFieldType.CONTACT_ALIAS_MAP -> {
                val obj = value as? JsonObject
                require(obj != null) { "Setting '$key' must be a JSON object" }
                require(obj.size <= ContactAliasMapCodec.MAX_ENTRIES) {
                    "Setting '$key' supports at most ${ContactAliasMapCodec.MAX_ENTRIES} aliases"
                }
                val entries = LinkedHashMap<String, ContactAliasEntry>(obj.size)
                val seenLower = mutableSetOf<String>()
                for ((rawAlias, rawEntry) in obj) {
                    val alias = ContactAliasMapCodec.normalizeAlias(rawAlias)
                    require(seenLower.add(alias.lowercase())) {
                        "Duplicate alias '$alias' in setting '$key'"
                    }
                    val entryObj = rawEntry as? JsonObject
                        ?: throw IllegalArgumentException("Alias '$alias' entry must be a JSON object")
                    val contactId = (entryObj["contactId"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.trim().orEmpty()
                    val lookupKey = (entryObj["lookupKey"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.trim().orEmpty()
                    val displayName = (entryObj["displayName"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.trim().orEmpty()
                    val phone = (entryObj["phone"] as? JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.trim().orEmpty()
                    require(phone.isNotEmpty()) { "Alias '$alias' requires a non-empty phone" }
                    entries[alias] = ContactAliasEntry(
                        contactId = contactId,
                        lookupKey = lookupKey,
                        displayName = displayName.ifBlank { phone },
                        phone = phone,
                    )
                }
                ContactAliasMapCodec.encode(entries)
            }
        }
    }
}
