package de.mm20.launcher2.extensions.manifest

import de.mm20.launcher2.extensions.ExtensionConstants
import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.ExtensionCommandDeclaration
import de.mm20.launcher2.extensions.model.ExtensionManifest
import de.mm20.launcher2.extensions.model.ExtensionSettingSchemaEntry
import de.mm20.launcher2.extensions.model.ExtensionWidgetDeclaration
import de.mm20.launcher2.extensions.model.InvalidManifestException
import de.mm20.launcher2.extensions.model.SettingEnumOption
import de.mm20.launcher2.extensions.model.SettingFieldType
import de.mm20.launcher2.extensions.model.UnsupportedEngineApiException
import de.mm20.launcher2.extensions.model.UnsupportedSchemaVersionException
import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import de.mm20.launcher2.services.shizuku.ShizukuValidator
import de.mm20.launcher2.services.termux.TermuxScriptValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import java.util.regex.PatternSyntaxException

object ManifestValidator {
    private val EXTENSION_ID_REGEX = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+$")
    private val SEMVER_REGEX = Regex("^[0-9]+\\.[0-9]+\\.[0-9]+([+-][0-9A-Za-z.-]+)?$")
    private val SCHEME_REGEX = Regex("^[a-z][a-z0-9+.-]{0,31}$")
    private val AUTHORITY_REGEX = Regex("^[a-zA-Z0-9_-]+(\\.[a-zA-Z0-9_-]+)+$")
    private val COMMAND_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,64}$")
    private val SETTING_KEY_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]{0,63}$")
    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):[0-5]\\d$")

    private val ROOT_KEYS = setOf(
        "schemaVersion",
        "engineApiVersion",
        "id",
        "name",
        "version",
        "description",
        "capabilities",
        "settingsSchema",
        "widget",
        "commands",
    )

    private val WIDGET_KEYS = setOf("label", "defaultHeightDp", "refreshOnResume")
    private val COMMAND_KEYS = setOf("id", "prefix", "pattern", "description")
    private val SETTING_KEYS = setOf("type", "label", "description", "default", "min", "max", "options")
    private val ENUM_OPTION_KEYS = setOf("value", "label")

    private val SIMPLE_CAP_KEYS = setOf("type", "reason")
    private val INTENT_CAP_KEYS = setOf("type", "packages", "schemes", "reason")
    private val TERMUX_CAP_KEYS = setOf("type", "scripts", "allowBackground", "reason")
    private val SHIZUKU_ACTIVITY_CAP_KEYS = setOf("type", "components", "reason")
    private val SHIZUKU_PKG_CAP_KEYS = setOf("type", "actions", "packages", "reason")
    private val APP_PROVIDER_CAP_KEYS = setOf("type", "authorities", "reason")

    private const val MAX_ID_LENGTH = 128
    private const val MAX_NAME_LENGTH = 80
    private const val MAX_VERSION_LENGTH = 32
    private const val MAX_DESCRIPTION_LENGTH = 500
    private const val MIN_REASON_LENGTH = 5
    private const val MAX_REASON_LENGTH = 500
    private const val MAX_AUTHORITY_LENGTH = 255
    private const val MAX_COMMANDS = 16
    private const val MAX_SETTINGS = 32
    private const val MAX_PREFIX_LENGTH = 32
    private const val MAX_PATTERN_LENGTH = 256
    private const val MAX_WIDGET_LABEL_LENGTH = 60
    private const val MIN_WIDGET_HEIGHT_DP = 48
    private const val MAX_WIDGET_HEIGHT_DP = 800

    private val parserJson = Json { ignoreUnknownKeys = false }

    fun parseAndValidate(rawJson: String): ExtensionManifest {
        if (rawJson.isBlank()) {
            throw InvalidManifestException("manifest.json is empty")
        }
        val rootElement = try {
            parserJson.parseToJsonElement(rawJson)
        } catch (e: Exception) {
            throw InvalidManifestException("manifest.json is not valid JSON: ${e.message}", e)
        }
        val root = rootElement as? JsonObject
            ?: throw InvalidManifestException("manifest.json root must be a JSON object")

        rejectUnknownKeys(root, ROOT_KEYS, "manifest root")

        val schemaVersion = requireStrictInt(root, "schemaVersion", "manifest root")
        if (schemaVersion != ExtensionConstants.SUPPORTED_SCHEMA_VERSION) {
            throw UnsupportedSchemaVersionException(
                found = schemaVersion,
                supported = ExtensionConstants.SUPPORTED_SCHEMA_VERSION,
            )
        }

        val engineApiVersion = requireStrictInt(root, "engineApiVersion", "manifest root")
        if (engineApiVersion < 1) {
            throw InvalidManifestException("engineApiVersion must be >= 1, got $engineApiVersion")
        }
        if (engineApiVersion > ExtensionConstants.SUPPORTED_ENGINE_API_VERSION) {
            throw UnsupportedEngineApiException(
                required = engineApiVersion,
                supported = ExtensionConstants.SUPPORTED_ENGINE_API_VERSION,
            )
        }

        val id = requireString(root, "id", "manifest root").trim()
        if (id.length > MAX_ID_LENGTH || !EXTENSION_ID_REGEX.matches(id)) {
            throw InvalidManifestException(
                "Invalid extension id '$id' (expected reverse-domain lowercase format)"
            )
        }

        val name = requireString(root, "name", "manifest root").trim()
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH) {
            throw InvalidManifestException("Extension name must be 1..$MAX_NAME_LENGTH characters")
        }

        val version = requireString(root, "version", "manifest root").trim()
        if (version.length > MAX_VERSION_LENGTH || !SEMVER_REGEX.matches(version)) {
            throw InvalidManifestException("Invalid extension version '$version' (expected semver like 1.0.0)")
        }

        val description = optionalString(root, "description", "manifest root")?.trim().orEmpty()
        if (description.length > MAX_DESCRIPTION_LENGTH) {
            throw InvalidManifestException("Extension description exceeds $MAX_DESCRIPTION_LENGTH characters")
        }

        val capabilities = parseCapabilities(root["capabilities"])
        val settingsSchema = parseSettingsSchema(root["settingsSchema"])
        val widget = parseWidget(root["widget"])
        val commands = parseCommands(root["commands"])

        return ExtensionManifest(
            schemaVersion = schemaVersion,
            engineApiVersion = engineApiVersion,
            id = id,
            name = name,
            version = version,
            description = description,
            capabilities = capabilities,
            settingsSchema = settingsSchema,
            widget = widget,
            commands = commands,
        )
    }

    fun isValidExtensionId(id: String): Boolean =
        id.length <= MAX_ID_LENGTH && EXTENSION_ID_REGEX.matches(id)

    private fun parseCapabilities(element: JsonElement?): List<ExtensionCapability> {
        if (element == null) return emptyList()
        val array = element as? JsonArray
            ?: throw InvalidManifestException("'capabilities' must be a JSON array")

        val seenTypes = mutableSetOf<String>()
        val result = ArrayList<ExtensionCapability>(array.size)

        for ((index, item) in array.withIndex()) {
            val ctx = "capabilities[$index]"
            val obj = item as? JsonObject
                ?: throw InvalidManifestException("$ctx must be a JSON object")
            val type = requireString(obj, "type", ctx).trim()
            if (!seenTypes.add(type)) {
                throw InvalidManifestException("Duplicate capability '$type' declared in $ctx")
            }
            val reason = requireReason(obj, ctx)
            val parsed = when (type) {
                ExtensionCapability.StorageSelf.TYPE -> {
                    rejectUnknownKeys(obj, SIMPLE_CAP_KEYS, ctx)
                    ExtensionCapability.StorageSelf(reason = reason)
                }

                ExtensionCapability.NotificationsLocal.TYPE -> {
                    rejectUnknownKeys(obj, SIMPLE_CAP_KEYS, ctx)
                    ExtensionCapability.NotificationsLocal(reason = reason)
                }

                ExtensionCapability.ContactsRead.TYPE -> {
                    rejectUnknownKeys(obj, SIMPLE_CAP_KEYS, ctx)
                    ExtensionCapability.ContactsRead(reason = reason)
                }

                ExtensionCapability.CalendarRead.TYPE -> {
                    rejectUnknownKeys(obj, SIMPLE_CAP_KEYS, ctx)
                    ExtensionCapability.CalendarRead(reason = reason)
                }

                ExtensionCapability.IntentOpen.TYPE -> {
                    rejectUnknownKeys(obj, INTENT_CAP_KEYS, ctx)
                    val packages = requireNonEmptyStringList(obj, "packages", ctx)
                        .map { validatePackage(it, ctx) }
                        .distinct()
                        .sorted()
                    val schemes = requireNonEmptyStringList(obj, "schemes", ctx)
                        .map { validateScheme(it, ctx) }
                        .distinct()
                        .sorted()
                    ExtensionCapability.IntentOpen(
                        packages = packages,
                        schemes = schemes,
                        reason = reason,
                    )
                }

                ExtensionCapability.TermuxRun.TYPE -> {
                    rejectUnknownKeys(obj, TERMUX_CAP_KEYS, ctx)
                    val scripts = requireNonEmptyStringList(obj, "scripts", ctx)
                        .map { raw ->
                            try {
                                TermuxScriptValidator.validateScriptName(raw.trim())
                            } catch (e: IllegalArgumentException) {
                                throw InvalidManifestException("$ctx invalid script '$raw': ${e.message}", e)
                            }
                        }
                        .distinct()
                        .sorted()
                    val allowBackground = optionalBoolean(obj, "allowBackground", ctx) ?: false
                    ExtensionCapability.TermuxRun(
                        scripts = scripts,
                        allowBackground = allowBackground,
                        reason = reason,
                    )
                }

                ExtensionCapability.ShizukuActivity.TYPE -> {
                    rejectUnknownKeys(obj, SHIZUKU_ACTIVITY_CAP_KEYS, ctx)
                    val components = requireNonEmptyStringList(obj, "components", ctx)
                        .map { raw ->
                            try {
                                val (pkg, cls) = ShizukuValidator.parseAndNormalizeComponent(raw.trim())
                                "$pkg/$cls"
                            } catch (e: IllegalArgumentException) {
                                throw InvalidManifestException("$ctx invalid component '$raw': ${e.message}", e)
                            }
                        }
                        .distinct()
                        .sorted()
                    ExtensionCapability.ShizukuActivity(
                        components = components,
                        reason = reason,
                    )
                }

                ExtensionCapability.ShizukuPackageControl.TYPE -> {
                    rejectUnknownKeys(obj, SHIZUKU_PKG_CAP_KEYS, ctx)
                    val actions = requireNonEmptyStringList(obj, "actions", ctx)
                        .map { raw -> parsePackageAction(raw.trim(), ctx) }
                        .distinct()
                        .sortedBy { it.name }
                    val packages = requireNonEmptyStringList(obj, "packages", ctx)
                        .map { validatePackage(it, ctx) }
                        .distinct()
                        .sorted()
                    ExtensionCapability.ShizukuPackageControl(
                        actions = actions,
                        packages = packages,
                        reason = reason,
                    )
                }

                ExtensionCapability.AppProviderRead.TYPE -> {
                    rejectUnknownKeys(obj, APP_PROVIDER_CAP_KEYS, ctx)
                    val authorities = requireNonEmptyStringList(obj, "authorities", ctx)
                        .map { validateAuthority(it, ctx) }
                        .distinct()
                        .sorted()
                    ExtensionCapability.AppProviderRead(
                        authorities = authorities,
                        reason = reason,
                    )
                }

                ExtensionCapability.AppProviderAction.TYPE -> {
                    rejectUnknownKeys(obj, APP_PROVIDER_CAP_KEYS, ctx)
                    val authorities = requireNonEmptyStringList(obj, "authorities", ctx)
                        .map { validateAuthority(it, ctx) }
                        .distinct()
                        .sorted()
                    ExtensionCapability.AppProviderAction(
                        authorities = authorities,
                        reason = reason,
                    )
                }

                else -> throw InvalidManifestException("Unknown capability type '$type' in $ctx")
            }
            result.add(parsed)
        }
        return result
    }

    private fun parseSettingsSchema(element: JsonElement?): Map<String, ExtensionSettingSchemaEntry> {
        if (element == null) return emptyMap()
        val obj = element as? JsonObject
            ?: throw InvalidManifestException("'settingsSchema' must be a JSON object")
        if (obj.size > MAX_SETTINGS) {
            throw InvalidManifestException("'settingsSchema' supports at most $MAX_SETTINGS entries")
        }

        val result = LinkedHashMap<String, ExtensionSettingSchemaEntry>(obj.size)
        for ((key, value) in obj) {
            val ctx = "settingsSchema.$key"
            if (!SETTING_KEY_REGEX.matches(key)) {
                throw InvalidManifestException("Invalid setting key '$key' in settingsSchema")
            }
            val entryObj = value as? JsonObject
                ?: throw InvalidManifestException("$ctx must be a JSON object")
            rejectUnknownKeys(entryObj, SETTING_KEYS, ctx)

            val rawType = requireString(entryObj, "type", ctx).trim()
            val fieldType = SettingFieldType.fromWireName(rawType)
                ?: throw InvalidManifestException("$ctx has unsupported setting type '$rawType'")

            val label = requireString(entryObj, "label", ctx).trim()
            if (label.isEmpty() || label.length > MAX_NAME_LENGTH) {
                throw InvalidManifestException("$ctx label must be 1..$MAX_NAME_LENGTH characters")
            }
            val description = optionalString(entryObj, "description", ctx)?.trim()
            if (description != null && description.length > MAX_DESCRIPTION_LENGTH) {
                throw InvalidManifestException("$ctx description exceeds $MAX_DESCRIPTION_LENGTH characters")
            }

            val min = optionalNumber(entryObj, "min", ctx)
            val max = optionalNumber(entryObj, "max", ctx)
            if (min != null && max != null && min > max) {
                throw InvalidManifestException("$ctx min ($min) must be <= max ($max)")
            }

            val options = if (fieldType == SettingFieldType.ENUM) {
                parseEnumOptions(entryObj["options"], ctx)
            } else {
                if (entryObj.containsKey("options")) {
                    throw InvalidManifestException("$ctx 'options' is only allowed for type 'enum'")
                }
                emptyList()
            }

            val defaultValue = entryObj["default"]
            if (defaultValue != null) {
                validateSettingDefault(fieldType, defaultValue, options, min, max, ctx)
            }

            result[key] = ExtensionSettingSchemaEntry(
                key = key,
                type = fieldType,
                label = label,
                description = description,
                defaultValue = defaultValue,
                min = min,
                max = max,
                options = options,
            )
        }
        return result
    }

    private fun parseEnumOptions(element: JsonElement?, ctx: String): List<SettingEnumOption> {
        val array = element as? JsonArray
            ?: throw InvalidManifestException("$ctx enum setting requires 'options' array")
        if (array.isEmpty()) {
            throw InvalidManifestException("$ctx enum 'options' must not be empty")
        }
        val seenValues = mutableSetOf<String>()
        return array.mapIndexed { index, item ->
            val optCtx = "$ctx.options[$index]"
            val obj = item as? JsonObject
                ?: throw InvalidManifestException("$optCtx must be a JSON object")
            rejectUnknownKeys(obj, ENUM_OPTION_KEYS, optCtx)
            val value = requireString(obj, "value", optCtx)
            if (value.isBlank()) {
                throw InvalidManifestException("$optCtx 'value' must not be blank")
            }
            if (!seenValues.add(value)) {
                throw InvalidManifestException("$optCtx duplicate enum value '$value'")
            }
            val label = requireString(obj, "label", optCtx).trim()
            if (label.isEmpty()) {
                throw InvalidManifestException("$optCtx 'label' must not be blank")
            }
            SettingEnumOption(value = value, label = label)
        }
    }

    private fun validateSettingDefault(
        type: SettingFieldType,
        defaultValue: JsonElement,
        options: List<SettingEnumOption>,
        min: Double?,
        max: Double?,
        ctx: String,
    ) {
        when (type) {
            SettingFieldType.STRING -> {
                val p = defaultValue as? JsonPrimitive
                if (p == null || !p.isString) {
                    throw InvalidManifestException("$ctx default must be a string")
                }
            }

            SettingFieldType.INTEGER -> {
                val p = defaultValue as? JsonPrimitive
                val v = if (p != null && !p.isString) p.intOrNull else null
                if (v == null) {
                    throw InvalidManifestException("$ctx default must be an integer")
                }
                if (min != null && v < min) {
                    throw InvalidManifestException("$ctx default ($v) is below min ($min)")
                }
                if (max != null && v > max) {
                    throw InvalidManifestException("$ctx default ($v) exceeds max ($max)")
                }
            }

            SettingFieldType.NUMBER -> {
                val p = defaultValue as? JsonPrimitive
                val v = if (p != null && !p.isString) p.doubleOrNull else null
                if (v == null || !v.isFinite()) {
                    throw InvalidManifestException("$ctx default must be a finite number")
                }
                if (min != null && v < min) {
                    throw InvalidManifestException("$ctx default ($v) is below min ($min)")
                }
                if (max != null && v > max) {
                    throw InvalidManifestException("$ctx default ($v) exceeds max ($max)")
                }
            }

            SettingFieldType.BOOLEAN -> {
                val p = defaultValue as? JsonPrimitive
                if (p == null || p.isString || p.booleanOrNull == null) {
                    throw InvalidManifestException("$ctx default must be a boolean")
                }
            }

            SettingFieldType.ENUM -> {
                val p = defaultValue as? JsonPrimitive
                if (p == null || !p.isString || options.none { it.value == p.content }) {
                    throw InvalidManifestException("$ctx enum default must match one of the declared options")
                }
            }

            SettingFieldType.TIME -> {
                val p = defaultValue as? JsonPrimitive
                if (p == null || !p.isString || !TIME_REGEX.matches(p.content)) {
                    throw InvalidManifestException("$ctx time default must match HH:mm")
                }
            }

            SettingFieldType.STRING_LIST -> {
                val arr = defaultValue as? JsonArray
                    ?: throw InvalidManifestException("$ctx string_list default must be a JSON array")
                if (arr.any { it !is JsonPrimitive || !it.isString }) {
                    throw InvalidManifestException("$ctx string_list default elements must be strings")
                }
            }

            SettingFieldType.CONTACT_ALIAS_MAP -> {
                if (defaultValue !is JsonObject) {
                    throw InvalidManifestException("$ctx contact_alias_map default must be a JSON object")
                }
            }
        }
    }

    private fun parseWidget(element: JsonElement?): ExtensionWidgetDeclaration? {
        if (element == null) return null
        val obj = element as? JsonObject
            ?: throw InvalidManifestException("'widget' must be a JSON object")
        rejectUnknownKeys(obj, WIDGET_KEYS, "widget")
        val label = requireString(obj, "label", "widget").trim()
        if (label.isEmpty() || label.length > MAX_WIDGET_LABEL_LENGTH) {
            throw InvalidManifestException("widget.label must be 1..$MAX_WIDGET_LABEL_LENGTH characters")
        }
        val defaultHeightDp = if (obj.containsKey("defaultHeightDp")) {
            requireStrictInt(obj, "defaultHeightDp", "widget")
        } else {
            168
        }
        if (defaultHeightDp !in MIN_WIDGET_HEIGHT_DP..MAX_WIDGET_HEIGHT_DP) {
            throw InvalidManifestException(
                "widget.defaultHeightDp must be in $MIN_WIDGET_HEIGHT_DP..$MAX_WIDGET_HEIGHT_DP"
            )
        }
        val refreshOnResume = optionalBoolean(obj, "refreshOnResume", "widget") ?: true
        return ExtensionWidgetDeclaration(
            label = label,
            defaultHeightDp = defaultHeightDp,
            refreshOnResume = refreshOnResume,
        )
    }

    private fun parseCommands(element: JsonElement?): List<ExtensionCommandDeclaration> {
        if (element == null) return emptyList()
        val array = element as? JsonArray
            ?: throw InvalidManifestException("'commands' must be a JSON array")
        if (array.size > MAX_COMMANDS) {
            throw InvalidManifestException("'commands' supports at most $MAX_COMMANDS items")
        }
        val seenIds = mutableSetOf<String>()
        return array.mapIndexed { index, item ->
            val ctx = "commands[$index]"
            val obj = item as? JsonObject
                ?: throw InvalidManifestException("$ctx must be a JSON object")
            rejectUnknownKeys(obj, COMMAND_KEYS, ctx)
            val id = requireString(obj, "id", ctx).trim()
            if (!COMMAND_ID_REGEX.matches(id)) {
                throw InvalidManifestException("$ctx invalid command id '$id'")
            }
            if (!seenIds.add(id)) {
                throw InvalidManifestException("Duplicate command id '$id'")
            }
            val prefix = requireString(obj, "prefix", ctx)
            if (prefix.isBlank() || prefix.length > MAX_PREFIX_LENGTH) {
                throw InvalidManifestException("$ctx prefix must be 1..$MAX_PREFIX_LENGTH non-blank characters")
            }
            val pattern = requireString(obj, "pattern", ctx)
            if (pattern.isBlank() || pattern.length > MAX_PATTERN_LENGTH) {
                throw InvalidManifestException("$ctx pattern must be 1..$MAX_PATTERN_LENGTH non-blank characters")
            }
            try {
                java.util.regex.Pattern.compile(pattern)
            } catch (e: PatternSyntaxException) {
                throw InvalidManifestException("$ctx pattern is not a valid regex: ${e.message}", e)
            }
            val description = optionalString(obj, "description", ctx)?.trim().orEmpty()
            if (description.length > MAX_DESCRIPTION_LENGTH) {
                throw InvalidManifestException("$ctx description exceeds $MAX_DESCRIPTION_LENGTH characters")
            }
            ExtensionCommandDeclaration(
                id = id,
                prefix = prefix,
                pattern = pattern,
                description = description,
            )
        }
    }

    private fun validatePackage(raw: String, ctx: String): String {
        val trimmed = raw.trim()
        return try {
            ShizukuValidator.validatePackageName(trimmed)
        } catch (e: IllegalArgumentException) {
            throw InvalidManifestException("$ctx invalid package name '$raw': ${e.message}", e)
        }
    }

    private fun validateScheme(raw: String, ctx: String): String {
        val normalized = raw.trim().lowercase()
        if (!SCHEME_REGEX.matches(normalized)) {
            throw InvalidManifestException("$ctx invalid URI scheme '$raw'")
        }
        if (normalized in ExtensionConstants.FORBIDDEN_URI_SCHEMES) {
            throw InvalidManifestException("$ctx URI scheme '$normalized' is forbidden for security reasons")
        }
        return normalized
    }

    private fun validateAuthority(raw: String, ctx: String): String {
        val trimmed = raw.trim()
        if (trimmed.length > MAX_AUTHORITY_LENGTH || !AUTHORITY_REGEX.matches(trimmed)) {
            throw InvalidManifestException("$ctx invalid ContentProvider authority '$raw'")
        }
        return trimmed
    }

    private fun parsePackageAction(raw: String, ctx: String): ShizukuPackageAction =
        when (raw) {
            "suspend" -> ShizukuPackageAction.SUSPEND
            "unsuspend" -> ShizukuPackageAction.UNSUSPEND
            "force_stop" -> ShizukuPackageAction.FORCE_STOP
            else -> throw InvalidManifestException(
                "$ctx invalid shizuku:package_control action '$raw' (allowed: suspend, unsuspend, force_stop)"
            )
        }

    private fun requireReason(obj: JsonObject, ctx: String): String {
        val reason = requireString(obj, "reason", ctx).trim()
        if (reason.length < MIN_REASON_LENGTH || reason.length > MAX_REASON_LENGTH) {
            throw InvalidManifestException(
                "$ctx 'reason' is mandatory and must be $MIN_REASON_LENGTH..$MAX_REASON_LENGTH characters"
            )
        }
        return reason
    }

    private fun rejectUnknownKeys(obj: JsonObject, allowed: Set<String>, ctx: String) {
        for (key in obj.keys) {
            if (key !in allowed) {
                throw InvalidManifestException("Unexpected field '$key' in $ctx")
            }
        }
    }

    private fun requireString(obj: JsonObject, key: String, ctx: String): String {
        val primitive = obj[key] as? JsonPrimitive
            ?: throw InvalidManifestException("$ctx missing required string field '$key'")
        if (!primitive.isString) {
            throw InvalidManifestException("$ctx field '$key' must be a string")
        }
        return primitive.content
    }

    private fun optionalString(obj: JsonObject, key: String, ctx: String): String? {
        val element = obj[key] ?: return null
        val primitive = element as? JsonPrimitive
        if (primitive == null || !primitive.isString) {
            throw InvalidManifestException("$ctx field '$key' must be a string")
        }
        return primitive.content
    }

    private fun requireStrictInt(obj: JsonObject, key: String, ctx: String): Int {
        val primitive = obj[key] as? JsonPrimitive
            ?: throw InvalidManifestException("$ctx missing required integer field '$key'")
        if (primitive.isString) {
            throw InvalidManifestException("$ctx field '$key' must be an integer")
        }
        return primitive.intOrNull
            ?: throw InvalidManifestException("$ctx field '$key' must be a valid integer")
    }

    private fun optionalBoolean(obj: JsonObject, key: String, ctx: String): Boolean? {
        val element = obj[key] ?: return null
        val primitive = element as? JsonPrimitive
        if (primitive == null || primitive.isString) {
            throw InvalidManifestException("$ctx field '$key' must be a boolean")
        }
        return primitive.booleanOrNull
            ?: throw InvalidManifestException("$ctx field '$key' must be a boolean")
    }

    private fun optionalNumber(obj: JsonObject, key: String, ctx: String): Double? {
        val element = obj[key] ?: return null
        val primitive = element as? JsonPrimitive
        if (primitive == null || primitive.isString) {
            throw InvalidManifestException("$ctx field '$key' must be a number")
        }
        val num = primitive.doubleOrNull
            ?: throw InvalidManifestException("$ctx field '$key' must be a number")
        if (!num.isFinite()) {
            throw InvalidManifestException("$ctx field '$key' must be finite")
        }
        return num
    }

    private fun requireNonEmptyStringList(obj: JsonObject, key: String, ctx: String): List<String> {
        val array = obj[key] as? JsonArray
            ?: throw InvalidManifestException("$ctx missing required array field '$key'")
        if (array.isEmpty()) {
            throw InvalidManifestException("$ctx field '$key' must not be empty")
        }
        return array.mapIndexed { idx, elem ->
            val p = elem as? JsonPrimitive
            if (p == null || !p.isString || p.content.isBlank()) {
                throw InvalidManifestException("$ctx.$key[$idx] must be a non-blank string")
            }
            p.content
        }
    }
}
