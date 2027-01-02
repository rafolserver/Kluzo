package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.manifest.ManifestValidator
import de.mm20.launcher2.extensions.model.ExtensionCapability
import de.mm20.launcher2.extensions.model.InvalidManifestException
import de.mm20.launcher2.extensions.model.SettingFieldType
import de.mm20.launcher2.extensions.model.UnsupportedEngineApiException
import de.mm20.launcher2.extensions.model.UnsupportedSchemaVersionException
import de.mm20.launcher2.services.shizuku.ShizukuPackageAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManifestValidatorTest {

    @Test
    fun `validates water example manifest from architecture spec`() {
        val json = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.agua",
              "name": "Água",
              "version": "1.0.0",
              "description": "Controle diário de hidratação com meta, histórico de 7 dias e lembretes locais.",
              "capabilities": [
                {
                  "type": "storage:self",
                  "reason": "Salvar localmente os copos registrados por dia e o histórico da semana."
                },
                {
                  "type": "notifications:local",
                  "reason": "Enviar lembretes locais no intervalo configurado quando a meta ainda não foi atingida."
                }
              ],
              "settingsSchema": {
                "dailyGoalMl": { "type": "integer", "label": "Meta diária (ml)", "default": 2500, "min": 500, "max": 8000 },
                "reminderEnabled": { "type": "boolean", "label": "Lembretes locais", "default": true },
                "reminderIntervalMin": { "type": "integer", "label": "Intervalo (min)", "default": 90, "min": 15, "max": 360 }
              },
              "widget": {
                "label": "Água",
                "defaultHeightDp": 168,
                "refreshOnResume": true
              },
              "commands": [
                {
                  "id": "agua_add",
                  "prefix": "agua",
                  "pattern": "^agua\\s+(\\d{1,4})$",
                  "description": "Registrar ingestão rápida (ex.: agua 300)"
                }
              ]
            }
        """.trimIndent()

        val manifest = ManifestValidator.parseAndValidate(json)
        assertEquals("com.rafol.kluzo.agua", manifest.id)
        assertEquals(2, manifest.capabilities.size)
        assertEquals(3, manifest.settingsSchema.size)
        assertEquals(1, manifest.commands.size)
        assertEquals(168, manifest.widget?.defaultHeightDp)
    }

    @Test
    fun `validates whatsapp quick example manifest from architecture spec`() {
        val json = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.whatsapp_quick",
              "name": "WhatsApp Rápido",
              "version": "1.0.0",
              "description": "Digitar @apelido: mensagem na busca abre a conversa exata no WhatsApp com o texto preenchido.",
              "capabilities": [
                {
                  "type": "storage:self",
                  "reason": "Armazenar seus apelidos curtos vinculados aos contatos escolhidos."
                },
                {
                  "type": "contacts:read",
                  "reason": "Buscar contatos locais quando o nome após @ não estiver cadastrado nos apelidos."
                },
                {
                  "type": "intent:open",
                  "packages": ["com.whatsapp", "com.whatsapp.w4b"],
                  "schemes": ["https", "whatsapp"],
                  "reason": "Abrir a conversa do contato diretamente no WhatsApp com a mensagem preenchida."
                }
              ],
              "settingsSchema": {
                "aliases": {
                  "type": "contact_alias_map",
                  "label": "Apelidos rápidos",
                  "description": "Associe abreviações curtas (ex.: m, ana, tr) a um contato e número específico."
                },
                "targetPackage": {
                  "type": "enum",
                  "label": "App alvo",
                  "default": "com.whatsapp",
                  "options": [
                    { "value": "com.whatsapp", "label": "WhatsApp" },
                    { "value": "com.whatsapp.w4b", "label": "WhatsApp Business" }
                  ]
                }
              },
              "commands": [
                {
                  "id": "wa_quick",
                  "prefix": "@",
                  "pattern": "^@([^:]{1,40}):\\s*(.+)$",
                  "description": "Abrir conversa no WhatsApp (@apelido: mensagem)"
                }
              ]
            }
        """.trimIndent()

        val manifest = ManifestValidator.parseAndValidate(json)
        assertEquals(SettingFieldType.CONTACT_ALIAS_MAP, manifest.settingsSchema["aliases"]?.type)
        val intentCap = manifest.capabilities.filterIsInstance<ExtensionCapability.IntentOpen>().single()
        assertEquals(listOf("com.whatsapp", "com.whatsapp.w4b"), intentCap.packages)
        assertEquals(listOf("https", "whatsapp"), intentCap.schemes)
    }

    @Test
    fun `validates all privileged capabilities and canonicalizes scopes`() {
        val json = """
            {
              "schemaVersion": 1,
              "engineApiVersion": 1,
              "id": "com.rafol.kluzo.admin",
              "name": "Admin",
              "version": "1.2.3",
              "capabilities": [
                { "type": "calendar:read", "reason": "Ler agenda local do dia." },
                { "type": "termux:run", "scripts": ["backup.sh", "status.py"], "allowBackground": true, "reason": "Executar scripts privados locais." },
                { "type": "shizuku:activity", "components": ["com.example.app/.HiddenActivity"], "reason": "Abrir tela oculta aprovada." },
                { "type": "shizuku:package_control", "actions": ["suspend", "force_stop"], "packages": ["com.example.app"], "reason": "Pausar app escolhido." },
                { "type": "app_provider:read", "authorities": ["com.rafol.notes.provider"], "reason": "Ler notas do próprio app assinado." },
                { "type": "app_provider:action", "authorities": ["com.rafol.notes.provider"], "reason": "Executar ação no app próprio assinado." }
              ]
            }
        """.trimIndent()

        val manifest = ManifestValidator.parseAndValidate(json)
        val szAct = manifest.capabilities.filterIsInstance<ExtensionCapability.ShizukuActivity>().single()
        assertEquals(listOf("com.example.app/com.example.app.HiddenActivity"), szAct.components)
        val szPkg = manifest.capabilities.filterIsInstance<ExtensionCapability.ShizukuPackageControl>().single()
        assertTrue(ShizukuPackageAction.SUSPEND in szPkg.actions)
        assertTrue(ShizukuPackageAction.FORCE_STOP in szPkg.actions)
    }

    @Test(expected = UnsupportedSchemaVersionException::class)
    fun `rejects unsupported schemaVersion`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":2,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0"}"""
        )
    }

    @Test(expected = UnsupportedEngineApiException::class)
    fun `rejects future engineApiVersion`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":2,"id":"com.a.b","name":"X","version":"1.0.0"}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects unknown root field`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","network":true}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects capability without reason`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"storage:self"}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects capability with short blank reason`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"storage:self","reason":"  "}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects duplicate capability`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"storage:self","reason":"Primeira razão."},{"type":"storage:self","reason":"Segunda razão."}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects forbidden javascript uri scheme in intent open`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"intent:open","packages":["com.whatsapp"],"schemes":["javascript"],"reason":"Teste inválido."}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects path traversal in termux script name`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"termux:run","scripts":["../evil.sh"],"reason":"Teste inválido."}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects unknown shizuku package control action`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"shizuku:package_control","actions":["uninstall"],"packages":["com.example.a"],"reason":"Teste inválido."}]}"""
        )
    }

    @Test(expected = InvalidManifestException::class)
    fun `rejects empty app provider authorities`() {
        ManifestValidator.parseAndValidate(
            """{"schemaVersion":1,"engineApiVersion":1,"id":"com.a.b","name":"X","version":"1.0.0","capabilities":[{"type":"app_provider:read","authorities":[],"reason":"Teste inválido."}]}"""
        )
    }
}
