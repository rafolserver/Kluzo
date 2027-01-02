package de.mm20.launcher2.services.termux

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TermuxBridgeTest {

    private class FakeTermuxIntentLauncher(
        var installed: Boolean = true,
        var permissionGranted: Boolean = true,
    ) : TermuxIntentLauncher {
        val launched = mutableListOf<Triple<String, Array<String>, PendingTermuxExecution>>()
        var cancelCalls = 0

        override fun isTermuxInstalled(): Boolean = installed
        override fun hasRunCommandPermission(): Boolean = permissionGranted

        override fun launch(
            scriptPath: String,
            arguments: Array<String>,
            request: TermuxScriptRequest,
            execution: PendingTermuxExecution,
        ): () -> Unit {
            launched.add(Triple(scriptPath, arguments, execution))
            return { cancelCalls++ }
        }
    }

    @Test
    fun validatesScriptNamesAndRejectsTraversalOrInvalidExtensions() {
        assertEquals("backup.sh", TermuxScriptValidator.validateScriptName("backup.sh"))
        assertEquals("sync_v2-test.py", TermuxScriptValidator.validateScriptName("sync_v2-test.py"))
        assertEquals(
            "/data/data/com.termux/files/home/.kluzo-scripts/backup.sh",
            TermuxScriptValidator.resolveScriptPath("backup.sh"),
        )

        val invalid = listOf(
            "",
            "   ",
            "../evil.sh",
            "sub/evil.sh",
            "sub\\evil.sh",
            "a..b.sh",
            ".hidden.sh",
            "script.txt",
            "script.bin",
            "script",
            "script.sh;id",
            "script with space.sh",
            "a".repeat(126) + ".sh",
        )
        for (name in invalid) {
            var threw = false
            try {
                TermuxScriptValidator.validateScriptName(name)
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue("Expected IllegalArgumentException for '$name'", threw)
        }
    }

    @Test
    fun validatesArgumentsLimitsAndNullBytes() {
        val ok = TermuxScriptValidator.validateArguments(listOf("alpha", "beta"))
        assertEquals(listOf("alpha", "beta"), ok.toList())

        var threwNull = false
        try {
            TermuxScriptValidator.validateArguments(listOf("bad\u0000arg"))
        } catch (_: IllegalArgumentException) {
            threwNull = true
        }
        assertTrue(threwNull)

        var threwCount = false
        try {
            TermuxScriptValidator.validateArguments(List(65) { "a" })
        } catch (_: IllegalArgumentException) {
            threwCount = true
        }
        assertTrue(threwCount)

        var threwSize = false
        try {
            TermuxScriptValidator.validateArguments(listOf("x".repeat(TermuxConstants.MAX_ARGUMENTS_TOTAL_BYTES + 1)))
        } catch (_: IllegalArgumentException) {
            threwSize = true
        }
        assertTrue(threwSize)
    }

    @Test
    fun truncatesUtf8OnCodePointBoundariesAt64Kb() {
        val limit = TermuxConstants.MAX_OUTPUT_BYTES
        val exact = "a".repeat(limit)
        val (exactOut, exactCut) = TermuxScriptValidator.truncateUtf8(exact, limit)
        assertFalse(exactCut)
        assertEquals(limit, exactOut.toByteArray(Charsets.UTF_8).size)

        // 4-byte emoji near boundary must not split surrogate pair
        val prefix = "a".repeat(limit - 2)
        val withEmoji = prefix + "💧tail"
        val (emojiOut, emojiCut) = TermuxScriptValidator.truncateUtf8(withEmoji, limit)
        assertTrue(emojiCut)
        assertEquals(limit - 2, emojiOut.toByteArray(Charsets.UTF_8).size)
        assertEquals(prefix, emojiOut)

        // 2-byte Portuguese accented characters must not split mid-sequence
        val accented = "água ".repeat(15_000)
        val (accOut, accCut) = TermuxScriptValidator.truncateUtf8(accented, limit)
        assertTrue(accCut)
        assertTrue(accOut.toByteArray(Charsets.UTF_8).size <= limit)
        // Round-trip UTF-8 must produce the exact same string (no replacement char U+FFFD)
        assertEquals(accOut, String(accOut.toByteArray(Charsets.UTF_8), Charsets.UTF_8))
        assertFalse(accOut.contains('\uFFFD'))
    }

    @Test
    fun registryEnforcesUniqueOneShotTokensAndExpiration() {
        var now = 1_000L
        val registry = TermuxExecutionRegistry(clock = { now })

        val e1 = registry.register("ext", "r1", "a.sh", 5_000L) {}
        val e2 = registry.register("ext", "r2", "a.sh", 5_000L) {}
        assertNotEquals(e1.token, e2.token)
        assertEquals(64, e1.token.length)
        assertNotEquals(e1.requestCode, e2.requestCode)

        // Unknown token rejected
        assertNull(registry.consume("0".repeat(64)))

        // First consume succeeds; replay is rejected
        assertNotNull(registry.consume(e1.token))
        assertNull(registry.consume(e1.token))

        // Expired token rejected
        now = 10_000L
        assertNull(registry.consume(e2.token))
        assertEquals(0, registry.activeCount())
    }

    @Test
    fun bridgeEnforcesAllowlistDeliversResultRejectsReplayAndHandlesTimeout() = runTest {
        var now = 10_000L
        val launcher = FakeTermuxIntentLauncher()
        val registry = TermuxExecutionRegistry(clock = { now })
        val bridge = TermuxBridgeImpl(launcher = launcher, registry = registry, scope = backgroundScope)

        val request = TermuxScriptRequest(
            extensionId = "ext.demo",
            requestId = "req-1",
            scriptName = "status.sh",
            arguments = listOf("--json"),
            timeoutMs = 2_000L,
        )

        // Fail-closed allowlist check
        var threwScript = false
        try {
            bridge.enqueueScript(request, allowedScripts = setOf("other.sh"))
        } catch (_: SecurityException) {
            threwScript = true
        }
        assertTrue(threwScript)

        // Fail-closed background execution check
        var threwBg = false
        try {
            bridge.enqueueScript(request, allowedScripts = setOf("status.sh"), allowBackground = false)
        } catch (_: SecurityException) {
            threwBg = true
        }
        assertTrue(threwBg)
        assertTrue(launcher.launched.isEmpty())

        // Happy path + SharedFlow event + replay protection
        var callbackResult: TermuxCommandResult? = null
        var receivedEvent: TermuxExecutionEvent? = null
        val collectJob = backgroundScope.launch {
            receivedEvent = bridge.results.first()
        }
        runCurrent()

        val dispatch = bridge.enqueueScript(
            request = request,
            allowedScripts = setOf("status.sh"),
            onComplete = { callbackResult = it },
        )
        assertTrue(dispatch is TermuxDispatchResult.Dispatched)
        val (_, _, execution) = launcher.launched.single()

        val parsed = TermuxResultParser.parse(
            exitCode = 0,
            rawStdout = "ok\n",
            rawStderr = "",
            errCode = TermuxConstants.ERR_OK,
            rawErrmsg = "",
        )
        assertTrue(bridge.onResultReceived(execution.token, parsed))
        assertFalse(bridge.onResultReceived(execution.token, parsed))
        runCurrent()

        assertTrue(callbackResult!!.isSuccess)
        assertEquals("ok\n", callbackResult!!.stdout)
        assertEquals("req-1", receivedEvent?.requestId)
        collectJob.cancel()

        // Timeout path expires token and cancels PendingIntent
        var timeoutResult: TermuxCommandResult? = null
        val req2 = request.copy(requestId = "req-2", timeoutMs = 1_500L)
        bridge.enqueueScript(
            request = req2,
            allowedScripts = setOf("status.sh"),
            onComplete = { timeoutResult = it },
        )
        val token2 = launcher.launched.last().third.token
        now += 1_501L
        advanceTimeBy(1_600L)
        runCurrent()

        assertNotNull(timeoutResult)
        assertTrue(timeoutResult!!.timedOut)
        assertEquals(TermuxConstants.ERR_TIMEOUT, timeoutResult!!.errCode)
        assertEquals(1, launcher.cancelCalls)
        assertFalse(bridge.onResultReceived(token2, parsed))
    }
}
