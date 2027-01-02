package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.model.ExtensionSettingSchemaEntry
import de.mm20.launcher2.extensions.model.SettingEnumOption
import de.mm20.launcher2.extensions.model.SettingFieldType
import de.mm20.launcher2.extensions.settings.ContactAliasEntry
import de.mm20.launcher2.extensions.settings.ContactAliasMapCodec
import de.mm20.launcher2.extensions.settings.ExtensionSettingsValidator
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ExtensionSettingsSchemaTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun validatesAll8SettingsSchemaTypes() {
        val stringEntry = ExtensionSettingSchemaEntry("name", SettingFieldType.STRING, "Nome")
        assertEquals(JsonPrimitive("Kluzo"), ExtensionSettingsValidator.validateValue(stringEntry, JsonPrimitive("Kluzo")))

        val intEntry = ExtensionSettingSchemaEntry("goal", SettingFieldType.INTEGER, "Meta", min = 500.0, max = 8000.0)
        assertEquals(JsonPrimitive(2500), ExtensionSettingsValidator.validateValue(intEntry, JsonPrimitive(2500)))
        assertThrowsIllegalArg { ExtensionSettingsValidator.validateValue(intEntry, JsonPrimitive(100)) }
        assertThrowsIllegalArg { ExtensionSettingsValidator.validateValue(intEntry, JsonPrimitive(9000)) }

        val numEntry = ExtensionSettingSchemaEntry("factor", SettingFieldType.NUMBER, "Fator", min = 0.5, max = 2.5)
        assertEquals(JsonPrimitive(1.25), ExtensionSettingsValidator.validateValue(numEntry, JsonPrimitive(1.25)))
        assertThrowsIllegalArg { ExtensionSettingsValidator.validateValue(numEntry, JsonPrimitive(Double.NaN)) }

        val boolEntry = ExtensionSettingSchemaEntry("enabled", SettingFieldType.BOOLEAN, "Ativo")
        assertEquals(JsonPrimitive(true), ExtensionSettingsValidator.validateValue(boolEntry, JsonPrimitive(true)))

        val enumEntry = ExtensionSettingSchemaEntry(
            "pkg",
            SettingFieldType.ENUM,
            "App",
            options = listOf(
                SettingEnumOption("com.whatsapp", "WhatsApp"),
                SettingEnumOption("com.whatsapp.w4b", "WhatsApp Business"),
            ),
        )
        assertEquals(
            JsonPrimitive("com.whatsapp.w4b"),
            ExtensionSettingsValidator.validateValue(enumEntry, JsonPrimitive("com.whatsapp.w4b")),
        )
        assertThrowsIllegalArg { ExtensionSettingsValidator.validateValue(enumEntry, JsonPrimitive("org.other")) }

        val timeEntry = ExtensionSettingSchemaEntry("alarm", SettingFieldType.TIME, "Horário")
        assertEquals(JsonPrimitive("08:30"), ExtensionSettingsValidator.validateValue(timeEntry, JsonPrimitive("08:30")))
        assertThrowsIllegalArg { ExtensionSettingsValidator.validateValue(timeEntry, JsonPrimitive("25:00")) }

        val listEntry = ExtensionSettingSchemaEntry("tags", SettingFieldType.STRING_LIST, "Tags")
        val listVal = JsonArray(listOf(JsonPrimitive("a"), JsonPrimitive("b")))
        assertEquals(listVal, ExtensionSettingsValidator.validateValue(listEntry, listVal))

        val aliasEntry = ExtensionSettingSchemaEntry("aliases", SettingFieldType.CONTACT_ALIAS_MAP, "Apelidos")
        val encoded = ContactAliasMapCodec.encode(
            mapOf(
                "m" to ContactAliasEntry(
                    contactId = "412",
                    lookupKey = "0r412-abc",
                    displayName = "Maria Silva (Mãe)",
                    phone = "5511988887777",
                )
            )
        )
        assertEquals(encoded, ExtensionSettingsValidator.validateValue(aliasEntry, encoded))
        assertThrowsIllegalArg {
            ExtensionSettingsValidator.validateValue(
                aliasEntry,
                JsonObject(
                    mapOf(
                        "m" to JsonObject(mapOf("phone" to JsonPrimitive("123"))),
                        "M" to JsonObject(mapOf("phone" to JsonPrimitive("456"))),
                    )
                ),
            )
        }
    }

    @Test
    fun contactAliasMapCodecUpsertReplacesCaseInsensitiveDuplicatesAndRemoves() {
        val mae = ContactAliasEntry("1", "k1", "Maria", "5511999990001")
        val maeAlt = ContactAliasEntry("1", "k1", "Maria (Celular)", "5511999990002")
        val ana = ContactAliasEntry("2", "k2", "Ana", "5511999990003")

        val step1 = ContactAliasMapCodec.upsert(emptyMap(), "m", mae)
        val step2 = ContactAliasMapCodec.upsert(step1, "M", maeAlt)
        val step3 = ContactAliasMapCodec.upsert(step2, "ana", ana)

        assertEquals(2, step3.size)
        assertEquals("5511999990002", step3["M"]?.phone)
        assertThrowsIllegalArg { ContactAliasMapCodec.normalizeAlias("bad:alias") }

        val decoded = ContactAliasMapCodec.decode(ContactAliasMapCodec.encode(step3))
        assertEquals(step3, decoded)

        val removed = ContactAliasMapCodec.remove(decoded, "m")
        assertEquals(setOf("ana"), removed.keys)
    }

    @Test
    fun settingsStorePersistsAndEmitsChanges() {
        val registry = ExtensionRegistry(tempFolder.newFolder("ext"))
        val store = ExtensionSettingsStore(registry)
        val manifest = ManifestValidator.parseAndValidate(
            """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.test_settings",
              "name": "Settings Test",
              "version": "1.0.0",
              "settingsSchema": {
                "dailyGoalMl": { "type": "integer", "label": "Meta", "default": 2500, "min": 500, "max": 8000 },
                "aliases": { "type": "contact_alias_map", "label": "Apelidos" }
              }
            }
            """.trimIndent()
        )
        registry.extensionDir(manifest.id).mkdirs()

        val initial = store.getMergedSettings(manifest.id, manifest)
        assertEquals(JsonPrimitive(2500), initial["dailyGoalMl"])

        val goalEntry = manifest.settingsSchema.getValue("dailyGoalMl")
        store.updateSettingValidated(manifest.id, goalEntry, JsonPrimitive(3000))

        val aliasEntry = manifest.settingsSchema.getValue("aliases")
        val aliases = ContactAliasMapCodec.encode(
            mapOf("m" to ContactAliasEntry("412", "0r412", "Mãe", "5511988887777"))
        )
        store.updateSettingValidated(manifest.id, aliasEntry, aliases)

        val reloaded = store.getMergedSettings(manifest.id, manifest)
        assertEquals(JsonPrimitive(3000), reloaded["dailyGoalMl"])
        assertEquals("5511988887777", ContactAliasMapCodec.decode(reloaded["aliases"])["m"]?.phone)
    }

    private fun assertThrowsIllegalArg(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue("Expected IllegalArgumentException", threw)
    }
}
