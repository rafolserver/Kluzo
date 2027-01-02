package de.mm20.launcher2.extensions.runtime

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.widget.Toast
import androidx.core.content.ContextCompat
import de.mm20.launcher2.extensions.ExtensionConstants
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap

interface ExtensionToastSink {
    fun showToast(extensionId: String, message: String)
}

interface ExtensionNotificationsBridge {
    fun show(extensionId: String, options: JsonObject)
    fun schedule(extensionId: String, options: JsonObject)
    fun cancel(extensionId: String, notificationId: String)
}

interface ExtensionContactsBridge {
    fun search(query: String, limit: Int): JsonArray
    fun getByLookupKey(lookupKey: String): JsonObject?
}

interface ExtensionCalendarBridge {
    fun getEvents(startTimeMs: Long, endTimeMs: Long): JsonArray
}

interface ExtensionIntentBridge {
    fun open(packageName: String, action: String, uri: String, extras: JsonObject?)
}

interface ExtensionAppProviderBridge {
    fun query(authority: String, path: String, projection: List<String>?, selection: String?, selectionArgs: List<String>?): JsonArray
    fun call(authority: String, method: String, arg: String?, extras: JsonObject?): JsonObject?
}

data class ExtensionBridgeBundle(
    val toastSink: ExtensionToastSink = NoOpToastSink,
    val notifications: ExtensionNotificationsBridge = NoOpNotificationsBridge,
    val contacts: ExtensionContactsBridge = NoOpContactsBridge,
    val calendar: ExtensionCalendarBridge = NoOpCalendarBridge,
    val intent: ExtensionIntentBridge = NoOpIntentBridge,
    val appProvider: ExtensionAppProviderBridge = NoOpAppProviderBridge,
)

object NoOpToastSink : ExtensionToastSink {
    override fun showToast(extensionId: String, message: String) = Unit
}

object NoOpNotificationsBridge : ExtensionNotificationsBridge {
    override fun show(extensionId: String, options: JsonObject) = Unit
    override fun schedule(extensionId: String, options: JsonObject) = Unit
    override fun cancel(extensionId: String, notificationId: String) = Unit
}

object NoOpContactsBridge : ExtensionContactsBridge {
    override fun search(query: String, limit: Int): JsonArray = JsonArray(emptyList())
    override fun getByLookupKey(lookupKey: String): JsonObject? = null
}

object NoOpCalendarBridge : ExtensionCalendarBridge {
    override fun getEvents(startTimeMs: Long, endTimeMs: Long): JsonArray = JsonArray(emptyList())
}

object NoOpIntentBridge : ExtensionIntentBridge {
    override fun open(packageName: String, action: String, uri: String, extras: JsonObject?) = Unit
}

object NoOpAppProviderBridge : ExtensionAppProviderBridge {
    override fun query(
        authority: String,
        path: String,
        projection: List<String>?,
        selection: String?,
        selectionArgs: List<String>?,
    ): JsonArray = JsonArray(emptyList())

    override fun call(authority: String, method: String, arg: String?, extras: JsonObject?): JsonObject? = null
}

internal fun sanitizeToastMessage(raw: String): String {
    val cleaned = buildString(raw.length.coerceAtMost(ExtensionConstants.MAX_TOAST_LENGTH)) {
        for (ch in raw) {
            if (length >= ExtensionConstants.MAX_TOAST_LENGTH) break
            if (ch == '\n' || ch == '\r' || ch == '\t') {
                append(' ')
            } else if (ch >= ' ' && ch != '\u007F') {
                append(ch)
            }
        }
    }
    return cleaned.trim()
}

class AndroidExtensionToastSink(
    private val context: Context,
    private val clock: Clock = Clock.systemUTC(),
) : ExtensionToastSink {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lastShownMs = ConcurrentHashMap<String, Long>()

    override fun showToast(extensionId: String, message: String) {
        val sanitized = sanitizeToastMessage(message)
        if (sanitized.isEmpty()) return
        val now = clock.millis()
        val prev = lastShownMs[extensionId] ?: 0L
        if (now - prev < ExtensionConstants.TOAST_MIN_INTERVAL_MS) return
        lastShownMs[extensionId] = now
        mainHandler.post {
            Toast.makeText(context, sanitized, Toast.LENGTH_SHORT).show()
        }
    }
}

class AndroidContactsBridge(
    private val context: Context,
) : ExtensionContactsBridge {
    override fun search(query: String, limit: Int): JsonArray {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return JsonArray(emptyList())
        }
        val cappedLimit = limit.coerceIn(1, 25)
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return JsonArray(emptyList())

        val filterUri = Uri.withAppendedPath(
            ContactsContract.Contacts.CONTENT_FILTER_URI,
            Uri.encode(trimmed),
        )
        val results = mutableListOf<JsonElement>()
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )
        context.contentResolver.query(filterUri, projection, null, null, null)?.use { cursor ->
            val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
            val keyIdx = cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
            val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
            while (cursor.moveToNext() && results.size < cappedLimit) {
                val id = if (idIdx >= 0) cursor.getString(idIdx).orEmpty() else continue
                val lookupKey = if (keyIdx >= 0) cursor.getString(keyIdx).orEmpty() else ""
                val displayName = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                val phones = loadPhones(id)
                results.add(
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(id),
                            "lookupKey" to JsonPrimitive(lookupKey),
                            "displayName" to JsonPrimitive(displayName),
                            "phones" to JsonArray(phones.map(::JsonPrimitive)),
                        )
                    )
                )
            }
        }
        return JsonArray(results)
    }

    override fun getByLookupKey(lookupKey: String): JsonObject? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val trimmed = lookupKey.trim()
        if (trimmed.isEmpty()) return null
        val uri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, Uri.encode(trimmed))
        val projection = arrayOf(
            ContactsContract.Contacts._ID,
            ContactsContract.Contacts.LOOKUP_KEY,
            ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
        )
        return context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            val id = cursor.getString(0).orEmpty()
            val key = cursor.getString(1).orEmpty()
            val name = cursor.getString(2).orEmpty()
            JsonObject(
                mapOf(
                    "id" to JsonPrimitive(id),
                    "lookupKey" to JsonPrimitive(key),
                    "displayName" to JsonPrimitive(name),
                    "phones" to JsonArray(loadPhones(id).map(::JsonPrimitive)),
                )
            )
        }
    }

    private fun loadPhones(contactId: String): List<String> {
        val phones = mutableListOf<String>()
        val projection = arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER)
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(contactId),
            null,
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                val number = cursor.getString(0)?.trim()
                if (!number.isNullOrEmpty() && number !in phones) {
                    phones.add(number)
                }
            }
        }
        return phones
    }
}

class AndroidCalendarBridge(
    private val context: Context,
) : ExtensionCalendarBridge {
    override fun getEvents(startTimeMs: Long, endTimeMs: Long): JsonArray {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return JsonArray(emptyList())
        }
        if (endTimeMs <= startTimeMs) return JsonArray(emptyList())
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        builder.appendPath(startTimeMs.toString())
        builder.appendPath(endTimeMs.toString())
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
        )
        val events = mutableListOf<JsonElement>()
        context.contentResolver.query(
            builder.build(),
            projection,
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC",
        )?.use { cursor ->
            while (cursor.moveToNext() && events.size < 50) {
                events.add(
                    JsonObject(
                        mapOf(
                            "id" to JsonPrimitive(cursor.getString(0).orEmpty()),
                            "title" to JsonPrimitive(cursor.getString(1).orEmpty()),
                            "beginMs" to JsonPrimitive(cursor.getLong(2)),
                            "endMs" to JsonPrimitive(cursor.getLong(3)),
                            "allDay" to JsonPrimitive(cursor.getInt(4) != 0),
                            "location" to JsonPrimitive(cursor.getString(5).orEmpty()),
                        )
                    )
                )
            }
        }
        return JsonArray(events)
    }
}

class AndroidIntentBridge(
    private val context: Context,
) : ExtensionIntentBridge {
    override fun open(packageName: String, action: String, uri: String, extras: JsonObject?) {
        val intent = Intent(action, Uri.parse(uri)).apply {
            `package` = packageName
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            extras?.forEach { (k, v) ->
                if (v is JsonPrimitive) {
                    when {
                        v.isString -> putExtra(k, v.content)
                        v.booleanOrNull != null -> putExtra(k, v.booleanOrNull!!)
                        v.longOrNull != null -> putExtra(k, v.longOrNull!!)
                        v.doubleOrNull != null -> putExtra(k, v.doubleOrNull!!)
                    }
                }
            }
        }
        context.startActivity(intent)
    }
}

class AndroidAppProviderBridge(
    private val context: Context,
) : ExtensionAppProviderBridge {
    override fun query(
        authority: String,
        path: String,
        projection: List<String>?,
        selection: String?,
        selectionArgs: List<String>?,
    ): JsonArray {
        val cleanPath = path.trimStart('/')
        val uri = if (cleanPath.isEmpty()) {
            Uri.parse("content://$authority")
        } else {
            Uri.parse("content://$authority/$cleanPath")
        }
        val rows = mutableListOf<JsonElement>()
        context.contentResolver.query(
            uri,
            projection?.toTypedArray(),
            selection,
            selectionArgs?.toTypedArray(),
            null,
        )?.use { cursor ->
            val columns = cursor.columnNames
            while (cursor.moveToNext() && rows.size < 100) {
                val row = LinkedHashMap<String, JsonElement>(columns.size)
                for (colIdx in columns.indices) {
                    val colName = columns[colIdx]
                    row[colName] = when (cursor.getType(colIdx)) {
                        android.database.Cursor.FIELD_TYPE_NULL -> JsonNull
                        android.database.Cursor.FIELD_TYPE_INTEGER -> JsonPrimitive(cursor.getLong(colIdx))
                        android.database.Cursor.FIELD_TYPE_FLOAT -> JsonPrimitive(cursor.getDouble(colIdx))
                        android.database.Cursor.FIELD_TYPE_STRING -> JsonPrimitive(cursor.getString(colIdx).orEmpty())
                        else -> JsonNull
                    }
                }
                rows.add(JsonObject(row))
            }
        }
        return JsonArray(rows)
    }

    override fun call(authority: String, method: String, arg: String?, extras: JsonObject?): JsonObject? {
        val bundle = extras?.let { jsonToBundle(it) }
        val result = context.contentResolver.call(authority, method, arg, bundle) ?: return null
        val map = LinkedHashMap<String, JsonElement>()
        @Suppress("DEPRECATION")
        for (key in result.keySet()) {
            @Suppress("DEPRECATION")
            val value = result.get(key)
            map[key] = when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Int -> JsonPrimitive(value)
                is Long -> JsonPrimitive(value)
                is Float -> JsonPrimitive(value.toDouble())
                is Double -> JsonPrimitive(value)
                is String -> JsonPrimitive(value)
                else -> JsonPrimitive(value.toString())
            }
        }
        return JsonObject(map)
    }

    private fun jsonToBundle(obj: JsonObject): Bundle = Bundle().apply {
        for ((k, v) in obj) {
            if (v is JsonPrimitive) {
                when {
                    v.isString -> putString(k, v.content)
                    v.booleanOrNull != null -> putBoolean(k, v.booleanOrNull!!)
                    v.intOrNull != null -> putInt(k, v.intOrNull!!)
                    v.longOrNull != null -> putLong(k, v.longOrNull!!)
                    v.doubleOrNull != null -> putDouble(k, v.doubleOrNull!!)
                }
            }
        }
    }
}
