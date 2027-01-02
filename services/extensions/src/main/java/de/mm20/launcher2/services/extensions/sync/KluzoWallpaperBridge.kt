package de.mm20.launcher2.services.extensions.sync

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.ParcelFileDescriptor
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

interface KluzoWallpaperBridge {
    fun captureSystemWallpaperPng(): ByteArray?
    fun restoreWallpaper(bytes: ByteArray): Boolean
}

class AndroidKluzoWallpaperBridge(
    private val context: Context,
) : KluzoWallpaperBridge {

    override fun captureSystemWallpaperPng(): ByteArray? {
        val manager = try {
            WallpaperManager.getInstance(context)
        } catch (_: Throwable) {
            return null
        }

        // First try reading the wallpaper file directly (works when system permits).
        try {
            val pfd = manager.getWallpaperFile(WallpaperManager.FLAG_SYSTEM)
            if (pfd != null) {
                pfd.use { descriptor ->
                    ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
                        val bytes = readBounded(input, MAX_WALLPAPER_CAPTURE_BYTES)
                        if (bytes != null && bytes.isNotEmpty()) {
                            return bytes
                        }
                    }
                }
            }
        } catch (_: SecurityException) {
            // Android 13+ blocks direct wallpaper reading without All Files Access.
        } catch (_: Throwable) {
            // Fall through to drawable attempt.
        }

        // Fallback: render drawable to PNG when allowed.
        return try {
            val drawable = manager.drawable ?: return null
            val width = drawable.intrinsicWidth.coerceIn(1, 2160)
            val height = drawable.intrinsicHeight.coerceIn(1, 3840)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            val out = ByteArrayOutputStream()
            val ok = bitmap.compress(Bitmap.CompressFormat.PNG, 95, out)
            bitmap.recycle()
            if (ok && out.size() in 1..MAX_WALLPAPER_CAPTURE_BYTES) out.toByteArray() else null
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    override fun restoreWallpaper(bytes: ByteArray): Boolean {
        if (bytes.isEmpty() || bytes.size > MAX_WALLPAPER_RESTORE_BYTES) return false
        return try {
            val manager = WallpaperManager.getInstance(context)
            ByteArrayInputStream(bytes).use { input ->
                manager.setStream(input, null, true, WallpaperManager.FLAG_SYSTEM)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun readBounded(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read < 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    companion object {
        const val MAX_WALLPAPER_CAPTURE_BYTES = 16 * 1024 * 1024
        const val MAX_WALLPAPER_RESTORE_BYTES = 20 * 1024 * 1024
    }
}
