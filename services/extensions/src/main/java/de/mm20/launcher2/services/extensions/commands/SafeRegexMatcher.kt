package de.mm20.launcher2.services.extensions.commands

import java.util.Collections
import java.util.LinkedHashMap
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

sealed interface RegexMatchOutcome {
    data class Matched(val groups: List<String>) : RegexMatchOutcome
    data object NoMatch : RegexMatchOutcome
    data class Rejected(val reason: String) : RegexMatchOutcome
}

object SafeRegexMatcher {
    const val MAX_COMMAND_QUERY_LENGTH = 512
    const val DEFAULT_MAX_REGEX_STEPS = 20_000
    const val DEFAULT_REGEX_TIMEOUT_MS = 15L
    private const val MAX_CACHED_PATTERNS = 64

    private val patternCache: MutableMap<String, Pattern> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Pattern>(MAX_CACHED_PATTERNS, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pattern>?): Boolean =
                size > MAX_CACHED_PATTERNS
        }
    )

    fun match(
        pattern: String,
        input: String,
        maxSteps: Int = DEFAULT_MAX_REGEX_STEPS,
        timeoutMs: Long = DEFAULT_REGEX_TIMEOUT_MS,
    ): RegexMatchOutcome {
        if (input.length > MAX_COMMAND_QUERY_LENGTH) {
            return RegexMatchOutcome.Rejected(
                "Query length (${input.length}) exceeds maximum of $MAX_COMMAND_QUERY_LENGTH chars"
            )
        }
        validatePatternSafety(pattern)?.let { reason ->
            return RegexMatchOutcome.Rejected(reason)
        }
        val compiled = try {
            getOrCompile(pattern)
        } catch (e: PatternSyntaxException) {
            return RegexMatchOutcome.Rejected("Invalid regex pattern: ${e.message}")
        }

        val deadlineNs = System.nanoTime() + timeoutMs.coerceAtLeast(1L) * 1_000_000L
        val guarded = BudgetedCharSequence(
            delegate = input,
            maxSteps = maxSteps.coerceAtLeast(1),
            deadlineNs = deadlineNs,
        )

        return try {
            val matcher = compiled.matcher(guarded)
            if (!matcher.find()) {
                RegexMatchOutcome.NoMatch
            } else {
                val groups = ArrayList<String>(matcher.groupCount() + 1)
                for (i in 0..matcher.groupCount()) {
                    val start = matcher.start(i)
                    val end = matcher.end(i)
                    groups.add(if (start >= 0 && end >= start) input.substring(start, end) else "")
                }
                RegexMatchOutcome.Matched(groups)
            }
        } catch (e: RegexBudgetExceededException) {
            RegexMatchOutcome.Rejected(e.message ?: "Regex evaluation exceeded safety budget")
        }
    }

    private data class GroupFrame(
        var hasQuantifier: Boolean = false,
        var hasAlternation: Boolean = false,
    )

    fun validatePatternSafety(pattern: String): String? {
        val stack = ArrayDeque<GroupFrame>()
        var escaped = false
        var inCharClass = false
        var charClassFirstChar = false

        var i = 0
        while (i < pattern.length) {
            val ch = pattern[i]
            if (escaped) {
                if (!inCharClass && ch in '1'..'9') {
                    return "Backreferences are not permitted in command patterns"
                }
                escaped = false
                charClassFirstChar = false
                i++
                continue
            }
            if (ch == '\\') {
                escaped = true
                charClassFirstChar = false
                i++
                continue
            }
            if (inCharClass) {
                if (ch == ']' && !charClassFirstChar) {
                    inCharClass = false
                }
                charClassFirstChar = false
                i++
                continue
            }
            when (ch) {
                '[' -> {
                    inCharClass = true
                    charClassFirstChar = true
                }

                '(' -> stack.addLast(GroupFrame())

                '+', '*', '{' -> {
                    if (stack.isNotEmpty()) {
                        stack.last().hasQuantifier = true
                    }
                }

                '|' -> {
                    if (stack.isNotEmpty()) {
                        stack.last().hasAlternation = true
                    }
                }

                ')' -> {
                    if (stack.isNotEmpty()) {
                        val frame = stack.removeLast()
                        val nextChar = pattern.getOrNull(i + 1)
                        val quantifiedAfterClose = nextChar == '+' || nextChar == '*' || nextChar == '{'
                        if (quantifiedAfterClose && (frame.hasQuantifier || frame.hasAlternation)) {
                            return "Pattern contains unsafe nested quantifier or quantified alternation (ReDoS risk)"
                        }
                        if (stack.isNotEmpty()) {
                            val parent = stack.last()
                            parent.hasQuantifier = parent.hasQuantifier || frame.hasQuantifier || quantifiedAfterClose
                            parent.hasAlternation = parent.hasAlternation || frame.hasAlternation
                        }
                    }
                }
            }
            i++
        }
        return null
    }

    private fun getOrCompile(pattern: String): Pattern {
        patternCache[pattern]?.let { return it }
        val compiled = Pattern.compile(pattern)
        patternCache[pattern] = compiled
        return compiled
    }

    private class RegexBudgetExceededException(message: String) : RuntimeException(message)

    private class BudgetedCharSequence(
        private val delegate: CharSequence,
        private val maxSteps: Int,
        private val deadlineNs: Long,
    ) : CharSequence {
        private var steps = 0

        override val length: Int
            get() = delegate.length

        internal fun consumeStep() {
            steps++
            if (steps > maxSteps) {
                throw RegexBudgetExceededException("Regex exceeded step limit ($maxSteps)")
            }
            if ((steps and 0x3FF) == 0 && System.nanoTime() > deadlineNs) {
                throw RegexBudgetExceededException("Regex exceeded timeout budget")
            }
        }

        override fun get(index: Int): Char {
            consumeStep()
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            BudgetedCharSequenceView(delegate.subSequence(startIndex, endIndex), this)

        override fun toString(): String = delegate.toString()
    }

    private class BudgetedCharSequenceView(
        private val delegate: CharSequence,
        private val root: BudgetedCharSequence,
    ) : CharSequence {
        override val length: Int
            get() = delegate.length

        override fun get(index: Int): Char {
            // Route every read through root so subSequence backtracking shares the same step/time budget.
            root.consumeStep()
            return delegate[index]
        }

        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
            BudgetedCharSequenceView(delegate.subSequence(startIndex, endIndex), root)

        override fun toString(): String = delegate.toString()
    }
}
