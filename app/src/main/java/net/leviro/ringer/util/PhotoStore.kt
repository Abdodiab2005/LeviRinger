package net.leviro.ringer.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Caller photos live as 512 px square JPEG copies in private storage, so a revoked content URI
 * or a deleted gallery file never removes a contact's photo.
 */
object PhotoStore {
    private const val SIZE = 512

    private fun dir(context: Context): File =
        File(context.filesDir, "photos").apply { if (!exists()) mkdirs() }

    /** Decodes [source] upright, crops the center square, saves it; returns the new path, or null on failure. */
    fun copyIn(context: Context, source: Uri): String? = try {
        val decoded = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, source)) { decoder, info, _ ->
            val scale = SIZE.toFloat() / minOf(info.size.width, info.size.height)
            if (scale < 1f) {
                decoder.setTargetSize((info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1))
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val side = minOf(decoded.width, decoded.height)
        val square = Bitmap.createBitmap(decoded, (decoded.width - side) / 2, (decoded.height - side) / 2, side, side)
        val dest = File(dir(context), "ph_${UUID.randomUUID()}.jpg")
        dest.outputStream().use { square.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        dest.absolutePath
    } catch (e: Exception) {
        null
    }

    /** Deletes a photo only if it lives in the photo folder. */
    fun deleteIfOwned(context: Context, path: String?) {
        if (path == null) return
        val f = File(path)
        if (f.parentFile == dir(context) && f.exists()) f.delete()
    }

    /** Loads a stored photo at least [sizePx] wide when the file allows, or null when there is none. */
    fun load(path: String?, sizePx: Int): Bitmap? {
        if (path == null) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= sizePx) sample *= 2
        return BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}
