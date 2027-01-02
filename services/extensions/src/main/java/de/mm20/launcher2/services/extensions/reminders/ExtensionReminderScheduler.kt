package de.mm20.launcher2.services.extensions.reminders

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import de.mm20.launcher2.extensions.R as ExtensionsR
import de.mm20.launcher2.extensions.runtime.ExtensionNotificationsBridge
import de.mm20.launcher2.extensions.storage.ExtensionRegistry
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import org.koin.core.component.KoinComponent
import java.time.Clock
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

data class ExtensionReminderSpec(
    val extensionId: String,
    val reminderId: String,
    val uniqueWorkName: String,
    val notificationTag: String,
    val notificationId: Int,
    val title: String,
    val body: String,
    val delayMs: Long = 0L,
)

object ExtensionReminderParser {
    const val MIN_DELAY_MS = 1_000L
    const val MAX_DELAY_MS = 30L * 24L * 60L * 60L * 1_000L
    private const val MAX_TITLE_LENGTH = 120
    private const val MAX_BODY_LENGTH = 500
    private const val MAX_REMINDER_ID_LENGTH = 64
    private val REMINDER_ID_REGEX = Regex("^[a-zA-Z0-9._-]{1,64}$")
    private val TIME_REGEX = Regex("^([01]\\d|2[0-3]):([0-5]\\d)$")

    fun uniqueWorkName(extensionId: String, reminderId: String): String =
        "kluzo_ext_reminder_${extensionId}_${reminderId}"

    fun notificationTag(extensionId: String, reminderId: String): String =
        "kluzo_ext:$extensionId:$reminderId"

    fun notificationId(tag: String): Int =
        tag.hashCode() and 0x7FFFFFFF

    fun sanitizeReminderId(raw: String): String {
        val trimmed = raw.trim()
        require(trimmed.length in 1..MAX_REMINDER_ID_LENGTH && REMINDER_ID_REGEX.matches(trimmed)) {
            "Invalid reminder id '$raw' (expected 1..64 chars matching [a-zA-Z0-9._-])"
        }
        return trimmed
    }

    fun parseShow(extensionId: String, options: JsonObject): ExtensionReminderSpec {
        val rawId = (options["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val reminderId = if (rawId.isNullOrBlank()) "default" else sanitizeReminderId(rawId)
        val title = requireTitle(options)
        val body = optionalBody(options)
        val tag = notificationTag(extensionId, reminderId)
        return ExtensionReminderSpec(
            extensionId = extensionId,
            reminderId = reminderId,
            uniqueWorkName = uniqueWorkName(extensionId, reminderId),
            notificationTag = tag,
            notificationId = notificationId(tag),
            title = title,
            body = body,
            delayMs = 0L,
        )
    }

    fun parseSchedule(
        extensionId: String,
        options: JsonObject,
        clock: Clock,
        zoneId: ZoneId,
    ): ExtensionReminderSpec {
        val rawId = (options["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: throw IllegalArgumentException("Reminder 'id' is required when scheduling")
        val reminderId = sanitizeReminderId(rawId)
        val title = requireTitle(options)
        val body = optionalBody(options)
        val delayMs = computeDelayMs(options, clock, zoneId)
        val tag = notificationTag(extensionId, reminderId)
        return ExtensionReminderSpec(
            extensionId = extensionId,
            reminderId = reminderId,
            uniqueWorkName = uniqueWorkName(extensionId, reminderId),
            notificationTag = tag,
            notificationId = notificationId(tag),
            title = title,
            body = body,
            delayMs = delayMs,
        )
    }

    private fun computeDelayMs(
        options: JsonObject,
        clock: Clock,
        zoneId: ZoneId,
    ): Long {
        val nowMs = clock.millis()

        val rawDelayMs = readFiniteNumber(options, "delayMs")
        if (rawDelayMs != null) {
            return clampDelay(rawDelayMs.roundToLong(), "delayMs")
        }

        val rawDelaySeconds = readFiniteNumber(options, "delaySeconds")
        if (rawDelaySeconds != null) {
            return clampDelay((rawDelaySeconds * 1_000.0).roundToLong(), "delaySeconds")
        }

        val rawDelayMinutes = readFiniteNumber(options, "delayMinutes")
        if (rawDelayMinutes != null) {
            return clampDelay((rawDelayMinutes * 60_000.0).roundToLong(), "delayMinutes")
        }

        val triggerAt = (options["triggerAtEpochMs"] as? JsonPrimitive)
            ?.takeIf { !it.isString }?.longOrNull
        if (triggerAt != null) {
            val delta = triggerAt - nowMs
            return clampDelay(delta, "triggerAtEpochMs")
        }

        val timeStr = (options["time"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if (timeStr != null) {
            val match = TIME_REGEX.matchEntire(timeStr)
                ?: throw IllegalArgumentException("Reminder 'time' must match HH:mm (24h)")
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            val nowZoned = clock.instant().atZone(zoneId)
            var target = nowZoned.with(LocalTime.of(hour, minute, 0, 0))
            if (!target.isAfter(nowZoned)) {
                target = target.plusDays(1)
            }
            val delta = target.toInstant().toEpochMilli() - nowMs
            return delta.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
        }

        throw IllegalArgumentException(
            "Reminder schedule requires delayMinutes, delaySeconds, delayMs, triggerAtEpochMs, or time"
        )
    }

    private fun readFiniteNumber(options: JsonObject, key: String): Double? {
        val elem = options[key] ?: return null
        val p = elem as? JsonPrimitive
            ?: throw IllegalArgumentException("Reminder '$key' must be a number")
        if (p.isString) {
            throw IllegalArgumentException("Reminder '$key' must be a number")
        }
        val value = p.doubleOrNull
            ?: throw IllegalArgumentException("Reminder '$key' must be a number")
        require(value.isFinite()) { "Reminder '$key' must be finite" }
        return value
    }

    private fun clampDelay(rawMs: Long, sourceKey: String): Long {
        require(rawMs > 0L) { "Reminder '$sourceKey' must be in the future (> 0 ms)" }
        return rawMs.coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
    }

    private fun requireTitle(options: JsonObject): String {
        val title = (options["title"] as? JsonPrimitive)?.contentOrNull
            ?.replace(Regex("[\\r\\n\\t]+"), " ")
            ?.trim()
            .orEmpty()
        require(title.isNotEmpty()) { "Reminder 'title' must not be blank" }
        return title.take(MAX_TITLE_LENGTH)
    }

    private fun optionalBody(options: JsonObject): String {
        return (options["body"] as? JsonPrimitive)?.contentOrNull
            ?.replace(Regex("[\\r\\n]+"), " ")
            ?.trim()
            .orEmpty()
            .take(MAX_BODY_LENGTH)
    }
}

interface ReminderWorkBackend {
    fun showNow(spec: ExtensionReminderSpec)
    fun enqueueDelayed(spec: ExtensionReminderSpec)
    fun cancel(uniqueWorkName: String, notificationTag: String, notificationId: Int)
}

class LocalExtensionReminderScheduler(
    private val backend: ReminderWorkBackend,
    private val clock: Clock = Clock.systemUTC(),
    private val zoneIdProvider: () -> ZoneId = { ZoneId.systemDefault() },
) : ExtensionNotificationsBridge {

    override fun show(extensionId: String, options: JsonObject) {
        val spec = ExtensionReminderParser.parseShow(extensionId, options)
        backend.showNow(spec)
    }

    override fun schedule(extensionId: String, options: JsonObject) {
        val spec = ExtensionReminderParser.parseSchedule(
            extensionId = extensionId,
            options = options,
            clock = clock,
            zoneId = zoneIdProvider(),
        )
        backend.enqueueDelayed(spec)
    }

    override fun cancel(extensionId: String, notificationId: String) {
        val reminderId = ExtensionReminderParser.sanitizeReminderId(notificationId)
        val tag = ExtensionReminderParser.notificationTag(extensionId, reminderId)
        backend.cancel(
            uniqueWorkName = ExtensionReminderParser.uniqueWorkName(extensionId, reminderId),
            notificationTag = tag,
            notificationId = ExtensionReminderParser.notificationId(tag),
        )
    }
}

class WorkManagerReminderBackend(
    private val context: Context,
) : ReminderWorkBackend {

    init {
        ensureNotificationChannel(context)
    }

    override fun showNow(spec: ExtensionReminderSpec) {
        postLocalNotification(
            context = context,
            notificationTag = spec.notificationTag,
            notificationId = spec.notificationId,
            title = spec.title,
            body = spec.body,
        )
    }

    override fun enqueueDelayed(spec: ExtensionReminderSpec) {
        val workRequest = OneTimeWorkRequestBuilder<ExtensionReminderWorker>()
            .setInitialDelay(spec.delayMs, TimeUnit.MILLISECONDS)
            // Offline invariant: local reminders must never declare network constraints.
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                    .build()
            )
            .setInputData(
                workDataOf(
                    KEY_EXTENSION_ID to spec.extensionId,
                    KEY_NOTIFICATION_TAG to spec.notificationTag,
                    KEY_NOTIFICATION_ID to spec.notificationId,
                    KEY_TITLE to spec.title,
                    KEY_BODY to spec.body,
                )
            )
            .addTag(TAG_PREFIX + spec.extensionId)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            spec.uniqueWorkName,
            ExistingWorkPolicy.REPLACE,
            workRequest,
        )
    }

    override fun cancel(uniqueWorkName: String, notificationTag: String, notificationId: Int) {
        WorkManager.getInstance(context).cancelUniqueWork(uniqueWorkName)
        NotificationManagerCompat.from(context).cancel(notificationTag, notificationId)
    }

    fun cancelAllForExtension(extensionId: String) {
        WorkManager.getInstance(context).cancelAllWorkByTag(TAG_PREFIX + extensionId)
    }

    companion object {
        const val CHANNEL_ID = "kluzo_extensions_local"
        const val TAG_PREFIX = "kluzo_ext:"
        const val KEY_EXTENSION_ID = "extension_id"
        const val KEY_NOTIFICATION_TAG = "notification_tag"
        const val KEY_NOTIFICATION_ID = "notification_id"
        const val KEY_TITLE = "title"
        const val KEY_BODY = "body"

        internal fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java) ?: return
                if (manager.getNotificationChannel(CHANNEL_ID) != null) return
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    context.getString(ExtensionsR.string.extensions_notification_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(
                        ExtensionsR.string.extensions_notification_channel_description
                    )
                }
                manager.createNotificationChannel(channel)
            }
        }

        internal fun postLocalNotification(
            context: Context,
            notificationTag: String,
            notificationId: Int,
            title: String,
            body: String,
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    return
                }
            }
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return

            ensureNotificationChannel(context)
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .apply {
                    if (body.isNotBlank()) {
                        setContentText(body)
                        setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    }
                }
                .setAutoCancel(true)
                .setLocalOnly(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            manager.notify(notificationTag, notificationId, notification)
        }
    }
}

class ExtensionReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    override suspend fun doWork(): Result {
        val extensionId = inputData.getString(WorkManagerReminderBackend.KEY_EXTENSION_ID)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val notificationTag = inputData.getString(WorkManagerReminderBackend.KEY_NOTIFICATION_TAG)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val notificationId = inputData.getInt(WorkManagerReminderBackend.KEY_NOTIFICATION_ID, 0)
        val title = inputData.getString(WorkManagerReminderBackend.KEY_TITLE)
            ?.takeIf { it.isNotBlank() } ?: return Result.failure()
        val body = inputData.getString(WorkManagerReminderBackend.KEY_BODY).orEmpty()

        val registry = try {
            getKoin().getOrNull<ExtensionRegistry>()
        } catch (_: Throwable) {
            null
        }
        if (registry != null) {
            val record = registry.getRecord(extensionId)
            if (record == null || !record.enabled || record.needsReapproval) {
                return Result.success()
            }
        }

        WorkManagerReminderBackend.postLocalNotification(
            context = applicationContext,
            notificationTag = notificationTag,
            notificationId = notificationId,
            title = title,
            body = body,
        )
        return Result.success()
    }
}
