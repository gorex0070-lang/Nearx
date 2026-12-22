package com.example.domain

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max

/**
 * Compresses Photo Picker selections into small base64 JPEG data URIs (<= ~150 KB)
 * for direct inline previews when Firebase Storage is not yet provisioned.
 * In production, replace upload target with Firebase Storage download URLs.
 */
object ImageCodec {
    private const val PREFIX = "data:image/jpeg;base64,"
    private const val MAX_BYTES = 160_000

    suspend fun encodeCompressedUri(
        context: Context,
        uri: Uri,
        maxDimensionPx: Int = 640
    ): String? = withContext(Dispatchers.IO) {
        try {
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@withContext null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            val maxSide = max(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxSide / sampleSize > maxDimensionPx * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@withContext null
            val scaled = scaleDown(decoded, maxDimensionPx)
            var quality = 78
            var encoded: ByteArray
            do {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                encoded = out.toByteArray()
                quality -= 12
            } while (encoded.size > MAX_BYTES && quality >= 30)
            if (scaled !== decoded) decoded.recycle()
            scaled.recycle()
            if (encoded.size > MAX_BYTES) return@withContext null
            PREFIX + Base64.encodeToString(encoded, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    fun decodeBitmap(dataUrl: String?): Bitmap? {
        if (dataUrl.isNullOrBlank() || !dataUrl.startsWith(PREFIX)) return null
        return try {
            val bytes = Base64.decode(dataUrl.removePrefix(PREFIX), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        if (longest <= maxDim) return bitmap
        val scale = maxDim.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (w * scale).toInt().coerceAtLeast(1),
            (h * scale).toInt().coerceAtLeast(1),
            true
        )
    }
}
