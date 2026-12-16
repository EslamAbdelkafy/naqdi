package com.example.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.example.data.AttachmentModel
import com.example.data.newUid
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Memory-safe attachment encoding and downsampled bitmap decoding utilities.
 *
 * Prevents OutOfMemoryError by:
 * 1. Streaming URI inputs with a strict upper byte limit (never calling unbounded readBytes()).
 * 2. Downsampling & compressing large receipt images before Base64 encoding.
 * 3. Decoding viewer bitmaps with inJustDecodeBounds + power-of-two inSampleSize.
 */
object AttachmentCodec {

    const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024 // 8 MB final stored cap
    const val MAX_IMAGE_INPUT_BYTES = 16 * 1024 * 1024 // 16 MB pre-compression cap
    const val MAX_STORED_IMAGE_DIMENSION = 1600
    const val MAX_VIEWER_IMAGE_DIMENSION = 2048
    private const val COMPRESS_THRESHOLD_BYTES = 350 * 1024 // Re-encode images larger than 350 KB
    private const val JPEG_QUALITY = 82

    /**
     * Reads up to [maxBytes] from [input]. Returns null immediately if the stream exceeds [maxBytes].
     */
    fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray? {
        if (maxBytes <= 0) return null
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Computes a power-of-two [BitmapFactory.Options.inSampleSize] so neither dimension
     * substantially exceeds [maxDimension].
     */
    fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
        if (width <= 0 || height <= 0 || maxDimension <= 0) return 1
        var inSampleSize = 1
        val largest = maxOf(width, height)
        if (largest > maxDimension) {
            while ((largest / (inSampleSize * 2)) >= maxDimension) {
                inSampleSize *= 2
            }
            if (largest / inSampleSize > maxDimension * 1.5) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    /**
     * Decodes a byte array into a downsampled [Bitmap] bounded by [maxDimension].
     * Guards against corrupt streams and [OutOfMemoryError].
     */
    fun decodeSampledBitmap(bytes: ByteArray, maxDimension: Int = MAX_VIEWER_IMAGE_DIMENSION): Bitmap? {
        if (bytes.isEmpty()) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            val opts = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(srcW, srcH, maxDimension)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Decodes a Base64 data URL (or raw Base64 payload) into a downsampled [Bitmap].
     */
    fun decodeSampledBitmapFromDataUrl(
        dataUrl: String,
        maxDimension: Int = MAX_VIEWER_IMAGE_DIMENSION
    ): Bitmap? {
        if (dataUrl.isBlank()) return null
        return try {
            val clean = if (dataUrl.contains(",")) dataUrl.substringAfter(",") else dataUrl
            val bytes = Base64.decode(clean, Base64.DEFAULT)
            decodeSampledBitmap(bytes, maxDimension)
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Reads a document or image URI safely using bounded streaming I/O, downsampling and
     * compressing large images to JPEG so receipts stay lightweight in storage and backups.
     */
    fun encodeUriToAttachment(
        context: Context,
        uri: Uri,
        displayName: String?
    ): AttachmentModel? {
        return try {
            val detectedMime = (context.contentResolver.getType(uri) ?: "image/jpeg").lowercase()
            val isImage = detectedMime.startsWith("image/")
            val isPdf = detectedMime.contains("pdf")
            if (!isImage && !isPdf) return null

            val readCap = if (isImage) MAX_IMAGE_INPUT_BYTES else MAX_ATTACHMENT_BYTES
            val rawBytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                readBoundedBytes(stream, readCap)
            } ?: return null
            if (rawBytes.isEmpty()) return null

            var finalBytes = rawBytes
            var finalMime = detectedMime
            var finalName = displayName?.takeIf { it.isNotBlank() }
                ?: if (isPdf) "receipt.pdf" else "receipt.jpg"

            if (isImage && rawBytes.size > COMPRESS_THRESHOLD_BYTES) {
                val compressed = compressImageBytes(rawBytes, MAX_STORED_IMAGE_DIMENSION, JPEG_QUALITY)
                if (compressed != null && compressed.size < rawBytes.size) {
                    finalBytes = compressed
                    finalMime = "image/jpeg"
                    if (!finalName.endsWith(".jpg", ignoreCase = true) &&
                        !finalName.endsWith(".jpeg", ignoreCase = true)
                    ) {
                        finalName = finalName.substringBeforeLast('.', finalName) + ".jpg"
                    }
                }
            }

            if (finalBytes.size > MAX_ATTACHMENT_BYTES) return null

            val b64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
            AttachmentModel(
                id = newUid("att_"),
                name = finalName.take(120),
                mime = finalMime.take(60),
                data = "data:$finalMime;base64,$b64"
            )
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun compressImageBytes(rawBytes: ByteArray, maxDim: Int, quality: Int): ByteArray? {
        val bmp = decodeSampledBitmap(rawBytes, maxDim) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            val ok = bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            if (ok) out.toByteArray() else null
        } catch (_: OutOfMemoryError) {
            null
        } catch (_: Exception) {
            null
        } finally {
            bmp.recycle()
        }
    }
}
