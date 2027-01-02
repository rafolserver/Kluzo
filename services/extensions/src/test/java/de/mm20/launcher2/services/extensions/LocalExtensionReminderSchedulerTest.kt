package de.mm20.launcher2.services.extensions

import de.mm20.launcher2.services.extensions.reminders.ExtensionReminderSpec
import de.mm20.launcher2.services.extensions.reminders.LocalExtensionReminderScheduler
import de.mm20.launcher2.services.extensions.reminders.ReminderWorkBackend
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class LocalExtensionReminderSchedulerTest {

    private class FakeBackend : ReminderWorkBackend {
        val shown = mutableListOf<ExtensionReminderSpec>()
        val scheduled = mutableListOf<ExtensionReminderSpec>()
        val cancelled = mutableListOf<Triple<String, String, Int>>()

        override fun showNow(spec: ExtensionReminderSpec) {
            shown.add(spec)
        }

        override fun enqueueDelayed(spec: ExtensionReminderSpec) {
            scheduled.add(spec)
        }

        override fun cancel(uniqueWorkName: String, notificationTag: String, notificationId: Int) {
            cancelled.add(Triple(uniqueWorkName, notificationTag, notificationId))
        }
    }

    @Test
    fun schedulesDelayMinutesSecondsAndEpochMs() {
        val now = Instant.parse("2027-01-02T15:00:00Z")
        val clock = Clock.fixed(now, ZoneId.of("America/Sao_Paulo"))
        val backend = FakeBackend()
        val scheduler = LocalExtensionReminderScheduler(backend, clock) { ZoneId.of("America/Sao_Paulo") }

        scheduler.schedule(
            "com.rafol.kluzo.agua",
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("r-min"),
                    "delayMinutes" to JsonPrimitive(90),
                    "title" to JsonPrimitive("Hora de beber água"),
                    "body" to JsonPrimitive("Beba um copo"),
                )
            ),
        )
        assertEquals(90L * 60_000L, backend.scheduled.last().delayMs)

        scheduler.schedule(
            "com.rafol.kluzo.agua",
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("r-sec"),
                    "delaySeconds" to JsonPrimitive(30),
                    "title" to JsonPrimitive("Ping"),
                )
            ),
        )
        assertEquals(30_000L, backend.scheduled.last().delayMs)

        scheduler.schedule(
            "com.rafol.kluzo.agua",
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("r-epoch"),
                    "triggerAtEpochMs" to JsonPrimitive(now.toEpochMilli() + 120_000L),
                    "title" to JsonPrimitive("Epoch"),
                )
            ),
        )
        assertEquals(120_000L, backend.scheduled.last().delayMs)
    }

    @Test
    fun resolvesLocalTimeTodayOrTomorrow() {
        // 2027-01-02T15:00:00Z == 12:00:00 in America/Sao_Paulo (UTC-3)
        val now = Instant.parse("2027-01-02T15:00:00Z")
        val zone = ZoneId.of("America/Sao_Paulo")
        val backend = FakeBackend()
        val scheduler = LocalExtensionReminderScheduler(backend, Clock.fixed(now, zone)) { zone }

        scheduler.schedule(
            "com.rafol.kluzo.agua",
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("later-today"),
                    "time" to JsonPrimitive("14:30"),
                    "title" to JsonPrimitive("Tarde"),
                )
            ),
        )
        assertEquals(150L * 60_000L, backend.scheduled.last().delayMs)

        scheduler.schedule(
            "com.rafol.kluzo.agua",
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive("tomorrow"),
                    "time" to JsonPrimitive("11:00"),
                    "title" to JsonPrimitive("Amanhã"),
                )
            ),
        )
        assertEquals(23L * 60L * 60_000L, backend.scheduled.last().delayMs)
    }

    @Test
    fun isolatesWorkNamesByExtensionAndRejectsInvalidSchedules() {
        val now = Instant.parse("2027-01-02T15:00:00Z")
        val backend = FakeBackend()
        val scheduler = LocalExtensionReminderScheduler(backend, Clock.fixed(now, ZoneId.of("UTC"))) { ZoneId.of("UTC") }

        scheduler.schedule(
            "com.rafol.kluzo.ext_a",
            JsonObject(mapOf("id" to JsonPrimitive("daily"), "delayMs" to JsonPrimitive(500L), "title" to JsonPrimitive("A"))),
        )
        scheduler.schedule(
            "com.rafol.kluzo.ext_b",
            JsonObject(mapOf("id" to JsonPrimitive("daily"), "delayMs" to JsonPrimitive(500L), "title" to JsonPrimitive("B"))),
        )

        val a = backend.scheduled[0]
        val b = backend.scheduled[1]
        assertEquals(1_000L, a.delayMs) // clamped to MIN_DELAY_MS
        assertNotEquals(a.uniqueWorkName, b.uniqueWorkName)
        assertNotEquals(a.notificationTag, b.notificationTag)

        scheduler.cancel("com.rafol.kluzo.ext_a", "daily")
        assertEquals(a.uniqueWorkName, backend.cancelled.single().first)

        var threw = false
        try {
            scheduler.schedule(
                "com.rafol.kluzo.ext_a",
                JsonObject(mapOf("id" to JsonPrimitive("past"), "delayMinutes" to JsonPrimitive(-5), "title" to JsonPrimitive("Bad"))),
            )
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }
}
