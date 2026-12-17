package com.tzerone.tzphotoedit.model

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.LruCache
import androidx.core.content.ContextCompat
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import com.tzerone.tzphotoedit.model.AppStorageManager.AUTO_SAVE_CYCLE_MS
import com.tzerone.tzphotoedit.model.AppStorageManager.AUTO_SAVE_TIER_LABELS
import com.tzerone.tzphotoedit.model.AppStorageManager.AUTO_SAVE_TIER_MS
import com.tzerone.tzphotoedit.model.AppStorageManager.AutoSaveEntry
import com.tzerone.tzphotoedit.model.AppStorageManager.DIR_ZIP
import com.tzerone.tzphotoedit.model.AppStorageManager.EXT_LEGACY_PROJECT
import com.tzerone.tzphotoedit.model.AppStorageManager.EXT_PROJECT
import com.tzerone.tzphotoedit.model.AppStorageManager.JsonFolderType
import com.tzerone.tzphotoedit.model.AppStorageManager.MAX_AUTO_SAVE_FILES
import com.tzerone.tzphotoedit.model.AppStorageManager.ROOT_FOLDER_NAME
import com.tzerone.tzphotoedit.model.AppStorageManager.buildPortableTzBytes
import com.tzerone.tzphotoedit.model.AppStorageManager.deleteProjectArtifacts
import com.tzerone.tzphotoedit.model.AppStorageManager.ensureAllFolders
import com.tzerone.tzphotoedit.model.AppStorageManager.extractProjectJsonStringFromFile
import com.tzerone.tzphotoedit.model.AppStorageManager.formatAutoSaveSlotLabel
import com.tzerone.tzphotoedit.model.AppStorageManager.getAutoSaveDir
import com.tzerone.tzphotoedit.model.AppStorageManager.getCachedThumbnail
import com.tzerone.tzphotoedit.model.AppStorageManager.getJsonFolderDir
import com.tzerone.tzphotoedit.model.AppStorageManager.getRootDir
import com.tzerone.tzphotoedit.model.AppStorageManager.getZipDir
import com.tzerone.tzphotoedit.model.AppStorageManager.hasDirectRootStorageAccess
import com.tzerone.tzphotoedit.model.AppStorageManager.isZipFileHeader
import com.tzerone.tzphotoedit.model.AppStorageManager.knownHasAutoSaveHistory
import com.tzerone.tzphotoedit.model.AppStorageManager.lastAutoSaveHash
import com.tzerone.tzphotoedit.model.AppStorageManager.lastAutoSaveHistoryTimeMs
import com.tzerone.tzphotoedit.model.AppStorageManager.listJsonFiles
import com.tzerone.tzphotoedit.model.AppStorageManager.pendingAutoSaveHistory
import com.tzerone.tzphotoedit.model.AppStorageManager.presetThumbCache
import com.tzerone.tzphotoedit.model.AppStorageManager.pruneAutoSaveHistory
import com.tzerone.tzphotoedit.model.AppStorageManager.readProjectStateFromFile
import com.tzerone.tzphotoedit.model.AppStorageManager.sanitizeFileName
import com.tzerone.tzphotoedit.model.AppStorageManager.saveJsonToFolder
import com.tzerone.tzphotoedit.model.AppStorageManager.saveThumbnailForProject
import com.tzerone.tzphotoedit.model.AppStorageManager.saveUniqueJsonToFolder
import com.tzerone.tzphotoedit.model.AppStorageManager.selectExpiredAutoSaveFilesTiered
import com.tzerone.tzphotoedit.model.AppStorageManager.sortAutoSaveFilesNewestFirst
import com.tzerone.tzphotoedit.model.AppStorageManager.thumbCache
import com.tzerone.tzphotoedit.model.AppStorageManager.thumbCacheKey

internal fun AppStorageManager.thumbCacheKeyImpl(file: File): String = "${file.absolutePath}:${file.lastModified()}:${file.length()}"

    internal fun getThumbnailCacheFile(context: Context, projectFile: File): File {
    val dir = File(context.filesDir, "project_thumbs").apply { mkdirs() }
    val hash = projectFile.absolutePath.hashCode().toUInt().toString(16)
    return File(dir, "${sanitizeFileName(projectFile.nameWithoutExtension, "p")}_${hash}.png")
}

internal fun AppStorageManager.getCachedThumbnailImpl(file: File): Bitmap? {
    val bmp = thumbCache.get(thumbCacheKey(file)) ?: return null
    return if (!bmp.isRecycled) bmp else null
}

internal fun AppStorageManager.getCachedPresetThumbImpl(uri: String): Bitmap? {
    val bmp = presetThumbCache.get(uri) ?: return null
    return if (!bmp.isRecycled) bmp else null
}

internal fun AppStorageManager.putCachedPresetThumbImpl(uri: String, bmp: Bitmap) {
    if (!bmp.isRecycled) {
        presetThumbCache.put(uri, bmp)
    }
}

internal fun AppStorageManager.saveThumbnailForProjectImpl(context: Context, projectFile: File, bmp: Bitmap) {
    if (bmp.isRecycled) return
    val thumbFile = getThumbnailCacheFile(context, projectFile)
    runCatching {
        FileOutputStream(thumbFile).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        thumbFile.setLastModified(projectFile.lastModified())
    }
    thumbCache.put(thumbCacheKey(projectFile), bmp)
}

internal fun AppStorageManager.loadOrRenderThumbnailImpl(context: Context, projectFile: File): Bitmap? {
    getCachedThumbnail(projectFile)?.let { return it }

    val thumbFile = getThumbnailCacheFile(context, projectFile)
    if (thumbFile.exists() && thumbFile.lastModified() >= projectFile.lastModified()) {
        BitmapFactory.decodeFile(thumbFile.absolutePath)?.let { decoded ->
            thumbCache.put(thumbCacheKey(projectFile), decoded)
            return decoded
        }
    }

    // Fast-path: read embedded thumb.png directly from the single-file .tz archive
    if (isZipFileHeader(projectFile)) {
        runCatching {
            ZipFile(projectFile).use { zip ->
                val entry = zip.getEntry("thumb.png") ?: return@use null
                zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()?.let { decoded ->
            saveThumbnailForProject(context, projectFile, decoded)
            return decoded
        }
    }

    // Legacy sidecar support
    val legacyThumb = File(projectFile.parentFile, "${projectFile.nameWithoutExtension}.png")
    if (legacyThumb.exists() && legacyThumb.lastModified() >= projectFile.lastModified()) {
        BitmapFactory.decodeFile(legacyThumb.absolutePath)?.let { decoded ->
            thumbCache.put(thumbCacheKey(projectFile), decoded)
            return decoded
        }
    }

    return runCatching {
        val isZip = isZipFileHeader(projectFile)
        val proj = readProjectStateFromFile(context, projectFile, extractAssetsToLocalDir = isZip)
        val bmp = PixelLabRenderer.renderProjectPreviewBitmap(
            context = context,
            project = proj,
            maxDim = 220,
            includeAllArtboards = true
        )
        saveThumbnailForProject(context, projectFile, bmp)
        bmp
    }.getOrNull()
}

// =========================================================================
// Auto Save & Auto Save History (.tz snapshots)
// =========================================================================

@Volatile
internal var lastAutoSavePackageHash: Int = 0

@Synchronized
internal fun AppStorageManager.writeAutoSaveSnapshotImpl(context: Context, project: ProjectState, forceHistory: Boolean = false) {
    val snapshotJson = runCatching { project.toJson().toString() }.getOrNull() ?: return
    val hash = snapshotJson.hashCode()
    val autosaveFile = File(context.filesDir, "autosave.tz")
    val dir = getAutoSaveDir(context)
    val existingHistoryFiles = dir.listFiles { f ->
        f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
    }?.toList().orEmpty()
    val hasAnyHistory = existingHistoryFiles.isNotEmpty()
    knownHasAutoSaveHistory = hasAnyHistory

    val latestUpToDate = hash == lastAutoSavePackageHash && autosaveFile.exists() && autosaveFile.length() > 0L
    val historyUpToDate = hasAnyHistory && hash == lastAutoSaveHash
    if (latestUpToDate && historyUpToDate) {
        pendingAutoSaveHistory = false
        return
    }

    val now = System.currentTimeMillis()
    val sortedExisting = if (hasAnyHistory) sortAutoSaveFilesNewestFirst(existingHistoryFiles) else emptyList()
    val newestExisting = sortedExisting.firstOrNull()
    val lastHistoryTs = if (lastAutoSaveHistoryTimeMs > 0L) {
        lastAutoSaveHistoryTimeMs
    } else {
        newestExisting?.lastModified() ?: 0L
    }
    val elapsed = (now - lastHistoryTs).coerceAtLeast(0L)
    val shouldRecordHistory = !historyUpToDate && (forceHistory || !hasAnyHistory || elapsed >= AUTO_SAVE_CYCLE_MS)

    // Render preview thumbnail whenever history or autosave package updates so Recovery & History open instantly
    val thumbBmp = if (shouldRecordHistory || !latestUpToDate) {
        runCatching {
            PixelLabRenderer.renderProjectPreviewBitmap(
                context = context,
                project = project,
                maxDim = 320,
                includeAllArtboards = true
            )
        }.getOrNull()
    } else {
        null
    }
    val thumbPngBytes = thumbBmp?.let { bmp ->
        runCatching {
            ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                out.toByteArray()
            }
        }.getOrNull()
    }

    val packageBytes = runCatching {
        buildPortableTzBytes(
            project = project,
            readFileBytes = { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists() && f.isFile) f.readBytes() else null
                }.getOrNull()
            },
            context = context,
            embeddedThumbPng = thumbPngBytes
        )
    }.getOrElse { snapshotJson.toByteArray(Charsets.UTF_8) }

    if (!latestUpToDate || thumbPngBytes != null) {
        val wroteLatest = runCatching {
            autosaveFile.writeBytes(packageBytes)
            true
        }.getOrDefault(false)
        if (wroteLatest) {
            lastAutoSavePackageHash = hash
            if (thumbBmp != null && !thumbBmp.isRecycled) {
                saveThumbnailForProject(context, autosaveFile, thumbBmp)
            }
        }
    }

    if (shouldRecordHistory) {
        val replaceNewestInPlace = forceHistory && newestExisting != null && elapsed < AUTO_SAVE_CYCLE_MS
        val writtenFile = runCatching {
            val targetFile = if (replaceNewestInPlace) {
                getThumbnailCacheFile(context, newestExisting).delete()
                thumbCache.remove(thumbCacheKey(newestExisting))
                newestExisting
            } else {
                val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date(now))
                var outFile = File(dir, "AutoSave_${stamp}.$EXT_PROJECT")
                var suffix = 1
                while (outFile.exists()) {
                    outFile = File(dir, "AutoSave_${stamp}_${suffix}.$EXT_PROJECT")
                    suffix++
                }
                outFile
            }
            targetFile.writeBytes(packageBytes)
            targetFile.setLastModified(now)
            targetFile
        }.getOrNull()

        if (writtenFile != null) {
            lastAutoSaveHash = hash
            lastAutoSaveHistoryTimeMs = now
            pendingAutoSaveHistory = false
            knownHasAutoSaveHistory = true
            if (thumbBmp != null && !thumbBmp.isRecycled) {
                saveThumbnailForProject(context, writtenFile, thumbBmp)
            }
            pruneAutoSaveHistory(context, dir, now)
        } else {
            pendingAutoSaveHistory = true
        }
    } else {
        pendingAutoSaveHistory = !historyUpToDate
    }
}

internal fun AppStorageManager.deleteProjectArtifactsImpl(context: Context?, file: File) {
    runCatching {
        val legacySidecar = File(file.parentFile, "${file.nameWithoutExtension}.png")
        if (legacySidecar.exists()) legacySidecar.delete()
        if (context != null) {
            getThumbnailCacheFile(context, file).delete()
        }
        thumbCache.remove(thumbCacheKey(file))
        file.delete()
    }
}

internal fun AppStorageManager.sortAutoSaveFilesNewestFirstImpl(files: List<File>): List<File> {
    return files.sortedWith(
        compareByDescending<File> { it.lastModified() }
            .thenByDescending { it.name }
    )
}

internal fun AppStorageManager.selectExpiredAutoSaveFilesFifoImpl(
        files: List<File>,
        maxEntries: Int = MAX_AUTO_SAVE_FILES
    ): List<File> {
    val sorted = sortAutoSaveFilesNewestFirst(files)
    return if (sorted.size > maxEntries) sorted.drop(maxEntries) else emptyList()
}

/**
 * Selects expired auto-save files while preserving a strict [maxEntries] cap (10)
 * across tiered rolling interval slots (5s, 15s, 30s, 1m, 2m, 3m, 5m, 10m, 15m, 30m).
 * Always keeps the newest snapshot at index 0, anchors older snapshots closest to each
 * populated interval tier, fills remaining slots with the newest remaining snapshots,
 * and expires everything else from the back/redundant buckets.
 */
internal fun AppStorageManager.selectExpiredAutoSaveFilesTieredImpl(
        files: List<File>,
        nowMs: Long = System.currentTimeMillis(),
        maxEntries: Int = MAX_AUTO_SAVE_FILES
): List<File> {
    val sorted = sortAutoSaveFilesNewestFirst(files)
    if (sorted.size <= maxEntries) return emptyList()

    val maxTierAgeMs = AUTO_SAVE_TIER_MS.last()
    val retained = LinkedHashSet<File>(maxEntries)
    // Slot 0 (5s front slot): always keep newest snapshot
    retained.add(sorted.first())

    // Anchor snapshots closest to each subsequent rolling interval tier (15s .. 30m)
    for (tierIdx in 1 until AUTO_SAVE_TIER_MS.size) {
        if (retained.size >= maxEntries) break
        val targetMs = AUTO_SAVE_TIER_MS[tierIdx]
        val prevTargetMs = AUTO_SAVE_TIER_MS[tierIdx - 1]
        val minAge = (prevTargetMs + targetMs) / 2L
        val maxAge = if (tierIdx + 1 < AUTO_SAVE_TIER_MS.size) {
            (targetMs + AUTO_SAVE_TIER_MS[tierIdx + 1]) / 2L
        } else {
            maxTierAgeMs + 600_000L
        }
        var best: File? = null
        var bestDelta = Long.MAX_VALUE
        for (candidate in sorted) {
            if (candidate in retained) continue
            val age = (nowMs - candidate.lastModified()).coerceAtLeast(0L)
            if (age in minAge..maxAge) {
                val delta = kotlin.math.abs(age - targetMs)
                if (delta < bestDelta) {
                    bestDelta = delta
                    best = candidate
                }
            }
        }
        if (best != null) {
            retained.add(best)
        }
    }

    // Fill any remaining slots (up to maxEntries) with the newest unselected snapshots
    for (candidate in sorted) {
        if (retained.size >= maxEntries) break
        retained.add(candidate)
    }

    return sorted.filterNot { it in retained }
}

internal fun AppStorageManager.formatAutoSaveSlotLabelImpl(slotIndex: Int, ageMs: Long): String {
    val safeAge = ageMs.coerceAtLeast(0L)
    if (slotIndex in AUTO_SAVE_TIER_LABELS.indices) {
        val baseSlot = AUTO_SAVE_TIER_LABELS[slotIndex]
        return when {
            safeAge < 60_000L -> {
                val secs = (safeAge / 1_000L).coerceAtLeast(5L)
                if (slotIndex == 0 && safeAge < 12_000L) "5s slot" else "$baseSlot • ${secs}s ago"
            }
            safeAge < 3_600_000L -> {
                val mins = (safeAge / 60_000L).coerceAtLeast(1L)
                "$baseSlot • ${mins}m ago"
            }
            safeAge < 86_400_000L -> {
                val hrs = (safeAge / 3_600_000L).coerceAtLeast(1L)
                "$baseSlot • ${hrs}h ago"
            }
            else -> {
                val days = (safeAge / 86_400_000L).coerceAtLeast(1L)
                "$baseSlot • ${days}d ago"
            }
        }
    }
    return ""
}

internal fun AppStorageManager.pruneAutoSaveHistoryImpl(context: Context?, dir: File, nowMs: Long = System.currentTimeMillis()) {
    val rawFiles = dir.listFiles { f ->
        f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
    }?.toList() ?: return
    selectExpiredAutoSaveFilesTiered(rawFiles, nowMs, MAX_AUTO_SAVE_FILES).forEach { oldFile ->
        deleteProjectArtifacts(context, oldFile)
    }
}

internal fun AppStorageManager.listAutoSaveEntriesImpl(context: Context): List<AutoSaveEntry> {
    ensureAllFolders(context)
    val dir = getAutoSaveDir(context)
    val now = System.currentTimeMillis()
    pruneAutoSaveHistory(context, dir, now)
    val rawFiles = dir.listFiles { f ->
        f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
    }?.toList().orEmpty()
    val files = sortAutoSaveFilesNewestFirst(rawFiles).take(MAX_AUTO_SAVE_FILES)
    knownHasAutoSaveHistory = files.isNotEmpty()
    return files.mapIndexed { index, f ->
        val ts = f.lastModified()
        val slotText = formatAutoSaveSlotLabel(index, now - ts)
        runCatching {
            val raw = extractProjectJsonStringFromFile(f) ?: throw IllegalStateException("Empty snapshot")
            val obj = JSONObject(raw)
            val abArr = obj.optJSONArray("artboards")
            val abCount = if (abArr != null && abArr.length() > 0) abArr.length() else 1
            AutoSaveEntry(
                file = f,
                projectName = obj.optString("name").ifBlank { f.nameWithoutExtension },
                width = obj.optInt("width", 1280),
                height = obj.optInt("height", 1280),
                layerCount = obj.optJSONArray("layers")?.length() ?: 0,
                timestamp = ts,
                slotLabel = slotText,
                artboardCount = abCount
            )
        }.getOrElse {
            AutoSaveEntry(f, f.nameWithoutExtension, 1280, 1280, 0, ts, slotLabel = slotText, artboardCount = 1)
        }
    }
}

internal fun AppStorageManager.deleteAutoSaveFileImpl(context: Context, file: File) {
    deleteProjectArtifacts(context, file)
    val remaining = getAutoSaveDir(context).listFiles { f ->
        f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
    }?.isNotEmpty() == true
    knownHasAutoSaveHistory = remaining
}

internal fun AppStorageManager.clearAutoSaveHistoryImpl(context: Context) {
    getAutoSaveDir(context).listFiles()?.forEach { file ->
        deleteProjectArtifacts(context, file)
    }
    lastAutoSaveHash = 0
    lastAutoSavePackageHash = 0
    lastAutoSaveHistoryTimeMs = 0L
    pendingAutoSaveHistory = false
    knownHasAutoSaveHistory = false
}

// =========================================================================
// JSON Files (Colors, Gradients, My Text Styles) & Saved Images
// =========================================================================

internal fun AppStorageManager.listJsonFilesImpl(context: Context, type: JsonFolderType): List<File> {
    ensureAllFolders(context)
    val dir = getJsonFolderDir(context, type)
    return dir.listFiles { f -> f.isFile && f.extension.equals("json", true) }
        ?.sortedByDescending { it.lastModified() }
        ?: emptyList()
}

internal fun AppStorageManager.listSettingsBackupFilesImpl(context: Context): List<File> =
    listJsonFiles(context, JsonFolderType.SETTINGS_BACKUPS)

internal fun AppStorageManager.saveJsonToFolderImpl(
        context: Context,
        type: JsonFolderType,
        rawFileName: String,
        jsonContent: String
    ): File? {
    ensureAllFolders(context)
    val safeBase = sanitizeFileName(rawFileName.removeSuffix(".json"), "${type.name.lowercase(Locale.ROOT)}_${System.currentTimeMillis()}")
    val fileName = "$safeBase.json"
    val dir = getJsonFolderDir(context, type)
    if (!dir.exists()) dir.mkdirs()
    val outFile = File(dir, fileName)
    val directOk = runCatching {
        outFile.writeText(jsonContent, Charsets.UTF_8)
        true
    }.getOrDefault(false)

    // If external root wasn't directly writable, also publish to Documents/TZ Photo Edit/<Folder>
    var mediaStoreOk = false
    if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val relPath = "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/${type.folderName}/"
            val filesUri = MediaStore.Files.getContentUri("external")
            runCatching {
                context.contentResolver.delete(
                    filesUri,
                    "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                    arrayOf(fileName, relPath)
                )
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/${type.folderName}")
            }
            val uri = context.contentResolver.insert(filesUri, values)
            if (uri != null) {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(jsonContent.toByteArray(Charsets.UTF_8))
                }
                mediaStoreOk = true
            }
        }
    }
    return if (directOk) outFile else if (mediaStoreOk) outFile else null
}

internal fun AppStorageManager.saveUniqueJsonToFolderImpl(
        context: Context,
        type: JsonFolderType,
        desiredBaseName: String,
        jsonContent: String
    ): File? {
    ensureAllFolders(context)
    val safeBase = sanitizeFileName(
        desiredBaseName.removeSuffix(".json"),
        "${type.name.lowercase(Locale.ROOT)}_${System.currentTimeMillis()}"
    )
    val dir = getJsonFolderDir(context, type)
    var candidate = File(dir, "$safeBase.json")
    var suffix = 2
    while (candidate.exists()) {
        candidate = File(dir, "${safeBase}_$suffix.json")
        suffix++
    }
    return saveJsonToFolder(context, type, candidate.nameWithoutExtension, jsonContent)
}

internal fun AppStorageManager.saveBatchJsonToFolderImpl(
        context: Context,
        type: JsonFolderType,
        items: List<Pair<String, String>>
    ): List<File> {
    if (items.isEmpty()) return emptyList()
    ensureAllFolders(context)
    val saved = ArrayList<File>(items.size)
    for ((baseName, content) in items) {
        saveUniqueJsonToFolder(context, type, baseName, content)?.let { saved.add(it) }
    }
    return saved
}

internal fun AppStorageManager.saveExportedBitmapImpl(
        context: Context,
        bmp: Bitmap,
        isPng: Boolean,
        fileNameBase: String? = null
    ): Pair<Boolean, String> {
    ensureAllFolders(context)
    val ext = if (isPng) "png" else "jpg"
    val mime = if (isPng) "image/png" else "image/jpeg"
    val format = if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val base = fileNameBase?.let { sanitizeFileName(it, "TZ_$stamp") } ?: "TZ_$stamp"
    val fileName = "$base.$ext"

    // 1. Write directly into root TZ Photo Edit/ directory (never in a Saved Images subfolder)
    val rootDir = getRootDir(context)
    val localSaved = runCatching {
        val outFile = File(rootDir, fileName)
        val ok = FileOutputStream(outFile).use { out -> bmp.compress(format, 100, out) }
        if (!ok) {
            runCatching { outFile.delete() }
        }
        ok && outFile.exists() && outFile.length() > 0L
    }.getOrDefault(false)

    // 2. Register in MediaStore / Gallery directly under Pictures/TZ Photo Edit (no extra subfolder)
    val gallerySaved = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$ROOT_FOLDER_NAME")
            }
            val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            val ok = context.contentResolver.openOutputStream(uri)?.use { out ->
                bmp.compress(format, 100, out)
            } ?: false
            if (!ok) runCatching { context.contentResolver.delete(uri, null, null) }
            ok
        } else {
            @Suppress("DEPRECATION")
            val pics = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ROOT_FOLDER_NAME)
            if (pics.exists() || pics.mkdirs()) {
                val f = File(pics, fileName)
                val ok = FileOutputStream(f).use { out -> bmp.compress(format, 100, out) }
                if (!ok) {
                    runCatching { f.delete() }
                    false
                } else {
                    MediaScannerConnection.scanFile(
                        context.applicationContext,
                        arrayOf(f.absolutePath),
                        arrayOf(mime),
                        null
                    )
                    true
                }
            } else false
        }
    }.getOrDefault(false)

    val ok = localSaved || gallerySaved
    val msg = if (ok) "Saved to $ROOT_FOLDER_NAME/" else "Failed to save image"
    return ok to msg
}

internal fun AppStorageManager.saveExportedSvgImpl(
        context: Context,
        svgContent: String,
        fileNameBase: String? = null
    ): Pair<Boolean, String> {
    ensureAllFolders(context)
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val base = fileNameBase?.let { sanitizeFileName(it, "TZ_$stamp") } ?: "TZ_$stamp"
    val fileName = "$base.svg"

    val rootDir = getRootDir(context)
    val localSaved = runCatching {
        File(rootDir, fileName).writeText(svgContent, Charsets.UTF_8)
        true
    }.getOrDefault(false)

    val docsSaved = if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/svg+xml")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME")
            }
            val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: return@runCatching false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(svgContent.toByteArray(Charsets.UTF_8))
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
    } else false

    val ok = localSaved || docsSaved
    val msg = if (ok) "Saved $fileName to $ROOT_FOLDER_NAME/" else "Failed to save SVG"
    return ok to msg
}

internal fun AppStorageManager.saveExportedZipImpl(
        context: Context,
        zipFileNameBase: String,
        entries: List<Pair<String, ByteArray>>
    ): Pair<Boolean, String> {
    ensureAllFolders(context)
    if (entries.isEmpty()) return false to "Nothing to archive"
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val base = sanitizeFileName(zipFileNameBase, "TZ_Artboards_$stamp")
    val fileName = "$base.zip"

    fun writeZipTo(stream: java.io.OutputStream) {
        ZipOutputStream(stream).use { zos ->
            for ((entryName, bytes) in entries) {
                zos.putNextEntry(ZipEntry(entryName))
                zos.write(bytes)
                zos.closeEntry()
            }
            zos.finish()
        }
    }

    // Write strictly inside TZ Photo Edit/ZIP/ (never cluttering Download)
    val zipDir = getZipDir(context)
    val localSaved = runCatching {
        val outFile = File(zipDir, fileName)
        FileOutputStream(outFile).use { out -> writeZipTo(out) }
        outFile.exists() && outFile.length() > 0L
    }.getOrDefault(false)

    // If external root isn't directly writable, publish to Documents/TZ Photo Edit/ZIP/ instead of Downloads
    val scopedDocsSaved = if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/zip")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME/$DIR_ZIP")
            }
            val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: return@runCatching false
            context.contentResolver.openOutputStream(uri)?.use { out -> writeZipTo(out) }
                ?: return@runCatching false
            true
        }.getOrDefault(false)
    } else false

    val ok = localSaved || scopedDocsSaved
    val msg = if (ok) "Saved $fileName to $ROOT_FOLDER_NAME/$DIR_ZIP/" else "Failed to save ZIP archive"
    return ok to msg
}

internal fun AppStorageManager.saveExportedDocumentImpl(
    context: Context,
    bytes: ByteArray,
    extension: String,
    mimeType: String,
    fileNameBase: String? = null
): Pair<Boolean, String> {
    ensureAllFolders(context)
    val ext = extension.trimStart('.').lowercase(Locale.ROOT).ifBlank { "bin" }
    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    val base = fileNameBase?.let { sanitizeFileName(it, "TZ_$stamp") } ?: "TZ_$stamp"
    val fileName = "$base.$ext"

    val rootDir = getRootDir(context)
    val localSaved = runCatching {
        File(rootDir, fileName).writeBytes(bytes)
        true
    }.getOrDefault(false)

    val docsSaved = if (!hasDirectRootStorageAccess(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_DOCUMENTS}/$ROOT_FOLDER_NAME")
            }
            val uri = context.contentResolver.insert(MediaStore.Files.getContentUri("external"), values)
                ?: return@runCatching false
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(bytes)
            } ?: return@runCatching false
            true
        }.getOrDefault(false)
    } else false

    val ok = localSaved || docsSaved
    val msg = if (ok) "Saved $fileName to $ROOT_FOLDER_NAME/" else "Failed to save ${ext.uppercase(Locale.ROOT)}"
    return ok to msg
}
