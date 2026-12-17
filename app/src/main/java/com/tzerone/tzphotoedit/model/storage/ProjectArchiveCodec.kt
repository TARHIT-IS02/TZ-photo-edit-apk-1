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
import com.tzerone.tzphotoedit.engine.adobe.PsdCodec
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

internal fun AppStorageManager.isZipBytesImpl(bytes: ByteArray): Boolean {
    return bytes.size >= 4 &&
        bytes[0] == 0x50.toByte() &&
        bytes[1] == 0x4B.toByte() &&
        (bytes[2] == 0x03.toByte() || bytes[2] == 0x05.toByte()) &&
        (bytes[3] == 0x04.toByte() || bytes[3] == 0x06.toByte())
}

internal fun AppStorageManager.isZipFileHeaderImpl(file: File): Boolean {
    if (!file.exists() || !file.isFile || file.length() < 4L) return false
    return runCatching {
        val header = ByteArray(4)
        file.inputStream().use { ins ->
            if (ins.read(header) < 4) return@runCatching false
        }
        isZipBytes(header)
    }.getOrDefault(false)
}

internal fun AppStorageManager.extractProjectJsonStringFromFileImpl(file: File): String? {
    if (!file.exists() || !file.isFile || file.length() <= 0L) return null
    if (isZipFileHeader(file)) {
        return runCatching {
            ZipFile(file).use { zip ->
                val entry = zip.getEntry("project.json") ?: return@use null
                zip.getInputStream(entry).use { it.readBytes().toString(Charsets.UTF_8) }
            }
        }.getOrNull()
    }
    return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
}

internal fun AppStorageManager.putStoredEntryImpl(zos: ZipOutputStream, entryName: String, data: ByteArray) {
    val crc = CRC32().apply { update(data) }.value
    val entry = ZipEntry(entryName).apply {
        method = ZipEntry.STORED
        size = data.size.toLong()
        compressedSize = data.size.toLong()
        this.crc = crc
    }
    zos.putNextEntry(entry)
    zos.write(data)
    zos.closeEntry()
}

internal fun AppStorageManager.collectReferencedLocalMediaPathsImpl(project: ProjectState): List<String> {
    val out = LinkedHashSet<String>()
    fun addIfLocal(path: String?) {
        if (!path.isNullOrBlank() && path.startsWith("/")) {
            out.add(path)
        }
    }
    addIfLocal(project.background.imageUri)
    addIfLocal(project.background.cropOriginalUri)
    for (ab in project.artboards) {
        addIfLocal(ab.background.imageUri)
        addIfLocal(ab.background.cropOriginalUri)
    }
    for (layer in project.layers) {
        when (layer) {
            is ImageLayer -> {
                addIfLocal(layer.uriString)
                addIfLocal(layer.cropOriginalUri)
            }
            is TextLayer -> addIfLocal(layer.textureUri)
            is ShapeLayer -> addIfLocal(layer.textureUri)
            else -> Unit
        }
    }
    return out.toList()
}

internal fun AppStorageManager.collectReferencedCustomFontFilesImpl(
        context: Context?,
        project: ProjectState
    ): Map<String, File> {
    val myFonts = context?.let { getMyFontsDir(it) }
        ?.listFiles { f ->
            f.isFile && f.extension.lowercase(Locale.ROOT) in setOf("ttf", "otf", "ttc")
        }.orEmpty()
    val result = LinkedHashMap<String, File>()
    for (layer in project.layers) {
        if (layer !is TextLayer) continue
        val rawFont = layer.fontName.trim()
        if (rawFont.isEmpty()) continue
        if (result.containsKey(rawFont)) continue
        val resolvedFile: File? = when {
            rawFont.startsWith("tz_font://") -> {
                val leaf = rawFont.substringAfterLast('/')
                myFonts.firstOrNull { it.name == leaf }
            }
            rawFont.startsWith("file://") -> File(rawFont.removePrefix("file://"))
            rawFont.startsWith("/") -> File(rawFont)
            else -> {
                val clean = rawFont.removePrefix("fonts/")
                myFonts.firstOrNull {
                    it.name.equals(clean, ignoreCase = true) ||
                        it.nameWithoutExtension.equals(clean, ignoreCase = true) ||
                        AssetRepository.buildFontDisplayName(it.name, false).equals(clean, ignoreCase = true)
                }
            }
        }
        if (resolvedFile != null && resolvedFile.exists() && resolvedFile.isFile) {
            result[rawFont] = resolvedFile
        }
    }
    return result
}

internal fun AppStorageManager.rewriteProjectMediaPathsImpl(project: ProjectState, pathMap: Map<String, String>): ProjectState {
    return rewriteProjectMediaAndFontPaths(project, pathMap, emptyMap())
}

internal fun AppStorageManager.rewriteProjectMediaAndFontPathsImpl(
        project: ProjectState,
        pathMap: Map<String, String>,
        fontMap: Map<String, String>
    ): ProjectState {
    if (pathMap.isEmpty() && fontMap.isEmpty()) return project
    fun mapUri(u: String?): String? = if (u != null) pathMap[u] ?: u else null
    val mappedLayers = project.layers.map { layer ->
        when (layer) {
            is ImageLayer -> {
                val mapped = pathMap[layer.uriString] ?: layer.uriString
                val mappedCropOrig = layer.cropOriginalUri?.let { pathMap[it] } ?: layer.cropOriginalUri
                if (mapped != layer.uriString || mappedCropOrig != layer.cropOriginalUri) {
                    layer.copy(uriString = mapped, cropOriginalUri = mappedCropOrig)
                } else layer
            }
            is TextLayer -> {
                val mappedTex = layer.textureUri?.let { pathMap[it] } ?: layer.textureUri
                val mappedFont = fontMap[layer.fontName] ?: layer.fontName
                if (mappedTex != layer.textureUri || mappedFont != layer.fontName) {
                    layer.copy(textureUri = mappedTex, fontName = mappedFont)
                } else layer
            }
            is ShapeLayer -> {
                val mapped = layer.textureUri?.let { pathMap[it] }
                if (mapped != null) layer.copy(textureUri = mapped) else layer
            }
            else -> layer
        }
    }
    val mappedArtboards = project.artboards.map { ab ->
        val mappedBg = mapUri(ab.background.imageUri)
        val mappedBgOrig = mapUri(ab.background.cropOriginalUri)
        if (mappedBg != ab.background.imageUri || mappedBgOrig != ab.background.cropOriginalUri) {
            ab.copy(background = ab.background.copy(imageUri = mappedBg, cropOriginalUri = mappedBgOrig))
        } else ab
    }
    val mappedRootBgUri = mapUri(project.background.imageUri)
    val mappedRootBgOrig = mapUri(project.background.cropOriginalUri)
    val mappedRootBg = if (mappedRootBgUri != project.background.imageUri || mappedRootBgOrig != project.background.cropOriginalUri) {
        project.background.copy(imageUri = mappedRootBgUri, cropOriginalUri = mappedRootBgOrig)
    } else project.background

    return project.copy(
        background = mappedRootBg,
        artboards = mappedArtboards,
        layers = mappedLayers
    )
}

internal fun AppStorageManager.buildPortableTzBytesImpl(
        project: ProjectState,
        context: Context? = null,
        embeddedThumbPng: ByteArray? = null,
        readFileBytes: (String) -> ByteArray?
    ): ByteArray {
    val localPaths = collectReferencedLocalMediaPaths(project)
    val pathToAsset = LinkedHashMap<String, String>(localPaths.size)
    val storedEntries = ArrayList<Pair<String, ByteArray>>(localPaths.size + 4)
    var assetIdx = 0
    for (path in localPaths) {
        val rawBytes = readFileBytes(path) ?: continue
        val rawName = path.substringAfterLast('/').ifBlank { "asset_${assetIdx}.png" }
        val cleanName = sanitizeFileName(rawName.substringBeforeLast('.'), "asset_$assetIdx")
        val ext = rawName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            .takeIf { it.isNotBlank() && it.length <= 8 } ?: "png"
        val entryPath = "media/asset_${assetIdx}_${cleanName}.$ext"
        pathToAsset[path] = "tz_asset://$entryPath"
        storedEntries.add(entryPath to rawBytes)
        assetIdx++
    }

    val referencedFonts = collectReferencedCustomFontFiles(context, project)
    val fontMap = LinkedHashMap<String, String>(referencedFonts.size)
    val packedFontEntries = HashMap<String, String>(referencedFonts.size)
    for ((fontKey, fontFile) in referencedFonts) {
        val existingEntry = packedFontEntries[fontFile.absolutePath]
        if (existingEntry != null) {
            fontMap[fontKey] = "tz_font://$existingEntry"
            continue
        }
        val rawFontBytes = readFileBytes(fontFile.absolutePath)
            ?: runCatching { fontFile.readBytes() }.getOrNull()
            ?: continue
        val safeStem = sanitizeFileName(fontFile.nameWithoutExtension, "custom_font")
        val ext = fontFile.extension.lowercase(Locale.ROOT).takeIf { it in setOf("ttf", "otf", "ttc") } ?: "ttf"
        var entryPath = "fonts/$safeStem.$ext"
        var suffix = 2
        while (storedEntries.any { it.first.equals(entryPath, ignoreCase = true) }) {
            entryPath = "fonts/${safeStem}_$suffix.$ext"
            suffix++
        }
        packedFontEntries[fontFile.absolutePath] = entryPath
        fontMap[fontKey] = "tz_font://$entryPath"
        storedEntries.add(entryPath to rawFontBytes)
    }

    if (embeddedThumbPng != null && embeddedThumbPng.isNotEmpty()) {
        storedEntries.add("thumb.png" to embeddedThumbPng)
    }

    val portableProject = rewriteProjectMediaAndFontPaths(project, pathToAsset, fontMap)
    val jsonBytes = portableProject.toJson().toString().toByteArray(Charsets.UTF_8)
    val estCapacity = jsonBytes.size + storedEntries.sumOf { it.second.size + 64 } + 256
    val baos = ByteArrayOutputStream(estCapacity.coerceAtLeast(4096))
    ZipOutputStream(baos).use { zos ->
        zos.putNextEntry(ZipEntry("project.json"))
        zos.write(jsonBytes)
        zos.closeEntry()
        for ((entryName, bytes) in storedEntries) {
            putStoredEntry(zos, entryName, bytes)
        }
        zos.finish()
    }
    return baos.toByteArray()
}

internal fun AppStorageManager.restoreExtractedAssetsAndFontsImpl(
        context: Context?,
        parsed: ProjectState,
        extractedMedia: List<Pair<String, ByteArray>>,
        extractedFonts: List<Pair<String, ByteArray>>
    ): ProjectState {
    if (context == null || (extractedMedia.isEmpty() && extractedFonts.isEmpty())) {
        return parsed
    }
    val restoreMediaMap = HashMap<String, String>(extractedMedia.size)
    if (extractedMedia.isNotEmpty()) {
        val mediaDir = File(context.filesDir, "media").apply { mkdirs() }
        val stamp = System.currentTimeMillis()
        for ((entryName, assetBytes) in extractedMedia) {
            val rawLeaf = entryName.substringAfterLast('/')
            val stem = sanitizeFileName(rawLeaf.substringBeforeLast('.'), "media")
            val ext = rawLeaf.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it.isNotBlank() && it.length <= 8 } ?: "png"
            val seq = MediaImportHelper.nextSequenceId()
            val target = File(mediaDir, "imp_${stamp}_${seq}_${stem}.$ext")
            FileOutputStream(target).use { out -> out.write(assetBytes) }
            restoreMediaMap["tz_asset://$entryName"] = target.absolutePath
        }
    }

    val restoreFontMap = HashMap<String, String>(extractedFonts.size * 2)
    if (extractedFonts.isNotEmpty()) {
        val fontsDir = getMyFontsDir(context)
        var wroteAnyFont = false
        for ((entryName, fontBytes) in extractedFonts) {
            val rawLeaf = entryName.substringAfterLast('/')
            val stem = sanitizeFileName(rawLeaf.substringBeforeLast('.'), "custom_font")
            val ext = rawLeaf.substringAfterLast('.', "").lowercase(Locale.ROOT)
                .takeIf { it in setOf("ttf", "otf", "ttc") }
                ?: detectFontExtension(fontBytes)
                ?: continue
            var target = File(fontsDir, "$stem.$ext")
            var suffix = 2
            while (target.exists() && target.length() != fontBytes.size.toLong()) {
                target = File(fontsDir, "${stem}_$suffix.$ext")
                suffix++
            }
            if (!target.exists()) {
                val valid = runCatching {
                    val tmp = File(fontsDir, ".tz_font_imp_${System.nanoTime()}.$ext")
                    try {
                        tmp.writeBytes(fontBytes)
                        Typeface.createFromFile(tmp)
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                        }
                        true
                    } finally {
                        if (tmp.exists()) runCatching { tmp.delete() }
                    }
                }.getOrDefault(false)
                if (!valid) continue
                wroteAnyFont = true
            }
            restoreFontMap["tz_font://$entryName"] = target.absolutePath
            restoreFontMap["tz_font://fonts/${target.name}"] = target.absolutePath
        }
        if (wroteAnyFont) {
            AssetRepository.invalidateFontsCache()
        }
    }
    return rewriteProjectMediaAndFontPaths(parsed, restoreMediaMap, restoreFontMap)
}

internal fun AppStorageManager.readProjectStateFromBytesImpl(
        context: Context?,
        bytes: ByteArray,
        extractAssetsToLocalDir: Boolean = true
    ): ProjectState {
    if (!isZipBytes(bytes)) {
        return ProjectState.fromJson(JSONObject(String(bytes, Charsets.UTF_8)))
    }
    var projectJsonText: String? = null
    val extractedMedia = ArrayList<Pair<String, ByteArray>>()
    val extractedFonts = ArrayList<Pair<String, ByteArray>>()
    ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
        var entry = zis.nextEntry
        while (entry != null) {
            if (!entry.isDirectory) {
                val name = entry.name
                if (name == "project.json") {
                    projectJsonText = String(zis.readBytes(), Charsets.UTF_8)
                } else if (extractAssetsToLocalDir && name.startsWith("media/")) {
                    extractedMedia.add(name to zis.readBytes())
                } else if (extractAssetsToLocalDir && name.startsWith("fonts/")) {
                    extractedFonts.add(name to zis.readBytes())
                }
            }
            zis.closeEntry()
            entry = zis.nextEntry
        }
    }
    val jsonStr = projectJsonText ?: throw IllegalStateException("Missing project.json in .tz archive")
    val parsed = ProjectState.fromJson(JSONObject(jsonStr))
    if (!extractAssetsToLocalDir) return parsed
    return restoreExtractedAssetsAndFonts(context, parsed, extractedMedia, extractedFonts)
}

internal fun AppStorageManager.readProjectStateFromFileImpl(context: Context?, file: File, extractAssetsToLocalDir: Boolean = true): ProjectState {
    if (isZipFileHeader(file)) {
        ZipFile(file).use { zip ->
            val projEntry = zip.getEntry("project.json")
                ?: throw IllegalStateException("Missing project.json in .tz archive")
            val jsonStr = zip.getInputStream(projEntry).use { it.readBytes().toString(Charsets.UTF_8) }
            val parsed = ProjectState.fromJson(JSONObject(jsonStr))
            if (!extractAssetsToLocalDir || context == null) return parsed

            val extractedMedia = ArrayList<Pair<String, ByteArray>>()
            val extractedFonts = ArrayList<Pair<String, ByteArray>>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val e = entries.nextElement()
                if (e.isDirectory) continue
                when {
                    e.name.startsWith("media/") -> extractedMedia.add(e.name to zip.getInputStream(e).use { it.readBytes() })
                    e.name.startsWith("fonts/") -> extractedFonts.add(e.name to zip.getInputStream(e).use { it.readBytes() })
                }
            }
            return restoreExtractedAssetsAndFonts(context, parsed, extractedMedia, extractedFonts)
        }
    }
    return readProjectStateFromBytes(context, file.readBytes(), extractAssetsToLocalDir)
}

internal fun AppStorageManager.readProjectMetaFromFileImpl(file: File): Triple<String, Int, Int>? {
    return runCatching {
        val jsonStr = extractProjectJsonStringFromFile(file) ?: return null
        val obj = JSONObject(jsonStr)
        val pName = obj.optString("name").ifBlank { file.nameWithoutExtension }
        val w = obj.optInt("width", 1280)
        val h = obj.optInt("height", 1280)
        val lCount = obj.optJSONArray("layers")?.length() ?: 0
        Triple("$pName\u0000$w", h, lCount)
    }.getOrNull()
}

internal fun AppStorageManager.exportPortableTzToCacheFileImpl(context: Context, projectFile: File): File {
    val project = readProjectStateFromFile(context, projectFile, extractAssetsToLocalDir = true)
    val thumbBytes = runCatching {
        val bmp = PixelLabRenderer.renderProjectPreviewBitmap(context, project, 220)
        ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }.getOrNull()
    val tzBytes = buildPortableTzBytes(
        project = project,
        readFileBytes = { path ->
            runCatching {
                val f = File(path)
                if (f.exists() && f.isFile) f.readBytes() else null
            }.getOrNull()
        },
        context = context,
        embeddedThumbPng = thumbBytes
    )
    val shareDir = File(context.cacheDir, "shared_tz").apply { mkdirs() }
    val safeBase = sanitizeFileName(project.name, projectFile.nameWithoutExtension.ifBlank { "project" })
    val outFile = File(shareDir, "$safeBase.$EXT_PROJECT")
    outFile.writeBytes(tzBytes)
    return outFile
}

private fun AppStorageManager.finalizeImportedProject(
        context: Context,
        parsed: ProjectState,
        fallbackName: String?
    ): ProjectState {
    val candidateName = parsed.name.takeIf { it.isNotBlank() && it != "Untitled Design" }
        ?: fallbackName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
        ?: "Imported Project"
    val uniqueName = if (findExistingProjectFile(context, candidateName) != null) {
        generateUniqueCopyName(context, candidateName)
    } else {
        candidateName
    }
    val toSave = parsed.copy(name = uniqueName, updatedAt = System.currentTimeMillis())
    saveProjectToMyProjects(context, toSave, uniqueName)
    return toSave
}

internal fun AppStorageManager.importProjectFromBytesImpl(context: Context, bytes: ByteArray, fallbackName: String? = null): ProjectState {
    val lowerName = fallbackName?.lowercase(Locale.US).orEmpty()
    val safeName = fallbackName?.takeIf { it.isNotBlank() } ?: "imported"
    val parsed = when {
        PsdCodec.isPsdHeader(bytes) || lowerName.endsWith(".psd") -> {
            PsdCodec.importPsdToProject(context, bytes, safeName)
                ?: throw IllegalStateException("Could not parse PSD file")
        }
        else -> readProjectStateFromBytes(context, bytes, extractAssetsToLocalDir = true)
    }
    return finalizeImportedProject(context, parsed, fallbackName)
}

internal fun AppStorageManager.importProjectFromFileImpl(context: Context, file: File, fallbackName: String? = null): ProjectState {
    val effectiveName = fallbackName?.takeIf { it.isNotBlank() } ?: file.name
    val lowerName = effectiveName.lowercase(Locale.US)
    val safeName = effectiveName.takeIf { it.isNotBlank() } ?: "imported"
    val parsed = when {
        PsdCodec.isPsdFileHeader(file) || lowerName.endsWith(".psd") -> {
            PsdCodec.importPsdFileToProject(context, file, safeName)
                ?: throw IllegalStateException("Could not parse PSD file")
        }
        else -> {
            val bytes = file.readBytes()
            readProjectStateFromBytes(context, bytes, extractAssetsToLocalDir = true)
        }
    }
    return finalizeImportedProject(context, parsed, effectiveName)
}

internal fun AppStorageManager.importProjectFromRawTextImpl(context: Context, rawText: String, fallbackName: String? = null): ProjectState {
    return importProjectFromBytes(context, rawText.toByteArray(Charsets.UTF_8), fallbackName)
}

// =========================================================================
// Thumbnail Caching (Anti-Flicker)
// =========================================================================

