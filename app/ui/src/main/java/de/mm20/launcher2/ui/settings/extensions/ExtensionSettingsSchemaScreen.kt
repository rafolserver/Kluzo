package de.mm20.launcher2.ui.settings.extensions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.navigation3.runtime.NavKey
import de.mm20.launcher2.extensions.R as ExtensionsR
import de.mm20.launcher2.extensions.model.ExtensionSettingSchemaEntry
import de.mm20.launcher2.extensions.model.InstalledExtensionRecord
import de.mm20.launcher2.extensions.model.SettingFieldType
import de.mm20.launcher2.extensions.settings.ContactAliasEntry
import de.mm20.launcher2.extensions.settings.ContactAliasMapCodec
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import de.mm20.launcher2.ui.R
import de.mm20.launcher2.ui.component.preferences.Preference
import de.mm20.launcher2.ui.component.preferences.PreferenceCategory
import de.mm20.launcher2.ui.component.preferences.PreferenceScreen
import de.mm20.launcher2.ui.component.preferences.SwitchPreference
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import org.koin.compose.koinInject
import java.util.Locale

@Serializable
data class ExtensionConfigRoute(val extensionId: String) : NavKey

data class PickedContactData(
    val contactId: String,
    val lookupKey: String,
    val displayName: String,
    val phones: List<String>,
)

internal fun resolvePickedContact(context: Context, contactUri: Uri): PickedContactData? {
    val projection = arrayOf(
        ContactsContract.Contacts._ID,
        ContactsContract.Contacts.LOOKUP_KEY,
        ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
    )
    return context.contentResolver.query(contactUri, projection, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val id = cursor.getString(0).orEmpty()
        val lookupKey = cursor.getString(1).orEmpty()
        val displayName = cursor.getString(2).orEmpty().ifBlank { id }
        val phones = mutableListOf<String>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(id),
            null,
        )?.use { phoneCursor ->
            while (phoneCursor.moveToNext()) {
                val number = phoneCursor.getString(0)?.trim()
                if (!number.isNullOrEmpty() && number !in phones) {
                    phones.add(number)
                }
            }
        }
        PickedContactData(
            contactId = id,
            lookupKey = lookupKey,
            displayName = displayName,
            phones = phones,
        )
    }
}

@Composable
fun ExtensionSettingsScreen(extensionId: String) {
    val registry = koinInject<ExtensionRegistry>()
    val settingsStore = koinInject<ExtensionSettingsStore>()
    val extensions by registry.extensions.collectAsState()
    val record = remember(extensions, extensionId) {
        extensions.firstOrNull { it.id == extensionId }
    }
    var refreshTick by remember { mutableIntStateOf(0) }
    val values = remember(record, refreshTick) {
        if (record != null) {
            settingsStore.getMergedSettings(record.id, record.manifest)
        } else {
            JsonObject(emptyMap())
        }
    }

    val title = if (record != null) {
        stringResource(ExtensionsR.string.extensions_config_title, record.manifest.name)
    } else {
        stringResource(R.string.preference_screen_extensions)
    }

    PreferenceScreen(title = { Text(title) }) {
        item {
            if (record == null) {
                Text(
                    text = stringResource(ExtensionsR.string.extensions_config_not_installed),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else if (record.manifest.settingsSchema.isEmpty()) {
                Text(
                    text = stringResource(ExtensionsR.string.extensions_config_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp),
                )
            } else {
                PreferenceCategory {
                    ExtensionSettingsSchemaContent(
                        record = record,
                        values = values,
                        onUpdateValue = { key, value ->
                            val entry = record.manifest.settingsSchema[key] ?: return@ExtensionSettingsSchemaContent
                            settingsStore.updateSettingValidated(record.id, entry, value)
                            refreshTick++
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ExtensionSettingsSchemaContent(
    record: InstalledExtensionRecord,
    values: JsonObject,
    onUpdateValue: (String, JsonElement) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        val entries = record.manifest.settingsSchema.values.toList()
        entries.forEachIndexed { index, entry ->
            if (index > 0) {
                HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp))
            }
            val currentValue = values[entry.key] ?: entry.defaultValue
            when (entry.type) {
                SettingFieldType.BOOLEAN -> BooleanSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.STRING -> StringSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.INTEGER -> IntegerSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.NUMBER -> NumberSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.ENUM -> EnumSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.TIME -> TimeSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.STRING_LIST -> StringListSettingField(entry, currentValue, onUpdateValue)
                SettingFieldType.CONTACT_ALIAS_MAP -> ContactAliasMapSettingField(entry, currentValue, onUpdateValue)
            }
        }
    }
}

@Composable
private fun BooleanSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    val checked = (currentValue as? JsonPrimitive)?.booleanOrNull ?: false
    SwitchPreference(
        title = entry.label,
        summary = entry.description,
        iconPadding = false,
        value = checked,
        onValueChanged = { next ->
            onUpdateValue(entry.key, JsonPrimitive(next))
        },
    )
}

@Composable
private fun StringSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val value = (currentValue as? JsonPrimitive)?.contentOrNull.orEmpty()
    val notSet = stringResource(ExtensionsR.string.extensions_config_not_set)
    Preference(
        title = entry.label,
        summary = value.ifBlank { entry.description ?: notSet },
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        var draft by remember(value) { mutableStateOf(value) }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!entry.description.isNullOrBlank()) {
                        Text(entry.description!!, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateValue(entry.key, JsonPrimitive(draft))
                        open = false
                    }
                ) {
                    Text(stringResource(ExtensionsR.string.extensions_config_save))
                }
            },
        )
    }
}

@Composable
private fun IntegerSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val currentInt = (currentValue as? JsonPrimitive)?.intOrNull
    val summary = currentInt?.toString()
        ?: entry.description
        ?: stringResource(ExtensionsR.string.extensions_config_not_set)
    Preference(
        title = entry.label,
        summary = summary,
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        var draft by remember(currentInt) { mutableStateOf(currentInt?.toString().orEmpty()) }
        var errorText by remember { mutableStateOf<String?>(null) }
        val invalidInt = stringResource(ExtensionsR.string.extensions_config_invalid_integer)
        val invalidRange = stringResource(ExtensionsR.string.extensions_config_invalid_range)
        val rangeHint = formatRangeHint(entry.min, entry.max)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!entry.description.isNullOrBlank()) {
                        Text(entry.description!!, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            errorText = null
                        },
                        isError = errorText != null,
                        supportingText = {
                            Text(errorText ?: rangeHint)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = draft.trim().toIntOrNull()
                        when {
                            parsed == null -> errorText = invalidInt
                            entry.min != null && parsed < entry.min!! -> errorText = invalidRange
                            entry.max != null && parsed > entry.max!! -> errorText = invalidRange
                            else -> {
                                onUpdateValue(entry.key, JsonPrimitive(parsed))
                                open = false
                            }
                        }
                    }
                ) {
                    Text(stringResource(ExtensionsR.string.extensions_config_save))
                }
            },
        )
    }
}

@Composable
private fun NumberSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val currentNum = (currentValue as? JsonPrimitive)?.doubleOrNull
    val summary = currentNum?.toString()
        ?: entry.description
        ?: stringResource(ExtensionsR.string.extensions_config_not_set)
    Preference(
        title = entry.label,
        summary = summary,
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        var draft by remember(currentNum) { mutableStateOf(currentNum?.toString().orEmpty()) }
        var errorText by remember { mutableStateOf<String?>(null) }
        val invalidNum = stringResource(ExtensionsR.string.extensions_config_invalid_number)
        val invalidRange = stringResource(ExtensionsR.string.extensions_config_invalid_range)
        val rangeHint = formatRangeHint(entry.min, entry.max)
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!entry.description.isNullOrBlank()) {
                        Text(entry.description!!, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            draft = it
                            errorText = null
                        },
                        isError = errorText != null,
                        supportingText = {
                            Text(errorText ?: rangeHint)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val parsed = draft.trim().replace(',', '.').toDoubleOrNull()
                        when {
                            parsed == null || !parsed.isFinite() -> errorText = invalidNum
                            entry.min != null && parsed < entry.min!! -> errorText = invalidRange
                            entry.max != null && parsed > entry.max!! -> errorText = invalidRange
                            else -> {
                                onUpdateValue(entry.key, JsonPrimitive(parsed))
                                open = false
                            }
                        }
                    }
                ) {
                    Text(stringResource(ExtensionsR.string.extensions_config_save))
                }
            },
        )
    }
}

@Composable
private fun EnumSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val selectedValue = (currentValue as? JsonPrimitive)?.contentOrNull
    val selectedLabel = entry.options.firstOrNull { it.value == selectedValue }?.label
        ?: selectedValue
        ?: stringResource(ExtensionsR.string.extensions_config_not_set)
    Preference(
        title = entry.label,
        summary = selectedLabel,
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    for (option in entry.options) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onUpdateValue(entry.key, JsonPrimitive(option.value))
                                    open = false
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = option.value == selectedValue,
                                onClick = {
                                    onUpdateValue(entry.key, JsonPrimitive(option.value))
                                    open = false
                                },
                            )
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_close))
                }
            },
        )
    }
}

@Composable
private fun TimeSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val raw = (currentValue as? JsonPrimitive)?.contentOrNull ?: "09:00"
    val parts = raw.split(':')
    val initHour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 9
    val initMinute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0

    Preference(
        title = entry.label,
        summary = String.format(Locale.ROOT, "%02d:%02d", initHour, initMinute),
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        val state = rememberTimePickerState(
            initialHour = initHour,
            initialMinute = initMinute,
            is24Hour = true,
        )
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TimePicker(state = state)
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val formatted = String.format(Locale.ROOT, "%02d:%02d", state.hour, state.minute)
                        onUpdateValue(entry.key, JsonPrimitive(formatted))
                        open = false
                    }
                ) {
                    Text(stringResource(ExtensionsR.string.extensions_config_save))
                }
            },
        )
    }
}

@Composable
private fun StringListSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val items = (currentValue as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        .orEmpty()
    val summary = when (items.size) {
        0 -> stringResource(ExtensionsR.string.extensions_config_list_empty)
        1 -> stringResource(ExtensionsR.string.extensions_config_list_count_one, 1)
        else -> stringResource(ExtensionsR.string.extensions_config_list_count_many, items.size)
    }
    Preference(
        title = entry.label,
        summary = summary,
        iconPadding = false,
        onClick = { open = true },
    )
    if (open) {
        var draftList by remember(items) { mutableStateOf(items) }
        var newItem by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(entry.label) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (!entry.description.isNullOrBlank()) {
                        Text(entry.description!!, style = MaterialTheme.typography.bodySmall)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newItem,
                            onValueChange = { newItem = it },
                            placeholder = {
                                Text(stringResource(ExtensionsR.string.extensions_config_list_add_placeholder))
                            },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = {
                                val trimmed = newItem.trim()
                                if (trimmed.isNotEmpty()) {
                                    draftList = draftList + trimmed
                                    newItem = ""
                                }
                            }
                        ) {
                            Text(stringResource(ExtensionsR.string.extensions_config_add))
                        }
                    }
                    if (draftList.isEmpty()) {
                        Text(
                            text = stringResource(ExtensionsR.string.extensions_config_list_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        draftList.forEachIndexed { idx, value ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = {
                                        draftList = draftList.toMutableList().also { it.removeAt(idx) }
                                    }
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.delete_24px),
                                        contentDescription = stringResource(ExtensionsR.string.extensions_remove_button),
                                    )
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { open = false }) {
                    Text(stringResource(ExtensionsR.string.extensions_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateValue(entry.key, JsonArray(draftList.map(::JsonPrimitive)))
                        open = false
                    }
                ) {
                    Text(stringResource(ExtensionsR.string.extensions_config_save))
                }
            },
        )
    }
}

@Composable
private fun ContactAliasMapSettingField(
    entry: ExtensionSettingSchemaEntry,
    currentValue: JsonElement?,
    onUpdateValue: (String, JsonElement) -> Unit,
) {
    val context = LocalContext.current
    val aliases = remember(currentValue) { ContactAliasMapCodec.decode(currentValue) }

    var pendingContact by remember { mutableStateOf<PickedContactData?>(null) }
    var editingExistingAlias by remember { mutableStateOf<Pair<String, ContactAliasEntry>?>(null) }
    var infoMessage by remember { mutableStateOf<String?>(null) }

    val noPhoneMsg = stringResource(ExtensionsR.string.extensions_alias_no_phone)
    val permDeniedMsg = stringResource(ExtensionsR.string.extensions_alias_permission_denied)

    val pickContactLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact(),
        onResult = { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            val picked = resolvePickedContact(context, uri)
            if (picked == null || picked.phones.isEmpty()) {
                infoMessage = noPhoneMsg
            } else {
                pendingContact = picked
            }
        },
    )

    val requestContactsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { granted ->
            if (granted) {
                pickContactLauncher.launch(null)
            } else {
                infoMessage = permDeniedMsg
            }
        },
    )

    fun startAddAliasFlow() {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS,
        ) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            pickContactLauncher.launch(null)
        } else {
            requestContactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = entry.label, style = MaterialTheme.typography.titleMedium)
        if (!entry.description.isNullOrBlank()) {
            Text(
                text = entry.description!!,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (aliases.isEmpty()) {
            Text(
                text = stringResource(ExtensionsR.string.extensions_alias_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            aliases.forEach { (alias, aliasEntry) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "@$alias → ${aliasEntry.displayName}",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(
                            text = aliasEntry.phone,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { editingExistingAlias = alias to aliasEntry }) {
                        Icon(
                            painter = painterResource(R.drawable.edit_24px),
                            contentDescription = stringResource(ExtensionsR.string.extensions_config_edit),
                        )
                    }
                    IconButton(
                        onClick = {
                            val next = ContactAliasMapCodec.remove(aliases, alias)
                            onUpdateValue(entry.key, ContactAliasMapCodec.encode(next))
                        }
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.delete_24px),
                            contentDescription = stringResource(ExtensionsR.string.extensions_remove_button),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }

        OutlinedButton(onClick = { startAddAliasFlow() }) {
            Icon(
                painter = painterResource(R.drawable.add_20px),
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(stringResource(ExtensionsR.string.extensions_alias_add_button))
        }
    }

    pendingContact?.let { picked ->
        AliasEditorDialog(
            initialAlias = "",
            displayName = picked.displayName,
            phones = picked.phones,
            initialPhone = picked.phones.first(),
            onDismiss = { pendingContact = null },
            onSave = { alias, selectedPhone ->
                val updated = ContactAliasMapCodec.upsert(
                    current = aliases,
                    rawAlias = alias,
                    entry = ContactAliasEntry(
                        contactId = picked.contactId,
                        lookupKey = picked.lookupKey,
                        displayName = picked.displayName,
                        phone = selectedPhone,
                    ),
                )
                onUpdateValue(entry.key, ContactAliasMapCodec.encode(updated))
                pendingContact = null
            },
        )
    }

    editingExistingAlias?.let { (oldAlias, oldEntry) ->
        AliasEditorDialog(
            initialAlias = oldAlias,
            displayName = oldEntry.displayName,
            phones = listOf(oldEntry.phone),
            initialPhone = oldEntry.phone,
            onDismiss = { editingExistingAlias = null },
            onSave = { newAlias, selectedPhone ->
                val withoutOld = ContactAliasMapCodec.remove(aliases, oldAlias)
                val updated = ContactAliasMapCodec.upsert(
                    current = withoutOld,
                    rawAlias = newAlias,
                    entry = oldEntry.copy(phone = selectedPhone),
                )
                onUpdateValue(entry.key, ContactAliasMapCodec.encode(updated))
                editingExistingAlias = null
            },
        )
    }

    infoMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { infoMessage = null },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { infoMessage = null }) {
                    Text(stringResource(ExtensionsR.string.extensions_ok))
                }
            },
        )
    }
}

@Composable
private fun AliasEditorDialog(
    initialAlias: String,
    displayName: String,
    phones: List<String>,
    initialPhone: String,
    onDismiss: () -> Unit,
    onSave: (alias: String, phone: String) -> Unit,
) {
    var aliasDraft by remember(initialAlias) { mutableStateOf(initialAlias) }
    var selectedPhone by remember(initialPhone) { mutableStateOf(initialPhone) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val invalidAlias = stringResource(ExtensionsR.string.extensions_alias_invalid)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(ExtensionsR.string.extensions_alias_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(text = displayName, style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = aliasDraft,
                    onValueChange = {
                        aliasDraft = it
                        errorText = null
                    },
                    label = { Text(stringResource(ExtensionsR.string.extensions_alias_input_label)) },
                    isError = errorText != null,
                    supportingText = errorText?.let { err -> { Text(err) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (phones.size > 1) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(ExtensionsR.string.extensions_alias_phone_label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    for (phone in phones) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedPhone = phone }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedPhone == phone,
                                onClick = { selectedPhone = phone },
                            )
                            Text(
                                text = phone,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(start = 8.dp),
                            )
                        }
                    }
                } else {
                    Text(
                        text = selectedPhone,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(ExtensionsR.string.extensions_cancel))
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val normalized = try {
                        ContactAliasMapCodec.normalizeAlias(aliasDraft)
                    } catch (_: IllegalArgumentException) {
                        errorText = invalidAlias
                        return@TextButton
                    }
                    onSave(normalized, selectedPhone)
                }
            ) {
                Text(stringResource(ExtensionsR.string.extensions_config_save))
            }
        },
    )
}

@Composable
private fun formatRangeHint(min: Double?, max: Double?): String = when {
    min != null && max != null -> stringResource(
        ExtensionsR.string.extensions_config_range_hint,
        formatBound(min),
        formatBound(max),
    )
    min != null -> stringResource(ExtensionsR.string.extensions_config_min_hint, formatBound(min))
    max != null -> stringResource(ExtensionsR.string.extensions_config_max_hint, formatBound(max))
    else -> ""
}

private fun formatBound(value: Double): String =
    if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
