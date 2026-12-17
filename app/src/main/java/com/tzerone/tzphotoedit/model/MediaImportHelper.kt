package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * Handles media URI inspection, local cache copying, EXIF orientation normalization,
 * and downscaled dimension protection off the main UI thread.
 */
object MediaImportHelper {

    private val importCounter = AtomicInteger(0)

    val RASTER_MIME_TYPES: Array<String> = arrayOf(
        "image/png",
        "image/jpeg",
        "image/jpg",
        "image/webp",
        "image/gif",
        "image/bmp",
        "image/heic",
        "image/heif"
    )

    fun nextSequenceId(): Int = importCounter.incrementAndGet()

    fun isSvgUri(context: Context, uri: Uri): Boolean {
        val resolver = context.contentResolver
        val mime = runCatching { resolver.getType(uri) }.getOrNull()?.lowercase()?.trim()
        if (mime != null && (mime == "image/svg+xml" || mime.contains("svg"))) {
            return true
        }
        val rawName = runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment
        if (!rawName.isNullOrBlank() && rawName.substringBefore('?').lowercase().endsWith(".svg")) {
            return true
        }
        return runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                val buf = ByteArray(512)
                val read = stream.read(buf)
                if (read > 0) {
                    val head = String(buf, 0, read, Charsets.UTF_8).lowercase()
                    head.contains("<svg")
                } else false
            } ?: false
        }.getOrDefault(false)
    }

    fun resolveUriDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        cursor.getString(idx)?.substringBeforeLast('.')?.trim()?.takeIf { it.isNotEmpty() }
                    } else null
                } else null
            }
        }.getOrNull()
    }

    fun detectImageExtensionFromBytes(head: ByteArray, length: Int = head.size): String? {
        if (length >= 4 &&
            (head[0].toInt() and 0xFF) == 0x89 &&
            head[1].toInt() == 0x50 &&
            head[2].toInt() == 0x4E &&
            head[3].toInt() == 0x47
        ) {
            return "png"
        }
        if (length >= 3 &&
            (head[0].toInt() and 0xFF) == 0xFF &&
            (head[1].toInt() and 0xFF) == 0xD8 &&
            (head[2].toInt() and 0xFF) == 0xFF
        ) {
            return "jpg"
        }
        if (length >= 12 &&
            head[0].toInt() == 0x52 && head[1].toInt() == 0x49 &&
            head[2].toInt() == 0x46 && head[3].toInt() == 0x46 &&
            head[8].toInt() == 0x57 && head[9].toInt() == 0x45 &&
            head[10].toInt() == 0x42 && head[11].toInt() == 0x50
        ) {
            return "webp"
        }
        if (length >= 4 &&
            head[0].toInt() == 0x47 && head[1].toInt() == 0x49 &&
            head[2].toInt() == 0x46 && head[3].toInt() == 0x38
        ) {
            return "gif"
        }
        if (length >= 2 && head[0].toInt() == 0x42 && head[1].toInt() == 0x4D) {
            return "bmp"
        }
        return null
    }

    fun detectImageExtension(context: Context, uri: Uri, headBytes: ByteArray? = null, headLen: Int = 0): String {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase()?.trim()
        when (mime) {
            "image/png" -> return "png"
            "image/jpeg", "image/jpg" -> return "jpg"
            "image/webp" -> return "webp"
            "image/gif" -> return "gif"
            "image/bmp", "image/x-ms-bmp" -> return "bmp"
            "image/heic" -> return "heic"
            "image/heif" -> return "heif"
        }
        val rawName = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull() ?: uri.lastPathSegment
        val nameExt = rawName?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase()?.trim()
        if (nameExt != null && nameExt in setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "heic", "heif")) {
            return if (nameExt == "jpeg") "jpg" else nameExt
        }
        if (headBytes != null && headLen > 0) {
            detectImageExtensionFromBytes(headBytes, headLen)?.let { return it }
        }
        return "png"
    }

    fun copyUriToLocalCache(context: Context, uri: Uri, prefix: String): String? =
        copyUriToLocalDir(context, uri, "media", prefix)

    fun copyUriToLocalDir(context: Context, uri: Uri, subDir: String, prefix: String): String? {
        if (isSvgUri(context, uri)) return null
        return runCatching {
            val seq = importCounter.incrementAndGet()
            val probeHead = ByteArray(16)
            var probeLen = 0
            val tmpFile = File(context.filesDir, "$subDir/${prefix}_${System.currentTimeMillis()}_${seq}.tmp").apply {
                parentFile?.mkdirs()
            }
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmpFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    var read = input.read(buf)
                    while (read >= 0) {
                        if (read > 0) {
                            if (probeLen < probeHead.size) {
                                val take = minOf(probeHead.size - probeLen, read)
                                System.arraycopy(buf, 0, probeHead, probeLen, take)
                                probeLen += take
                            }
                            output.write(buf, 0, read)
                        }
                        read = input.read(buf)
                    }
                }
            } ?: run {
                runCatching { tmpFile.delete() }
                return null
            }

            val ext = detectImageExtension(context, uri, probeHead, probeLen)
            val file = File(context.filesDir, "$subDir/${prefix}_${System.currentTimeMillis()}_${seq}.$ext")
            if (!tmpFile.renameTo(file)) {
                tmpFile.copyTo(file, overwrite = true)
                runCatching { tmpFile.delete() }
            }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                runCatching { file.delete() }
                return null
            }
            normalizeImageFileOrientation(file.absolutePath)
            file.absolutePath
        }.getOrNull()
    }

    fun normalizeImageFileOrientation(path: String) {
        val file = File(path)
        if (!file.exists() || !file.isFile) return
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return

            val exif = ExifInterface(path)
            val orientation = exif.getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            val m = Matrix()
            var hasTransform = true
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.preScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.preScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    m.preScale(-1f, 1f)
                    m.postRotate(270f)
                }
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    m.preScale(-1f, 1f)
                    m.postRotate(90f)
                }
                else -> hasTransform = false
            }
            if (!hasTransform) return

            var sample = 1
            var src: Bitmap? = null
            for (attempt in 0..3) {
                val decodeOpts = BitmapFactory.Options().apply {
                    inSampleSize = sample
                }
                src = try {
                    BitmapFactory.decodeFile(path, decodeOpts)
                } catch (_: OutOfMemoryError) {
                    null
                }
                if (src != null) break
                sample *= 2
            }
            if (src == null) return
            val oriented = try {
                Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            } catch (_: OutOfMemoryError) {
                src
            }
            val useJpeg = (file.extension.equals("jpg", ignoreCase = true) ||
                file.extension.equals("jpeg", ignoreCase = true)) && !oriented.hasAlpha()
            val format = if (useJpeg) {
                Bitmap.CompressFormat.JPEG
            } else {
                Bitmap.CompressFormat.PNG
            }
            FileOutputStream(file).use { out ->
                oriented.compress(format, 100, out)
            }
            if (oriented !== src && !oriented.isRecycled) oriented.recycle()
            if (!src.isRecycled) src.recycle()
        }
    }

    fun readBitmapDimensions(path: String): Pair<Int, Int> {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        return (opts.outWidth.takeIf { it > 0 } ?: 480) to (opts.outHeight.takeIf { it > 0 } ?: 480)
    }

    fun normalizeCapturedCameraImage(file: File): String {
        normalizeImageFileOrientation(file.absolutePath)
        return file.absolutePath
    }
}
