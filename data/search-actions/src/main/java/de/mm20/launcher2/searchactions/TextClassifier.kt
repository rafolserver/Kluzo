package de.mm20.launcher2.searchactions

import android.content.Context
import android.icu.text.SimpleDateFormat
import android.net.Uri
import android.text.format.DateFormat
import android.util.Patterns
import java.net.MalformedURLException
import java.net.URL
import java.text.ParseException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale
import androidx.core.net.toUri

internal interface TextClassifier {
    suspend fun classify(context: Context, query: String): TextClassificationResult
}

internal class TextClassifierImpl : TextClassifier {
    override suspend fun classify(context: Context, query: String): TextClassificationResult {
        val trimmedQuery = query.trim()

        var email: String? = null
        if (Patterns.EMAIL_ADDRESS.matcher(trimmedQuery).matches()) {
            email = trimmedQuery
        }

        var phoneNumber: String? = null
        if (Patterns.PHONE.matcher(trimmedQuery).matches()) {
            phoneNumber = trimmedQuery
        }

        var url: Uri? = null

        if (Patterns.WEB_URL.matcher(trimmedQuery).matches()) {
            var urlStr = trimmedQuery
            if (!trimmedQuery.contains("://")) {
                urlStr = "https://$urlStr";
            }
            url = urlStr.toUri()
        }

        val parsedDate = parseDate(
            context = context,
            trimmedQuery = trimmedQuery,
            allowNaturalTime = email == null && url == null,
        )

        if (parsedDate != null) {
            return parsedDate.copy(
                email = email,
                url = url
            )
        }

        return TextClassificationResult(
            text = trimmedQuery,
            phoneNumber = phoneNumber,
            email = email,
            url = url
        )
    }

    private fun parseDate(
        context: Context,
        trimmedQuery: String,
        allowNaturalTime: Boolean,
    ): TextClassificationResult? {
        val dateFormat = SimpleDateFormat(
            DateFormat.getBestDateTimePattern(
                Locale.getDefault(),
                "yyyyMMdd, h:m a"
            ),
            context.resources.configuration.locales[0]
        )
        try {
            dateFormat.parse(trimmedQuery)?.let {
                val dateTime = LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault())
                return TextClassificationResult(
                    text = trimmedQuery,
                    time = dateTime.toLocalTime(),
                    date = dateTime.toLocalDate(),
                )
            }
        } catch (_: ParseException) {
            // Not a 12h datetime
        }

        dateFormat.applyPattern(
            DateFormat.getBestDateTimePattern(
                Locale.getDefault(),
                "yyyyMMdd, H:m"
            ),
        )
        try {
            dateFormat.parse(trimmedQuery)?.let {
                val dateTime = LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault())
                return TextClassificationResult(
                    text = trimmedQuery,
                    time = dateTime.toLocalTime(),
                    date = dateTime.toLocalDate(),
                )
            }
        } catch (_: ParseException) {
            // Not a 24h datetime
        }
        dateFormat.applyPattern(
            DateFormat.getBestDateTimePattern(
                Locale.getDefault(),
                "yyyyMMdd"
            ),
        )
        try {
            dateFormat.parse(trimmedQuery)?.let {
                return TextClassificationResult(
                    text = trimmedQuery,
                    date = LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault())
                        .toLocalDate()
                )
            }
        } catch (_: ParseException) {
            // Not a date either
        }

        if (allowNaturalTime) {
            NaturalTimeParser.parseAlarm(trimmedQuery)?.let { parsed ->
                return TextClassificationResult(
                    text = trimmedQuery,
                    time = parsed.time,
                    alarmMessage = parsed.message,
                )
            }
        }

        dateFormat.applyPattern(
            DateFormat.getBestDateTimePattern(
                Locale.getDefault(),
                "h:m a"
            ),
        )
        try {
            dateFormat.parse(trimmedQuery)?.let {
                return TextClassificationResult(
                    text = trimmedQuery,
                    time = LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault())
                        .toLocalTime(),
                )
            }
        } catch (_: ParseException) {
            // Not a 12h time
        }

        dateFormat.applyPattern(
            DateFormat.getBestDateTimePattern(
                Locale.getDefault(),
                "H:m"
            ),
        )
        try {
            dateFormat.parse(trimmedQuery)?.let {
                return TextClassificationResult(
                    text = trimmedQuery,
                    time = LocalDateTime.ofInstant(it.toInstant(), ZoneId.systemDefault())
                        .toLocalTime(),
                )
            }
        } catch (_: ParseException) {
            // Not a 24h time
        }

        if (allowNaturalTime) {
            val seconds = context.getString(R.string.unit_second_symbol)
            val days = context.getString(R.string.unit_day_symbol)
            val minutes = context.getString(R.string.unit_minute_symbol)
            val hours = context.getString(R.string.unit_hour_symbol)

            NaturalTimeParser.parseTimer(
                query = trimmedQuery,
                secondUnit = seconds,
                minuteUnit = minutes,
                hourUnit = hours,
                dayUnit = days,
            )?.let { parsed ->
                return TextClassificationResult(
                    text = trimmedQuery,
                    timespan = parsed.duration,
                    timerMessage = parsed.message,
                )
            }
        }

        return null
    }
}

data class TextClassificationResult(
    val text: String,
    val email: String? = null,
    val phoneNumber: String? = null,
    val time: LocalTime? = null,
    val alarmMessage: String? = null,
    val date: LocalDate? = null,
    val timespan: Duration? = null,
    val timerMessage: String? = null,
    val url: Uri? = null,
)
