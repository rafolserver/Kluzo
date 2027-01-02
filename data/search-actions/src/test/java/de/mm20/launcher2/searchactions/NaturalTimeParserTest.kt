package de.mm20.launcher2.searchactions

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.LocalTime

class NaturalTimeParserTest {

    private fun parseTimerPt(query: String): ParsedTimer? {
        return NaturalTimeParser.parseTimer(
            query = query,
            secondUnit = "s",
            minuteUnit = "min",
            hourUnit = "h",
            dayUnit = "d",
        )
    }

    @Test
    fun parseAlarm_handlesBrazilianAndNaturalFormatsWithLabels() {
        val cases = listOf(
            "desligar a máquina 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "desligar a máquina às 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "desligar a máquina as 18h" to ParsedAlarm(LocalTime.of(18, 0), "desligar a máquina"),
            "desligar a máquina para as 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "desligar a máquina 18:30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "desligar a máquina - 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "18h30 desligar a máquina" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "18:30 - desligar a máquina" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "acordar 7h05" to ParsedAlarm(LocalTime.of(7, 5), "acordar"),
            "acordar às 7 horas" to ParsedAlarm(LocalTime.of(7, 0), "acordar"),
            "reunião 6:30 pm" to ParsedAlarm(LocalTime.of(18, 30), "reunião"),
            "reunião 7am" to ParsedAlarm(LocalTime.of(7, 0), "reunião"),
            "18h30" to ParsedAlarm(LocalTime.of(18, 30), null),
            "18:30" to ParsedAlarm(LocalTime.of(18, 30), null),
            "às 18h" to ParsedAlarm(LocalTime.of(18, 0), null),
            "18hs" to ParsedAlarm(LocalTime.of(18, 0), null),
            "alarme 18h30" to ParsedAlarm(LocalTime.of(18, 30), null),
            "alarme: desligar a máquina 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "alarme desligar a máquina 18h30" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "alarme 18h30 desligar a máquina" to ParsedAlarm(LocalTime.of(18, 30), "desligar a máquina"),
            "alarme de incêndio 18h30" to ParsedAlarm(LocalTime.of(18, 30), "alarme de incêndio"),
        )

        for ((input, expected) in cases) {
            val actual = NaturalTimeParser.parseAlarm(input)
            assertNotNull("Expected alarm match for '$input'", actual)
            assertEquals("Wrong alarm result for '$input'", expected, actual)
        }
    }

    @Test
    fun parseAlarm_rejectsNonAlarmsAndInvalidTimes() {
        val rejected = listOf(
            "",
            "   ",
            "2h",
            "2 horas",
            "15 min",
            "Banco 24h",
            "25:00",
            "18h60",
            "16:9",
            "12:34:56",
            "18h30px",
            "http://localhost:1230",
            "agua 250",
            "@mae: oi",
            "whatsapp",
            "a".repeat(300) + " 18h30",
        )

        for (input in rejected) {
            assertNull("Expected null alarm for '$input'", NaturalTimeParser.parseAlarm(input))
        }
    }

    @Test
    fun parseTimer_handlesStandaloneAndLabeledDurations() {
        val cases = listOf(
            "15 min" to ParsedTimer(Duration.ofMinutes(15), null),
            "15min" to ParsedTimer(Duration.ofMinutes(15), null),
            "15 minutos" to ParsedTimer(Duration.ofMinutes(15), null),
            "30 s" to ParsedTimer(Duration.ofSeconds(30), null),
            "30 seg" to ParsedTimer(Duration.ofSeconds(30), null),
            "2h" to ParsedTimer(Duration.ofHours(2), null),
            "2 horas" to ParsedTimer(Duration.ofHours(2), null),
            "3 d" to ParsedTimer(Duration.ofDays(3), null),
            "3 dias" to ParsedTimer(Duration.ofDays(3), null),
            "macarrão 15 min" to ParsedTimer(Duration.ofMinutes(15), "macarrão"),
            "15 min macarrão" to ParsedTimer(Duration.ofMinutes(15), "macarrão"),
            "macarrão em 15 min" to ParsedTimer(Duration.ofMinutes(15), "macarrão"),
            "ovo 7 minutos" to ParsedTimer(Duration.ofMinutes(7), "ovo"),
            "alongar 30 seg" to ParsedTimer(Duration.ofSeconds(30), "alongar"),
            "timer 15 min" to ParsedTimer(Duration.ofMinutes(15), null),
            "temporizador 10 min" to ParsedTimer(Duration.ofMinutes(10), null),
        )

        for ((input, expected) in cases) {
            val actual = parseTimerPt(input)
            assertNotNull("Expected timer match for '$input'", actual)
            assertEquals("Wrong timer result for '$input'", expected, actual)
        }
    }

    @Test
    fun parseTimer_rejectsZeroAndLabeledHoursAndUrls() {
        val rejected = listOf(
            "",
            "0 min",
            "desligar a máquina 18h",
            "http://example.com/15min",
            "15 semanas",
            "a".repeat(300) + " 15 min",
        )

        for (input in rejected) {
            assertNull("Expected null timer for '$input'", parseTimerPt(input))
        }
    }
}
