package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.services.extensions.commands.RegexMatchOutcome
import de.mm20.launcher2.services.extensions.commands.SafeRegexMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeRegexMatcherTest {

    @Test
    fun matchesNormalCommandAndExtractsGroups() {
        val outcome = SafeRegexMatcher.match(
            pattern = "^@([^:]{1,40}):\\s*(.+)$",
            input = "@m: lembra da chave",
        )
        assertTrue(outcome is RegexMatchOutcome.Matched)
        val groups = (outcome as RegexMatchOutcome.Matched).groups
        assertEquals("@m: lembra da chave", groups[0])
        assertEquals("m", groups[1])
        assertEquals("lembra da chave", groups[2])

        val waAlt = SafeRegexMatcher.match("^@([^:\\s][^:]{0,40}):\\s*(.+)$", "@ana: oi")
        assertTrue(waAlt is RegexMatchOutcome.Matched)
        assertEquals("ana", (waAlt as RegexMatchOutcome.Matched).groups[1])
        assertEquals("oi", waAlt.groups[2])

        val aguaAlt = SafeRegexMatcher.match("^(add|sub)\\s+(\\d+)$", "add 250")
        assertTrue(aguaAlt is RegexMatchOutcome.Matched)
        assertEquals("add", (aguaAlt as RegexMatchOutcome.Matched).groups[1])
        assertEquals("250", aguaAlt.groups[2])
    }

    @Test
    fun accepts512CharsAndRejects513Chars() {
        val pattern = "^agua\\s+([a-z0-9]+)$"
        val exact512 = "agua " + "a".repeat(512 - 5)
        assertEquals(512, exact512.length)
        val ok = SafeRegexMatcher.match(pattern, exact512)
        assertTrue(ok is RegexMatchOutcome.Matched)

        val over513 = "agua " + "a".repeat(513 - 5)
        assertEquals(513, over513.length)
        val rejected = SafeRegexMatcher.match(pattern, over513)
        assertTrue(rejected is RegexMatchOutcome.Rejected)
    }

    @Test
    fun abortsCatastrophicBacktrackingQuickly() {
        val dangerousPatterns = listOf(
            "^(a+)+$",
            "^(a|aa)+b$",
            "^([a-z]+)*$",
            "^((a+)b?)+$",
        )
        for (pattern in dangerousPatterns) {
            val startMs = System.currentTimeMillis()
            val outcome = SafeRegexMatcher.match(
                pattern = pattern,
                input = "a".repeat(35) + "!",
                maxSteps = 20_000,
                timeoutMs = 50L,
            )
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue(
                "Expected ReDoS pattern '$pattern' to be rejected, got $outcome",
                outcome is RegexMatchOutcome.Rejected,
            )
            assertTrue("ReDoS guard for '$pattern' took too long: ${elapsedMs}ms", elapsedMs < 500L)
        }
    }

    @Test
    fun enforcesRuntimeStepBudget() {
        val outcome = SafeRegexMatcher.match(
            pattern = "^agua\\s+(\\d+)$",
            input = "agua " + "1".repeat(80),
            maxSteps = 10,
            timeoutMs = 50L,
        )
        assertTrue("Expected runtime step budget rejection, got $outcome", outcome is RegexMatchOutcome.Rejected)
    }
}
