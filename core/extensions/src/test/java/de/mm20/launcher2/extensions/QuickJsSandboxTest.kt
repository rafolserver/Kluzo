package de.mm20.launcher2.extensions

import de.mm20.launcher2.extensions.kpack.KpackParser
import de.mm20.launcher2.extensions.runtime.ExtensionBridgeBundle
import de.mm20.launcher2.extensions.runtime.ExtensionExecutionResult
import de.mm20.launcher2.extensions.runtime.ExtensionSandboxEngine
import de.mm20.launcher2.extensions.runtime.ExtensionToastSink
import de.mm20.launcher2.extensions.runtime.SandboxConfig
import de.mm20.launcher2.extensions.security.CapabilityGate
import de.mm20.launcher2.extensions.security.SignatureChecker
import de.mm20.launcher2.extensions.storage.ExtensionPrivateStorage
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import de.mm20.launcher2.extensions.storage.ExtensionSettingsStore
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class QuickJsSandboxTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val parser = KpackParser()

    private class MutableClock(private var current: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
        override fun instant(): Instant = current
        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }
    }

    private fun createEngine(
        clock: MutableClock = MutableClock(Instant.parse("2027-01-02T01:30:00Z")),
        zoneId: ZoneId = ZoneId.of("America/Sao_Paulo"),
        toasts: MutableList<Pair<String, String>> = mutableListOf(),
        config: SandboxConfig = SandboxConfig(
            executionTimeoutMs = 250L,
            heapLimitBytes = 8L * 1024L * 1024L,
            idleTimeoutMs = 10_000L,
        ),
    ): Triple<ExtensionRegistry, ExtensionSandboxEngine, ExtensionPrivateStorage> {
        val registry = ExtensionRegistry(tempFolder.newFolder("sandbox-${System.nanoTime()}"), clock)
        val sig = object : SignatureChecker {
            override fun resolveProviderPackage(authority: String): String? = null
            override fun hasSignatureMatch(targetPackage: String): Boolean = false
        }
        val gate = CapabilityGate(registry, sig)
        val storage = ExtensionPrivateStorage(registry, gate)
        val settings = ExtensionSettingsStore(registry)
        val toastSink = object : ExtensionToastSink {
            override fun showToast(extensionId: String, message: String) {
                toasts.add(extensionId to message)
            }
        }
        val engine = ExtensionSandboxEngine(
            registry = registry,
            capabilityGate = gate,
            privateStorage = storage,
            settingsStore = settings,
            bridges = ExtensionBridgeBundle(toastSink = toastSink),
            config = config,
            clock = clock,
            zoneIdProvider = { zoneId },
        )
        return Triple(registry, engine, storage)
    }

    @Test
    fun `exposes default helpers without extra capabilities and handles local timezone correctly`() = runTest {
        val toasts = mutableListOf<Pair<String, String>>()
        val (registry, engine, _) = createEngine(
            clock = MutableClock(Instant.parse("2027-01-02T01:30:00Z")),
            zoneId = ZoneId.of("America/Sao_Paulo"),
            toasts = toasts,
        )
        try {
            val manifest = """
                {
                  "schemaVersion": 1,
                  "engineApiVersion": 1,
                  "id": "com.rafol.kluzo.helpers",
                  "name": "Helpers",
                  "version": "1.0.0",
                  "capabilities": [],
                  "settingsSchema": {
                    "goal": { "type": "integer", "label": "Goal", "default": 2500 }
                  }
                }
            """.trimIndent()
            val js = """
                export function render(state, ctx) {
                  ctx.ui.toast("hello\nworld");
                  return {
                    now: ctx.now(),
                    localDate: ctx.localDate(),
                    offset: ctx.timezoneOffsetMin,
                    goal: ctx.settings.goal,
                    hostLeaked: typeof globalThis.__kluzo_host,
                    fetchType: typeof globalThis.fetch,
                    xhrType: typeof globalThis.XMLHttpRequest,
                    wsType: typeof globalThis.WebSocket,
                    osType: typeof globalThis.os,
                    stdType: typeof globalThis.std,
                    fsType: typeof globalThis.fs,
                    requireType: typeof globalThis.require,
                    processType: typeof globalThis.process,
                    javaType: typeof globalThis.Java,
                    packagesType: typeof globalThis.Packages,
                  };
                }
            """.trimIndent()
            install(registry, manifest, js)

            val res = engine.render("com.rafol.kluzo.helpers") as ExtensionExecutionResult.Success
            val obj = res.value.jsonObject
            assertEquals("2027-01-02T01:30:00Z", obj["now"]?.jsonPrimitive?.content)
            // 01:30 UTC in Sao Paulo (UTC-3) is still 2027-01-01 at 22:30!
            assertEquals("2027-01-01", obj["localDate"]?.jsonPrimitive?.content)
            assertEquals(-180, obj["offset"]?.jsonPrimitive?.int)
            assertEquals(2500, obj["goal"]?.jsonPrimitive?.int)

            for (globalKey in listOf(
                "hostLeaked", "fetchType", "xhrType", "wsType", "osType",
                "stdType", "fsType", "requireType", "processType", "javaType", "packagesType",
            )) {
                assertEquals("Expected $globalKey to be undefined", "undefined", obj[globalKey]?.jsonPrimitive?.content)
            }
            assertEquals(listOf("com.rafol.kluzo.helpers" to "hello world"), toasts)
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `blocks direct access to randomized host bridge object without closure secret`() = runTest {
        val (registry, engine, _) = createEngine()
        try {
            val js = """
                export function render() {
                  const key = Object.getOwnPropertyNames(globalThis).find(k => k.startsWith("__kluzo_host_"));
                  if (!key) return { blocked: true };
                  try {
                    globalThis[key].takeHostSecret();
                    return { blocked: false, step: "secret" };
                  } catch (e) {
                    // expected
                  }
                  try {
                    globalThis[key].now("wrong-secret");
                    return { blocked: false, step: "now" };
                  } catch (e) {
                    return { blocked: true, caught: true };
                  }
                }
            """.trimIndent()
            install(registry, minimalManifest("com.rafol.kluzo.probe", "Probe"), js)

            val res = engine.render("com.rafol.kluzo.probe") as ExtensionExecutionResult.Success
            assertEquals("true", res.value.jsonObject["blocked"]?.jsonPrimitive?.content)
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `isolates contexts per extensionId and recycles idle contexts`() = runTest {
        val clock = MutableClock(Instant.parse("2027-01-02T12:00:00Z"))
        val (registry, engine, _) = createEngine(
            clock = clock,
            config = SandboxConfig(executionTimeoutMs = 250L, heapLimitBytes = 8L * 1024L * 1024L, idleTimeoutMs = 5_000L),
        )
        try {
            val jsA = """
                let count = 0;
                export function render() { count += 1; return { id: "a", count }; }
            """.trimIndent()
            val jsB = """
                let count = 10;
                export function render() { count += 1; return { id: "b", count }; }
            """.trimIndent()
            install(registry, minimalManifest("com.rafol.kluzo.exta", "A"), jsA)
            install(registry, minimalManifest("com.rafol.kluzo.extb", "B"), jsB)

            val r1 = (engine.render("com.rafol.kluzo.exta") as ExtensionExecutionResult.Success).value.jsonObject
            val r2 = (engine.render("com.rafol.kluzo.extb") as ExtensionExecutionResult.Success).value.jsonObject
            val r3 = (engine.render("com.rafol.kluzo.exta") as ExtensionExecutionResult.Success).value.jsonObject
            assertEquals(1, r1["count"]?.jsonPrimitive?.int)
            assertEquals(11, r2["count"]?.jsonPrimitive?.int)
            assertEquals(2, r3["count"]?.jsonPrimitive?.int)
            assertEquals(2, engine.activeContextCount)

            clock.advanceSeconds(10)
            val recycled = engine.recycleIdleContexts()
            assertEquals(2, recycled)
            assertEquals(0, engine.activeContextCount)

            val r4 = (engine.render("com.rafol.kluzo.exta") as ExtensionExecutionResult.Success).value.jsonObject
            assertEquals(1, r4["count"]?.jsonPrimitive?.int)
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `interrupts infinite loop at 250ms timeout`() = runTest {
        val (registry, engine, _) = createEngine()
        try {
            val js = """
                export function render() {
                  while (true) {}
                }
            """.trimIndent()
            install(registry, minimalManifest("com.rafol.kluzo.loop", "Loop"), js)

            val startNs = System.nanoTime()
            val res = engine.render("com.rafol.kluzo.loop")
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L

            assertTrue("Expected Timeout, got $res", res is ExtensionExecutionResult.Timeout)
            assertTrue("Expected interrupt well within 2000ms, took ${elapsedMs}ms", elapsedMs < 2_000L)
            assertFalse(engine.hasActiveContext("com.rafol.kluzo.loop"))
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `enforces 8MB heap limit and recovers on next invocation`() = runTest {
        val (registry, engine, _) = createEngine(
            config = SandboxConfig(
                executionTimeoutMs = 1_000L,
                heapLimitBytes = 8L * 1024L * 1024L,
            ),
        )
        try {
            val js = """
                export function onEvent(event) {
                  if (event === "oom") {
                    const chunks = [];
                    while (true) {
                      chunks.push("x".repeat(256 * 1024));
                    }
                  }
                  return { recovered: true };
                }
            """.trimIndent()
            install(registry, minimalManifest("com.rafol.kluzo.oom", "OOM"), js)

            val oomResult = engine.onEvent("com.rafol.kluzo.oom", "oom")
            assertTrue("Expected OutOfMemory, got $oomResult", oomResult is ExtensionExecutionResult.OutOfMemory)

            val okResult = engine.onEvent("com.rafol.kluzo.oom", "ok") as ExtensionExecutionResult.Success
            assertEquals(true, okResult.value.jsonObject["recovered"]?.jsonPrimitive?.content?.toBoolean())
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `capability gate blocks undeclared bridge call and allows approved storage`() = runTest {
        val (registry, engine, _) = createEngine()
        try {
            val manifest = """
                {
                  "schemaVersion": 1,
                  "engineApiVersion": 1,
                  "id": "com.rafol.kluzo.gated",
                  "name": "Gated",
                  "version": "1.0.0",
                  "capabilities": [
                    { "type": "storage:self", "reason": "Salvar contador local." }
                  ]
                }
            """.trimIndent()
            val js = """
                export function onEvent(event, payload, state, ctx) {
                  if (event === "steal_contacts") {
                    return ctx.contacts.search("ana", 5);
                  }
                  if (event === "save") {
                    ctx.storage.set("count", payload.n);
                    return { saved: ctx.storage.get("count") };
                  }
                  return null;
                }
                export function onQuery(query, match, state, ctx) {
                  return [{ id: "q1", title: match[1] }];
                }
                export function onCommandAction(event, payload, state, ctx) {
                  return { action: event, ok: true };
                }
                export function onTermuxResult(requestId, result, state, ctx) {
                  return { requestId, exitCode: result.exitCode };
                }
            """.trimIndent()
            install(registry, manifest, js)

            val denied = engine.onEvent("com.rafol.kluzo.gated", "steal_contacts")
            assertTrue("Expected SecurityDenied, got $denied", denied is ExtensionExecutionResult.SecurityDenied)

            val saved = engine.onEvent(
                "com.rafol.kluzo.gated",
                "save",
                JsonObject(mapOf("n" to JsonPrimitive(7))),
            ) as ExtensionExecutionResult.Success
            assertEquals(7, saved.value.jsonObject["saved"]?.jsonPrimitive?.int)

            val queryRes = engine.onQuery("com.rafol.kluzo.gated", "agua 300", listOf("agua 300", "300"))
                as ExtensionExecutionResult.Success
            assertEquals("300", (queryRes.value as JsonArray)[0].jsonObject["title"]?.jsonPrimitive?.content)

            val cmdRes = engine.onCommandAction("com.rafol.kluzo.gated", "add")
                as ExtensionExecutionResult.Success
            assertEquals("add", cmdRes.value.jsonObject["action"]?.jsonPrimitive?.content)

            val termuxRes = engine.onTermuxResult(
                "com.rafol.kluzo.gated",
                "req-1",
                JsonObject(mapOf("exitCode" to JsonPrimitive(0))),
            ) as ExtensionExecutionResult.Success
            assertEquals("req-1", termuxRes.value.jsonObject["requestId"]?.jsonPrimitive?.content)
        } finally {
            engine.closeAll()
        }
    }

    @Test
    fun `tampered file on disk is blocked before loading into quickjs`() = runTest {
        val (registry, engine, _) = createEngine()
        try {
            install(
                registry,
                minimalManifest("com.rafol.kluzo.tamper", "Tamper"),
                "export function render() { return { ok: true }; }",
            )
            File(registry.packageDir("com.rafol.kluzo.tamper"), "main.js")
                .writeText("export function render() { return { hacked: true }; }")

            val res = engine.render("com.rafol.kluzo.tamper")
            assertTrue("Expected IntegrityFailed, got $res", res is ExtensionExecutionResult.IntegrityFailed)
            assertFalse(registry.getRecord("com.rafol.kluzo.tamper")!!.enabled)
            assertTrue(registry.getRecord("com.rafol.kluzo.tamper")!!.needsReapproval)
        } finally {
            engine.closeAll()
        }
    }

    private fun minimalManifest(id: String, name: String): String = """
        {
          "schemaVersion": 1,
          "engineApiVersion": 1,
          "id": "$id",
          "name": "$name",
          "version": "1.0.0",
          "capabilities": []
        }
    """.trimIndent()

    private fun install(registry: ExtensionRegistry, manifestJson: String, mainJs: String) {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifestJson.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("main.js"))
            zip.write(mainJs.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        val parsed = parser.parse(ByteArrayInputStream(baos.toByteArray()))
        registry.installApproved(parsed)
    }
}
