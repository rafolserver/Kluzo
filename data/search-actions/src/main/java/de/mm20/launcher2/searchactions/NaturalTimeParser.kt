package de.mm20.launcher2.searchactions

import java.time.Duration
import java.time.LocalTime
import java.util.Locale

internal data class ParsedAlarm(
    val time: LocalTime,
    val message: String? = null,
)

internal data class ParsedTimer(
    val duration: Duration,
    val message: String? = null,
)

/**
 * Pure-Kotlin parser for natural alarm and timer queries (e.g. "desligar a máquina 18h30",
 * "18:30 - reunião", "macarrão 15 min").
 *
 * Intentionally avoids Android framework dependencies so JVM unit tests run without Robolectric.
 */
internal object NaturalTimeParser {
    const val MAX_QUERY_LENGTH = 256

    private val H_MIN_TOKEN_REGEX = Regex(
        """^([01]?\d|2[0-3])[hH]([0-5]\d)(?:min|m)?$"""
    )
    private val COLON_TIME_TOKEN_REGEX = Regex(
        """^(\d{1,2}):([0-5]\d)(?:\s?(a\.?m\.?|p\.?m\.?))?$""",
        RegexOption.IGNORE_CASE,
    )
    private val AMPM_HOUR_TOKEN_REGEX = Regex(
        """^(\d{1,2})\s?(a\.?m\.?|p\.?m\.?)$""",
        RegexOption.IGNORE_CASE,
    )
    private val WHOLE_HOUR_TOKEN_REGEX = Regex(
        """^([01]?\d|2[0-3])(?:(hs|hrs)|([hH])|(\s+horas?))$""",
        RegexOption.IGNORE_CASE,
    )

    // Longer alternatives must appear before shorter ones so tokens like "6:30 pm" or "18h30min"
    // are captured completely instead of splitting early.
    private const val TIME_TOKEN_PATTERN =
        """(?:[01]?\d|2[0-3])[hH][0-5]\d(?:min|m)?|\d{1,2}:[0-5]\d(?:\s?(?:a\.?m\.?|p\.?m\.?))?|\d{1,2}\s?(?:a\.?m\.?|p\.?m\.?)|(?:[01]?\d|2[0-3])(?:hs|hrs|\s+horas?|[hH])"""

    private val STAGE_B_ALARM_REGEX = Regex(
        """^((?:(?:alarme|alarm|despertador)(?:\s*[:\-]\s*|\s+))?(?:(?:para\s+(?:as|às)|pras|às|as|at)\s+)?)($TIME_TOKEN_PATTERN)(?:(?:\s*[-–,]\s*|\s*:\s+|\s+)(.+))?$""",
        RegexOption.IGNORE_CASE,
    )

    private val STAGE_C_ALARM_REGEX = Regex(
        """^(.+?)(?:\s*[-–:,]\s*|\s+)(?:(?:para\s+(?:as|às)|para|pras|pra|pro|p/|às|as|a|at)\s+)?($TIME_TOKEN_PATTERN)$""",
        RegexOption.IGNORE_CASE,
    )

    private val LEADING_ALARM_TRIGGER_REGEX = Regex(
        """^(?:alarme|alarm|despertador)(?:\s*[:\-]\s*|\s+(?:para\s+|pra\s+)?)(?!d[aeo]s?\b)""",
        RegexOption.IGNORE_CASE,
    )
    private val ALARM_TRIGGER_ONLY_REGEX = Regex(
        """^(?:alarme|alarm|despertador)$""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_ALARM_CONNECTOR_REGEX = Regex(
        """(?:\s*[-–:,]\s*|\s+(?:para\s+(?:as|às)|para|pras|pra|pro|p/|às|as|a|at))+$""",
        RegexOption.IGNORE_CASE,
    )
    private val LEADING_LABEL_CONNECTOR_REGEX = Regex(
        """^(?:[-–:,]\s*|(?:para\s+|pra\s+))+""",
        RegexOption.IGNORE_CASE,
    )

    private val LEADING_TIMER_TRIGGER_REGEX = Regex(
        """^(?:timer|temporizador|cron[ôo]metro)(?:\s*[:\-]\s*|\s+)""",
        RegexOption.IGNORE_CASE,
    )
    private val TIMER_TRIGGER_ONLY_REGEX = Regex(
        """^(?:timer|temporizador|cron[ôo]metro)$""",
        RegexOption.IGNORE_CASE,
    )
    private val LEADING_TIMER_CONNECTOR_REGEX = Regex(
        """^(?:[-–:,]\s*|(?:em|daqui\s+a|daqui|de|por|para|pra)\s+)+""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_TIMER_CONNECTOR_REGEX = Regex(
        """(?:\s*[-–:,]\s*|\s+(?:em|daqui\s+a|daqui|de|por|para|pra))+$""",
        RegexOption.IGNORE_CASE,
    )

    private data class TimerPatterns(
        val key: List<String>,
        val secondUnits: Set<String>,
        val minuteUnits: Set<String>,
        val hourUnits: Set<String>,
        val dayUnits: Set<String>,
        val standaloneRegex: Regex,
        val leadingLabeledRegex: Regex,
        val trailingLabeledRegex: Regex,
    )

    @Volatile
    private var cachedTimerPatterns: TimerPatterns? = null

    fun parseAlarm(query: String): ParsedAlarm? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_QUERY_LENGTH || trimmed.contains("://")) {
            return null
        }

        // Stage A: Standalone explicit time (e.g. "18h30", "18:30", "18hs", "7am").
        parseTimeToken(trimmed, requireExplicitTime = true)?.let { time ->
            return ParsedAlarm(time = time, message = null)
        }

        // Stage B: Optional trigger/preposition + time at start + optional trailing label.
        val stageBMatch = STAGE_B_ALARM_REGEX.matchEntire(trimmed)
        if (stageBMatch != null) {
            val prefix = stageBMatch.groupValues[1]
            val token = stageBMatch.groupValues[2]
            val trailingRaw = stageBMatch.groupValues[3]
            val hasContext = prefix.isNotBlank() || trailingRaw.isNotBlank()
            val time = parseTimeToken(token, requireExplicitTime = !hasContext)
            if (time != null) {
                val message = cleanTrailingAlarmMessage(trailingRaw)
                return ParsedAlarm(time = time, message = message)
            }
        }

        // Stage C: Label at start + separator/preposition + time at end.
        val stageCMatch = STAGE_C_ALARM_REGEX.matchEntire(trimmed)
        if (stageCMatch != null) {
            val leadingRaw = stageCMatch.groupValues[1]
            val token = stageCMatch.groupValues[2]
            val time = parseTimeToken(token, requireExplicitTime = false)
            if (time != null) {
                val message = cleanAlarmMessage(leadingRaw)
                return ParsedAlarm(time = time, message = message)
            }
        }

        return null
    }

    fun parseTimer(
        query: String,
        secondUnit: String,
        minuteUnit: String,
        hourUnit: String,
        dayUnit: String,
    ): ParsedTimer? {
        val trimmed = query.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_QUERY_LENGTH || trimmed.contains("://")) {
            return null
        }

        val patterns = getTimerPatterns(secondUnit, minuteUnit, hourUnit, dayUnit)

        // Standalone duration (supports seconds, minutes, hours, and days).
        val standalone = patterns.standaloneRegex.matchEntire(trimmed)
        if (standalone != null) {
            val value = standalone.groupValues[1].toLongOrNull() ?: return null
            if (value <= 0L) return null
            val unit = standalone.groupValues[2].trim().lowercase(Locale.ROOT)
            val duration = durationFor(value, unit, patterns) ?: return null
            return ParsedTimer(duration = duration, message = null)
        }

        // Labeled duration starting with time (seconds and minutes only so "<label> 18h" never competes with alarms).
        val leadingLabeled = patterns.leadingLabeledRegex.matchEntire(trimmed)
        if (leadingLabeled != null) {
            val value = leadingLabeled.groupValues[1].toLongOrNull() ?: return null
            if (value <= 0L) return null
            val unit = leadingLabeled.groupValues[2].trim().lowercase(Locale.ROOT)
            val duration = durationFor(value, unit, patterns) ?: return null
            val message = cleanTimerMessage(leadingLabeled.groupValues[3])
            return ParsedTimer(duration = duration, message = message)
        }

        // Labeled duration ending with time (seconds and minutes only).
        val trailingLabeled = patterns.trailingLabeledRegex.matchEntire(trimmed)
        if (trailingLabeled != null) {
            val value = trailingLabeled.groupValues[2].toLongOrNull() ?: return null
            if (value <= 0L) return null
            val unit = trailingLabeled.groupValues[3].trim().lowercase(Locale.ROOT)
            val duration = durationFor(value, unit, patterns) ?: return null
            val message = cleanTimerMessage(trailingLabeled.groupValues[1])
            return ParsedTimer(duration = duration, message = message)
        }

        return null
    }

    private fun parseTimeToken(token: String, requireExplicitTime: Boolean): LocalTime? {
        val candidate = token.trim()

        H_MIN_TOKEN_REGEX.matchEntire(candidate)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            return LocalTime.of(hour, minute)
        }

        COLON_TIME_TOKEN_REGEX.matchEntire(candidate)?.let { match ->
            val rawHour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            val meridiem = match.groupValues[3]
            val hour = if (meridiem.isNotEmpty()) {
                convert12Hour(rawHour, meridiem) ?: return null
            } else {
                if (rawHour !in 0..23) return null
                rawHour
            }
            return LocalTime.of(hour, minute)
        }

        AMPM_HOUR_TOKEN_REGEX.matchEntire(candidate)?.let { match ->
            val rawHour = match.groupValues[1].toInt()
            val meridiem = match.groupValues[2]
            val hour = convert12Hour(rawHour, meridiem) ?: return null
            return LocalTime.of(hour, 0)
        }

        WHOLE_HOUR_TOKEN_REGEX.matchEntire(candidate)?.let { match ->
            val hour = match.groupValues[1].toInt()
            val isExplicitPluralSuffix = match.groupValues[2].isNotEmpty()
            if (isExplicitPluralSuffix || !requireExplicitTime) {
                return LocalTime.of(hour, 0)
            }
        }

        return null
    }

    private fun convert12Hour(rawHour: Int, meridiem: String): Int? {
        if (rawHour !in 1..12) return null
        val normalized = meridiem.lowercase(Locale.ROOT).replace(".", "")
        return when (normalized) {
            "am" -> if (rawHour == 12) 0 else rawHour
            "pm" -> if (rawHour == 12) 12 else rawHour + 12
            else -> null
        }
    }

    private fun cleanTrailingAlarmMessage(raw: String): String? {
        var cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        cleaned = cleaned.replace(LEADING_LABEL_CONNECTOR_REGEX, "").trim()
        cleaned = cleaned.replace(TRAILING_ALARM_CONNECTOR_REGEX, "").trim()
        if (cleaned.isEmpty() || ALARM_TRIGGER_ONLY_REGEX.matches(cleaned)) return null
        return cleaned
    }

    private fun cleanAlarmMessage(raw: String): String? {
        var cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        cleaned = cleaned.replace(TRAILING_ALARM_CONNECTOR_REGEX, "").trim()
        if (cleaned.isEmpty() || ALARM_TRIGGER_ONLY_REGEX.matches(cleaned)) return null
        cleaned = cleaned.replace(LEADING_ALARM_TRIGGER_REGEX, "").trim()
        cleaned = cleaned.replace(LEADING_LABEL_CONNECTOR_REGEX, "").trim()
        if (cleaned.isEmpty() || ALARM_TRIGGER_ONLY_REGEX.matches(cleaned)) return null
        return cleaned
    }

    private fun cleanTimerMessage(raw: String): String? {
        var cleaned = raw.trim()
        if (cleaned.isEmpty()) return null
        cleaned = cleaned.replace(TRAILING_TIMER_CONNECTOR_REGEX, "").trim()
        if (cleaned.isEmpty() || TIMER_TRIGGER_ONLY_REGEX.matches(cleaned)) return null
        cleaned = cleaned.replace(LEADING_TIMER_TRIGGER_REGEX, "").trim()
        cleaned = cleaned.replace(LEADING_TIMER_CONNECTOR_REGEX, "").trim()
        if (cleaned.isEmpty() || TIMER_TRIGGER_ONLY_REGEX.matches(cleaned)) return null
        return cleaned
    }

    private fun getTimerPatterns(
        secondUnit: String,
        minuteUnit: String,
        hourUnit: String,
        dayUnit: String,
    ): TimerPatterns {
        val key = listOf(
            secondUnit.trim().lowercase(Locale.ROOT),
            minuteUnit.trim().lowercase(Locale.ROOT),
            hourUnit.trim().lowercase(Locale.ROOT),
            dayUnit.trim().lowercase(Locale.ROOT),
        )
        cachedTimerPatterns?.takeIf { it.key == key }?.let { return it }

        val secondUnits = buildUnitSet(
            key[0],
            "s", "seg", "segs", "segundo", "segundos", "sec", "secs", "second", "seconds",
        )
        val minuteUnits = buildUnitSet(
            key[1],
            "min", "mins", "minuto", "minutos", "minute", "minutes",
        )
        val hourUnits = buildUnitSet(
            key[2],
            "h", "hr", "hrs", "hora", "horas", "hour", "hours",
        )
        val dayUnits = buildUnitSet(
            key[3],
            "d", "dia", "dias", "day", "days",
        )

        val anyUnitPattern = buildAlternation(secondUnits + minuteUnits + hourUnits + dayUnits)
        val shortUnitPattern = buildAlternation(secondUnits + minuteUnits)

        val patterns = TimerPatterns(
            key = key,
            secondUnits = secondUnits,
            minuteUnits = minuteUnits,
            hourUnits = hourUnits,
            dayUnits = dayUnits,
            standaloneRegex = Regex(
                """^(?:(?:timer|temporizador|cron[ôo]metro)(?:\s*[:\-]\s*|\s+))?(?:(?:de|por|para)\s+)?([0-9]{1,9})\s?($anyUnitPattern)$""",
                RegexOption.IGNORE_CASE,
            ),
            leadingLabeledRegex = Regex(
                """^(?:(?:timer|temporizador|cron[ôo]metro)(?:\s*[:\-]\s*|\s+))?([0-9]{1,9})\s?($shortUnitPattern)(?:\s*[-–:,]\s*|\s+)(.+)$""",
                RegexOption.IGNORE_CASE,
            ),
            trailingLabeledRegex = Regex(
                """^(.+?)(?:\s*[-–:,]\s*|\s+)(?:(?:em|daqui\s+a|daqui|de|por|para)\s+)?([0-9]{1,9})\s?($shortUnitPattern)$""",
                RegexOption.IGNORE_CASE,
            ),
        )
        cachedTimerPatterns = patterns
        return patterns
    }

    private fun buildUnitSet(vararg units: String): Set<String> {
        return units.map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .toSet()
    }

    private fun buildAlternation(units: Set<String>): String {
        return units.sortedByDescending { it.length }
            .joinToString("|") { Regex.escape(it) }
    }

    private fun durationFor(value: Long, unit: String, patterns: TimerPatterns): Duration? {
        return when (unit) {
            in patterns.secondUnits -> Duration.ofSeconds(value)
            in patterns.minuteUnits -> Duration.ofMinutes(value)
            in patterns.hourUnits -> Duration.ofHours(value)
            in patterns.dayUnits -> Duration.ofDays(value)
            else -> null
        }
    }
}
