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

/**
 * Manages TZ Photo Edit's dedicated local storage hierarchy:
 *   TZ Photo Edit/
 *     My Projects/      (single-file self-contained .tz packages)
 *     My Text Styles/   (.json files)
 *     Colors/           (.json files)
 *     Gradients/        (.json files)
 *     Auto Save/        (.tz history snapshots)
 *     fonts/            (.ttf / .otf / .ttc user fonts)
 *     ZIP/              (.zip multi-artboard archives)
 *     (*.png / *.jpg / *.svg exported directly into root TZ Photo Edit/)
 *
 * Also manages an in-memory thumbnail LruCache to prevent template strip flickering.
 */
object AppStorageManager {

    const val ROOT_FOLDER_NAME = "TZ Photo Edit"
    const val DIR_MY_PROJECTS = "My Projects"
    const val DIR_MY_TEXT_STYLES = "My Text Styles"
    const val DIR_MY_SHAPE_TEMPLATES = "My Shape Templates"
    const val DIR_COLORS = "Colors"
    const val DIR_GRADIENTS = "Gradients"
    const val DIR_SAVED_IMAGES = "Saved Images"
    const val DIR_AUTO_SAVE = "Auto Save"
    const val DIR_MY_STICKERS = "My Stickers"
    const val DIR_BRUSHES = "Brushes"
    const val DIR_SETTINGS_BACKUPS = "Settings Backups"
    const val DIR_MY_FONTS = "fonts"
    internal const val DIR_LEGACY_MY_FONTS = "My Fonts"
    const val DIR_ZIP = "ZIP"

    const val EXT_PROJECT = "tz"
    const val EXT_LEGACY_PROJECT = "plab"
    const val MAX_BOTTOM_BAR_PROJECTS = 3
    internal const val MAX_AUTO_SAVE_FILES = 10
    internal const val AUTO_SAVE_CYCLE_MS = 5_000L
    internal val AUTO_SAVE_TIER_MS = longArrayOf(
        5_000L,
        15_000L,
        30_000L,
        60_000L,
        120_000L,
        180_000L,
        300_000L,
        600_000L,
        900_000L,
        1_800_000L
    )
    internal val AUTO_SAVE_TIER_LABELS = arrayOf(
        "5s", "15s", "30s", "1m", "2m", "3m", "5m", "10m", "15m", "30m"
    )
    internal const val PREFS_STORAGE = "tz_storage_prefs"
    internal const val KEY_MIGRATED_PROJECTS = "migrated_legacy_projects_v1"
    internal const val KEY_DISPLAYED_PROJECTS = "displayed_bottom_projects_v1"

    enum class JsonFolderType(val folderName: String, val label: String) {
        COLORS(DIR_COLORS, "Colors"),
        GRADIENTS(DIR_GRADIENTS, "Gradients"),
        TEXT_STYLES(DIR_MY_TEXT_STYLES, "My Text Styles"),
        SHAPE_TEMPLATES(DIR_MY_SHAPE_TEMPLATES, "My Shape Templates"),
        SETTINGS_BACKUPS(DIR_SETTINGS_BACKUPS, "Settings Backups")
    }

    data class AutoSaveEntry(
        val file: File,
        val projectName: String,
        val width: Int,
        val height: Int,
        val layerCount: Int,
        val timestamp: Long,
        val slotLabel: String = "",
        val artboardCount: Int = 1
    )

    /**
     * Activity-level bridge for SAF Import/Export JSON pickers so nested color/gradient/swatch popups
     * can let users browse any system folder in addition to the dedicated TZ Photo Edit folders.
     */
    object JsonBridge {
        var requestSystemImportJson: ((onLoaded: (String) -> Unit) -> Unit)? = null
        var requestSystemExportJson: ((suggestedFileName: String, content: String) -> Unit)? = null
    }

    object FontBridge {
        var requestSystemImportFonts: ((onImported: (List<FontEntry>) -> Unit) -> Unit)? = null
    }

    object BrushBridge {
        var requestImportBrushFiles: ((onLoaded: (List<Pair<String, ByteArray>>) -> Unit) -> Unit)? = null
        var requestExportBrushFile: ((suggestedFileName: String, mimeType: String, bytes: ByteArray, onSaved: (Boolean) -> Unit) -> Unit)? = null
        var requestShareBrushFile: ((fileName: String, mimeType: String, bytes: ByteArray) -> Unit)? = null
    }

    internal val thumbCache = object : LruCache<String, Bitmap>(48) {}
    internal val presetThumbCache = object : LruCache<String, Bitmap>(24) {}

    @Volatile
    internal var lastAutoSaveHash: Int = 0

    @Volatile
    internal var lastAutoSaveHistoryTimeMs: Long = 0L

    @Volatile
    internal var knownHasAutoSaveHistory: Boolean = false

    @Volatile
    internal var pendingAutoSaveHistory: Boolean = false

    fun hasPendingAutoSaveHistory(): Boolean = pendingAutoSaveHistory

    @Volatile
    internal var cachedRootDir: File? = null

    @Volatile
    internal var cachedRootDirPerm: Boolean = false

    @Volatile
    internal var cachedRootDirAtMs: Long = 0L

    @Volatile
    internal var foldersEnsuredRootPath: String? = null

    internal const val ROOT_CACHE_TTL_MS = 20_000L

    fun invalidateRootDirCache() {
        cachedRootDir = null
        cachedRootDirAtMs = 0L
        foldersEnsuredRootPath = null
    }

    fun hasDirectRootStorageAccess(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun buildManageStorageIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
            }.getOrElse {
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    fun getRootDir(context: Context): File {
        val now = System.currentTimeMillis()
        val hasPerm = hasDirectRootStorageAccess(context)
        val cached = cachedRootDir
        if (cached != null && cachedRootDirPerm == hasPerm && (now - cachedRootDirAtMs) < ROOT_CACHE_TTL_MS && cached.exists()) {
            return cached
        }

        val resolved: File = run {
            val extRoot = runCatching {
                @Suppress("DEPRECATION")
                Environment.getExternalStorageDirectory()
            }.getOrNull()

            if (extRoot != null && isDirWritable(extRoot)) {
                val publicRoot = File(extRoot, ROOT_FOLDER_NAME)
                if (publicRoot.exists() || publicRoot.mkdirs()) {
                    if (isDirWritable(publicRoot)) {
                        return@run publicRoot
                    }
                }
            }

            val appExt = context.getExternalFilesDir(null)
            if (appExt != null) {
                val appExtRoot = File(appExt, ROOT_FOLDER_NAME)
                if (appExtRoot.exists() || appExtRoot.mkdirs()) {
                    return@run appExtRoot
                }
            }

            File(context.filesDir, ROOT_FOLDER_NAME).apply { mkdirs() }
        }

        cachedRootDir = resolved
        cachedRootDirPerm = hasPerm
        cachedRootDirAtMs = now
        return resolved
    }

    internal fun isDirWritable(dir: File): Boolean {
        if (!dir.exists() && !dir.mkdirs()) return false
        if (!dir.canWrite()) return false
        return runCatching {
            val probe = File(dir, ".tz_probe_${System.nanoTime()}")
            if (probe.createNewFile()) {
                probe.delete()
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun getDisplayRootPath(context: Context): String {
        val root = getRootDir(context)
        val ext = runCatching {
            @Suppress("DEPRECATION")
            Environment.getExternalStorageDirectory()
        }.getOrNull()
        return if (ext != null && root.absolutePath.startsWith(ext.absolutePath)) {
            val rel = root.absolutePath.removePrefix(ext.absolutePath).trimStart('/')
            "Internal Storage/$rel"
        } else {
            root.absolutePath
        }
    }

    fun getMyProjectsDir(context: Context): File =
        File(getRootDir(context), DIR_MY_PROJECTS).apply { mkdirs() }

    fun getAutoSaveDir(context: Context): File =
        File(getRootDir(context), DIR_AUTO_SAVE).apply { mkdirs() }

    fun getSavedImagesDir(context: Context): File =
        getRootDir(context)

    fun getZipDir(context: Context): File =
        File(getRootDir(context), DIR_ZIP).apply { mkdirs() }

    fun ensureNomediaFile(dir: File) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val nomedia = File(dir, ".nomedia")
            if (!nomedia.exists()) {
                nomedia.createNewFile()
            }
        }
    }

    fun getMyStickersDir(context: Context): File =
        File(getRootDir(context), DIR_MY_STICKERS).apply {
            mkdirs()
            ensureNomediaFile(this)
        }

    fun getBrushesDir(context: Context): File =
        File(getRootDir(context), DIR_BRUSHES).apply {
            mkdirs()
            ensureNomediaFile(this)
        }

    fun getSettingsBackupsDir(context: Context): File =
        File(getRootDir(context), DIR_SETTINGS_BACKUPS).apply { mkdirs() }

    fun getMyFontsDir(context: Context): File =
        File(getRootDir(context), DIR_MY_FONTS).apply { mkdirs() }

    fun getJsonFolderDir(context: Context, type: JsonFolderType): File =
        File(getRootDir(context), type.folderName).apply { mkdirs() }

    fun getLatestAutosaveFile(context: Context): File {
        val tz = File(context.filesDir, "autosave.tz")
        if (tz.exists()) return tz
        val legacy = File(context.filesDir, "autosave.plab")
        return if (legacy.exists()) legacy else tz
    }

    fun hasLatestAutosaveFile(context: Context): Boolean {
        val f = getLatestAutosaveFile(context)
        return f.exists() && f.isFile && f.length() > 0L
    }

    fun loadFastAutoSaveThumbnail(context: Context): Bitmap? {
        val file = getLatestAutosaveFile(context)
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        getCachedThumbnail(file)?.let { return it }
        val thumbFile = getThumbnailCacheFile(context, file)
        if (thumbFile.exists() && thumbFile.lastModified() >= file.lastModified()) {
            BitmapFactory.decodeFile(thumbFile.absolutePath)?.let { decoded ->
                thumbCache.put(thumbCacheKey(file), decoded)
                return decoded
            }
        }
        if (isZipFileHeader(file)) {
            val zipThumb = runCatching {
                ZipFile(file).use { zip ->
                    val entry = zip.getEntry("thumb.png") ?: return@use null
                    zip.getInputStream(entry)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
            }.getOrNull()
            if (zipThumb != null && !zipThumb.isRecycled) {
                saveThumbnailForProject(context, file, zipThumb)
                return zipThumb
            }
        }
        return null
    }

    fun clearLatestAutosave(context: Context) {
        val tz = File(context.filesDir, "autosave.tz")
        val legacy = File(context.filesDir, "autosave.plab")
        runCatching { getThumbnailCacheFile(context, tz).delete() }
        runCatching { getThumbnailCacheFile(context, legacy).delete() }
        runCatching { tz.delete() }
        runCatching { legacy.delete() }
    }

    fun importCustomFontUris(context: Context, uris: List<Uri>): List<FontEntry> {
        if (uris.isEmpty()) return emptyList()
        ensureAllFolders(context)
        val dir = getMyFontsDir(context)
        val imported = ArrayList<FontEntry>(uris.size)
        for (uri in uris) {
            runCatching {
                val displayName = resolveUriDisplayName(context, uri)
                val rawExt = displayName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
                val validExt = when (rawExt) {
                    "ttf", "otf", "ttc" -> rawExt
                    else -> null
                }
                val rawBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: return@runCatching
                if (rawBytes.size < 16 || rawBytes.size > 25 * 1024 * 1024) return@runCatching
                val ext = validExt ?: detectFontExtension(rawBytes) ?: return@runCatching
                val rawStem = displayName?.substringBeforeLast('.') ?: "custom_font_${System.currentTimeMillis()}"
                val safeStem = sanitizeFileName(rawStem, "custom_font")
                var target = File(dir, "$safeStem.$ext")
                var suffix = 2
                while (target.exists()) {
                    target = File(dir, "${safeStem}_$suffix.$ext")
                    suffix++
                }
                val tmp = File(dir, ".tz_font_probe_${System.nanoTime()}.$ext")
                try {
                    tmp.writeBytes(rawBytes)
                    // Verify Android can parse this font directly inside TZ Photo Edit/fonts/
                    Typeface.createFromFile(tmp)
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                    }
                    target.setLastModified(System.currentTimeMillis())
                    imported.add(
                        FontEntry(
                            displayName = AssetRepository.buildFontDisplayName(target.name, false),
                            fontKey = target.absolutePath,
                            category = "My Fonts",
                            filePath = target.absolutePath
                        )
                    )
                } finally {
                    if (tmp.exists()) {
                        runCatching { tmp.delete() }
                    }
                }
            }
        }
        if (imported.isNotEmpty()) {
            AssetRepository.invalidateFontsCache()
        }
        return imported
    }

    internal fun detectFontExtension(bytes: ByteArray): String? {
        if (bytes.size < 4) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        return when {
            b0 == 0x4F && b1 == 0x54 && b2 == 0x54 && b3 == 0x4F -> "otf" // "OTTO"
            b0 == 0x74 && b1 == 0x74 && b2 == 0x63 && b3 == 0x66 -> "ttc" // "ttcf"
            b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00 -> "ttf" // TrueType sfnt
            b0 == 0x74 && b1 == 0x72 && b2 == 0x75 && b3 == 0x65 -> "ttf" // "true"
            else -> null
        }
    }

    internal fun resolveUriDisplayName(context: Context, uri: Uri): String? {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = c.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    fun ensureAllFolders(context: Context) {
        runCatching {
            val root = getRootDir(context)
            if (foldersEnsuredRootPath == root.absolutePath && root.exists()) return
            getMyProjectsDir(context)
            getJsonFolderDir(context, JsonFolderType.TEXT_STYLES)
            getJsonFolderDir(context, JsonFolderType.SHAPE_TEMPLATES)
            getJsonFolderDir(context, JsonFolderType.COLORS)
            getJsonFolderDir(context, JsonFolderType.GRADIENTS)
            getJsonFolderDir(context, JsonFolderType.SETTINGS_BACKUPS)
            getZipDir(context)
            getAutoSaveDir(context)
            getMyStickersDir(context)
            getBrushesDir(context)
            getMyFontsDir(context)
            foldersEnsuredRootPath = root.absolutePath
        }
    }

    fun migrateLegacyFilesIfNeeded(context: Context) {
        ensureAllFolders(context)
        val legacyProjectsDir = File(context.filesDir, "projects")
        val targetProjectsDir = getMyProjectsDir(context)
        if (legacyProjectsDir.exists()) {
            val legacyFiles = legacyProjectsDir.listFiles { f ->
                f.isFile && (f.extension.equals(EXT_LEGACY_PROJECT, true) || f.extension.equals(EXT_PROJECT, true))
            }.orEmpty()
            for (src in legacyFiles) {
                val dest = File(targetProjectsDir, "${src.nameWithoutExtension}.$EXT_PROJECT")
                if (!dest.exists()) {
                    runCatching {
                        src.copyTo(dest, overwrite = false)
                        dest.setLastModified(src.lastModified())
                    }
                }
                val legacyThumb = File(legacyProjectsDir, "${src.nameWithoutExtension}.png")
                if (legacyThumb.exists()) {
                    val thumbDest = getThumbnailCacheFile(context, dest)
                    if (!thumbDest.exists()) {
                        runCatching { legacyThumb.copyTo(thumbDest, overwrite = false) }
                    }
                }
            }
        }
        // Migrate legacy "My Fonts" folder under active root into TZ Photo Edit/fonts/
        val activeRoot = getRootDir(context)
        val fontsDir = getMyFontsDir(context)
        val activeLegacyFonts = File(activeRoot, DIR_LEGACY_MY_FONTS)
        if (activeLegacyFonts.exists() && activeLegacyFonts.isDirectory && activeLegacyFonts.absolutePath != fontsDir.absolutePath) {
            copyFolderContentsIfMissing(activeLegacyFonts, fontsDir)
            if (activeLegacyFonts.listFiles().isNullOrEmpty()) {
                runCatching { activeLegacyFonts.delete() }
            }
        }
        // Also migrate any old app-internal root projects/assets/fonts if user later granted root storage permission
        val appExtRoot = context.getExternalFilesDir(null)?.let { File(it, ROOT_FOLDER_NAME) }
        if (appExtRoot != null && appExtRoot.exists() && appExtRoot.absolutePath != activeRoot.absolutePath) {
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_PROJECTS), getMyProjectsDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_AUTO_SAVE), getAutoSaveDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_COLORS), getJsonFolderDir(context, JsonFolderType.COLORS))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_GRADIENTS), getJsonFolderDir(context, JsonFolderType.GRADIENTS))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_TEXT_STYLES), getJsonFolderDir(context, JsonFolderType.TEXT_STYLES))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_SHAPE_TEMPLATES), getJsonFolderDir(context, JsonFolderType.SHAPE_TEMPLATES))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_SETTINGS_BACKUPS), getJsonFolderDir(context, JsonFolderType.SETTINGS_BACKUPS))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_STICKERS), getMyStickersDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_BRUSHES), getBrushesDir(context))
            copyFolderContentsIfMissing(File(appExtRoot, DIR_MY_FONTS), fontsDir)
            copyFolderContentsIfMissing(File(appExtRoot, DIR_LEGACY_MY_FONTS), fontsDir)
        }
        AssetRepository.syncCustomFontsIfChanged(context)
        context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_MIGRATED_PROJECTS, true).apply()
    }

    internal fun copyFolderContentsIfMissing(srcDir: File, dstDir: File) {
        if (!srcDir.exists() || !srcDir.isDirectory) return
        dstDir.mkdirs()
        srcDir.listFiles()?.forEach { src ->
            if (src.isFile) {
                val dst = File(dstDir, src.name)
                if (!dst.exists()) {
                    runCatching {
                        src.copyTo(dst, overwrite = false)
                        dst.setLastModified(src.lastModified())
                    }
                }
            }
        }
    }

    fun sanitizeFileName(raw: String, fallback: String): String {
        val cleaned = raw.trim()
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), " ")
            .trim('.', ' ')
        return cleaned.ifBlank { fallback }
    }

    // =========================================================================
    // My Projects (.tz) + Duplicate Name Resolution + Import
    // =========================================================================

    fun listProjectFiles(context: Context): List<File> {
        ensureAllFolders(context)
        val dir = getMyProjectsDir(context)
        val rawFiles = dir.listFiles { f ->
            f.isFile && (f.extension.equals(EXT_PROJECT, true) || f.extension.equals(EXT_LEGACY_PROJECT, true))
        }.orEmpty()
        // If both foo.tz and foo.plab exist, prefer .tz
        val byBase = LinkedHashMap<String, File>()
        for (f in rawFiles.sortedByDescending { if (it.extension.equals(EXT_PROJECT, true)) 1 else 0 }) {
            val key = f.nameWithoutExtension.lowercase(Locale.ROOT)
            if (!byBase.containsKey(key)) {
                byBase[key] = f
            }
        }
        return byBase.values.sortedByDescending { it.lastModified() }
    }

    fun findExistingProjectFile(context: Context, projectName: String): File? {
        val safeBase = sanitizeFileName(projectName, "")
        if (safeBase.isEmpty()) return null
        val files = listProjectFiles(context)
        val exactMatch = files.firstOrNull {
            it.nameWithoutExtension.equals(safeBase, ignoreCase = true) ||
                it.nameWithoutExtension.equals(projectName.trim(), ignoreCase = true)
        }
        if (exactMatch != null) return exactMatch
        return files.firstOrNull { f ->
            runCatching {
                val raw = extractProjectJsonStringFromFile(f) ?: return@runCatching false
                val pName = JSONObject(raw).optString("name", "")
                pName.equals(projectName.trim(), ignoreCase = true)
            }.getOrDefault(false)
        }
    }

    internal val MY_PROJECT_NUM_REGEX = Regex("^my\\s+project(?:\\s+(\\d+))?$", RegexOption.IGNORE_CASE)

    fun isDefaultProjectName(name: String?): Boolean {
        val t = name.orEmpty().trim()
        return t.isEmpty() ||
            t.equals("Default", ignoreCase = true) ||
            t.equals("Untitled Design", ignoreCase = true) ||
            t.equals("Default project", ignoreCase = true) ||
            t.equals("New Project", ignoreCase = true)
    }

    fun suggestNextDefaultProjectName(
        existingNames: Iterable<String>,
        baseName: String = "My project"
    ): String {
        val takenLower = HashSet<String>()
        var maxNum = 0
        for (raw in existingNames) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            val low = trimmed.lowercase(Locale.ROOT)
            takenLower.add(low)
            takenLower.add(sanitizeFileName(trimmed, trimmed).lowercase(Locale.ROOT))
            val m = MY_PROJECT_NUM_REGEX.matchEntire(trimmed)
            if (m != null) {
                val n = m.groupValues.getOrNull(1)?.toIntOrNull() ?: 1
                if (n > maxNum) maxNum = n
            }
        }
        var nextNum = maxOf(1, maxNum + 1)
        while (nextNum < 10_000) {
            val cand = "$baseName $nextNum"
            val low = cand.lowercase(Locale.ROOT)
            val safe = sanitizeFileName(cand, cand).lowercase(Locale.ROOT)
            if (!takenLower.contains(low) && !takenLower.contains(safe)) {
                return cand
            }
            nextNum++
        }
        return "$baseName ${System.currentTimeMillis()}"
    }

    fun suggestNextDefaultProjectName(context: Context, baseName: String = "My project"): String {
        val files = listProjectFiles(context)
        val names = ArrayList<String>(files.size * 2)
        for (f in files) {
            names.add(f.nameWithoutExtension)
            runCatching {
                val raw = extractProjectJsonStringFromFile(f) ?: return@runCatching
                val jName = JSONObject(raw).optString("name", "").trim()
                if (jName.isNotEmpty()) names.add(jName)
            }
        }
        return suggestNextDefaultProjectName(names, baseName)
    }

    fun generateUniqueCopyName(context: Context, projectName: String): String {
        val trimmed = projectName.trim().ifBlank { "My project" }
        val files = listProjectFiles(context)
        val existingNames = files.mapTo(HashSet(files.size)) {
            it.nameWithoutExtension.lowercase(Locale.ROOT)
        }
        val existingJsonNames = files.mapNotNullTo(HashSet(files.size)) { f ->
            runCatching {
                val raw = extractProjectJsonStringFromFile(f) ?: return@runCatching null
                JSONObject(raw).optString("name", "").trim().lowercase(Locale.ROOT)
            }.getOrNull()
        }

        if (MY_PROJECT_NUM_REGEX.matches(trimmed)) {
            val allNames = files.map { it.nameWithoutExtension } + existingJsonNames
            return suggestNextDefaultProjectName(allNames, "My project")
        }

        fun isTaken(candidate: String): Boolean {
            val safe = sanitizeFileName(candidate, candidate).lowercase(Locale.ROOT)
            val low = candidate.lowercase(Locale.ROOT)
            return existingNames.contains(safe) || existingNames.contains(low) || existingJsonNames.contains(low)
        }

        val firstCopy = "$trimmed copy"
        if (!isTaken(firstCopy)) return firstCopy
        var idx = 2
        while (idx < 999) {
            val cand = "$trimmed copy $idx"
            if (!isTaken(cand)) return cand
            idx++
        }
        return "${trimmed}_${System.currentTimeMillis()}"
    }

    fun saveProjectToMyProjects(
        context: Context,
        project: ProjectState,
        targetName: String = project.name,
        existingFileToOverwrite: File? = null
    ): File {
        ensureAllFolders(context)
        val finalName = targetName.trim().ifBlank { "Untitled Design" }
        val updated = project.copy(name = finalName, updatedAt = System.currentTimeMillis())
        val dir = getMyProjectsDir(context)
        val safeBase = sanitizeFileName(finalName, "project_${System.currentTimeMillis()}")
        val outFile = if (existingFileToOverwrite != null) {
            if (existingFileToOverwrite.extension.equals(EXT_PROJECT, true)) {
                existingFileToOverwrite
            } else {
                File(dir, "${existingFileToOverwrite.nameWithoutExtension}.$EXT_PROJECT")
            }
        } else {
            File(dir, "$safeBase.$EXT_PROJECT")
        }
        val thumbBmp = runCatching {
            PixelLabRenderer.renderProjectPreviewBitmap(context, updated, 220)
        }.getOrNull()
        val thumbPngBytes = thumbBmp?.let { bmp ->
            runCatching {
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    out.toByteArray()
                }
            }.getOrNull()
        }
        val packageBytes = buildPortableTzBytes(
            project = updated,
            readFileBytes = { path ->
                runCatching {
                    val f = File(path)
                    if (f.exists() && f.isFile) f.readBytes() else null
                }.getOrNull()
            },
            context = context,
            embeddedThumbPng = thumbPngBytes
        )
        outFile.writeBytes(packageBytes)
        // Clean up any legacy sidecar PNG so My Projects stays single-file .tz only
        val legacySidecar = File(outFile.parentFile, "${outFile.nameWithoutExtension}.png")
        if (legacySidecar.exists()) {
            runCatching { legacySidecar.delete() }
        }
        if (existingFileToOverwrite != null && existingFileToOverwrite.absolutePath != outFile.absolutePath) {
            runCatching { existingFileToOverwrite.delete() }
        }
        if (thumbBmp != null) {
            saveThumbnailForProject(context, outFile, thumbBmp)
        }
        return outFile
    }

    fun getDisplayedBottomBarProjectPaths(context: Context): Set<String> {
        return getDisplayedBottomBarProjects(context).mapTo(LinkedHashSet()) { it.absolutePath }
    }

    fun getDisplayedBottomBarProjects(context: Context): List<File> {
        val allProjects = listProjectFiles(context)
        if (allProjects.isEmpty()) return emptyList()
        val byPath = LinkedHashMap<String, File>(allProjects.size)
        for (f in allProjects) {
            byPath[f.absolutePath] = f
        }
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_DISPLAYED_PROJECTS, null)
        val result = ArrayList<File>(MAX_BOTTOM_BAR_PROJECTS)
        val seen = HashSet<String>(MAX_BOTTOM_BAR_PROJECTS)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    if (result.size >= MAX_BOTTOM_BAR_PROJECTS) break
                    val p = arr.optString(i)
                    val matched = byPath[p]
                    if (matched != null && seen.add(matched.absolutePath)) {
                        result.add(matched)
                    }
                }
            }
        }
        for (f in allProjects) {
            if (result.size >= MAX_BOTTOM_BAR_PROJECTS) break
            if (seen.add(f.absolutePath)) {
                result.add(f)
            }
        }
        return result.take(MAX_BOTTOM_BAR_PROJECTS)
    }

    fun pinProjectToBottomBar(context: Context, file: File) {
        val allProjects = listProjectFiles(context)
        val byPath = LinkedHashMap<String, File>(allProjects.size)
        for (f in allProjects) {
            byPath[f.absolutePath] = f
        }
        val targetPath = byPath[file.absolutePath]?.absolutePath ?: file.absolutePath
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val existingRaw = prefs.getString(KEY_DISPLAYED_PROJECTS, null)
        val ordered = ArrayList<String>(MAX_BOTTOM_BAR_PROJECTS)
        ordered.add(targetPath)
        if (!existingRaw.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(existingRaw)
                for (i in 0 until arr.length()) {
                    if (ordered.size >= MAX_BOTTOM_BAR_PROJECTS) break
                    val p = arr.optString(i)
                    if (p.isNotBlank() && p != targetPath && byPath.containsKey(p) && !ordered.contains(p)) {
                        ordered.add(p)
                    }
                }
            }
        }
        for (f in allProjects) {
            if (ordered.size >= MAX_BOTTOM_BAR_PROJECTS) break
            if (!ordered.contains(f.absolutePath)) {
                ordered.add(f.absolutePath)
            }
        }
        val outArr = JSONArray()
        ordered.take(MAX_BOTTOM_BAR_PROJECTS).forEach { outArr.put(it) }
        prefs.edit().putString(KEY_DISPLAYED_PROJECTS, outArr.toString()).apply()
    }

    internal fun removePinnedProjectPath(context: Context, path: String) {
        val prefs = context.getSharedPreferences(PREFS_STORAGE, Context.MODE_PRIVATE)
        val existingRaw = prefs.getString(KEY_DISPLAYED_PROJECTS, null) ?: return
        runCatching {
            val arr = JSONArray(existingRaw)
            val next = JSONArray()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i)
                if (p.isNotBlank() && p != path) next.put(p)
            }
            prefs.edit().putString(KEY_DISPLAYED_PROJECTS, next.toString()).apply()
        }
    }

    fun deleteProjectFile(context: Context, file: File) {
        runCatching {
            removePinnedProjectPath(context, file.absolutePath)
            val legacySidecar = File(file.parentFile, "${file.nameWithoutExtension}.png")
            if (legacySidecar.exists()) legacySidecar.delete()
            getThumbnailCacheFile(context, file).delete()
            thumbCache.remove(thumbCacheKey(file))
            file.delete()
        }
    }

    fun isZipBytes(bytes: ByteArray): Boolean = isZipBytesImpl(bytes)
    internal fun isZipFileHeader(file: File): Boolean = isZipFileHeaderImpl(file)
    fun extractProjectJsonStringFromFile(file: File): String? = extractProjectJsonStringFromFileImpl(file)
    internal fun putStoredEntry(zos: ZipOutputStream, entryName: String, data: ByteArray) = putStoredEntryImpl(zos, entryName, data)
    fun collectReferencedLocalMediaPaths(project: ProjectState): List<String> = collectReferencedLocalMediaPathsImpl(project)
    internal fun collectReferencedCustomFontFiles(
        context: Context?,
        project: ProjectState
    ): Map<String, File> = collectReferencedCustomFontFilesImpl(context, project)
    fun rewriteProjectMediaPaths(project: ProjectState, pathMap: Map<String, String>): ProjectState = rewriteProjectMediaPathsImpl(project, pathMap)
    internal fun rewriteProjectMediaAndFontPaths(
        project: ProjectState,
        pathMap: Map<String, String>,
        fontMap: Map<String, String>
    ): ProjectState = rewriteProjectMediaAndFontPathsImpl(project, pathMap, fontMap)
    fun buildPortableTzBytes(
        project: ProjectState,
        context: Context? = null,
        embeddedThumbPng: ByteArray? = null,
        readFileBytes: (String) -> ByteArray?
    ): ByteArray = buildPortableTzBytesImpl(project, context, embeddedThumbPng, readFileBytes)
    internal fun restoreExtractedAssetsAndFonts(
        context: Context?,
        parsed: ProjectState,
        extractedMedia: List<Pair<String, ByteArray>>,
        extractedFonts: List<Pair<String, ByteArray>>
    ): ProjectState = restoreExtractedAssetsAndFontsImpl(context, parsed, extractedMedia, extractedFonts)
    fun readProjectStateFromBytes(
        context: Context?,
        bytes: ByteArray,
        extractAssetsToLocalDir: Boolean = true
    ): ProjectState = readProjectStateFromBytesImpl(context, bytes, extractAssetsToLocalDir)
    fun readProjectStateFromFile(context: Context?, file: File, extractAssetsToLocalDir: Boolean = true): ProjectState = readProjectStateFromFileImpl(context, file, extractAssetsToLocalDir)
    fun readProjectMetaFromFile(file: File): Triple<String, Int, Int>? = readProjectMetaFromFileImpl(file)
    fun exportPortableTzToCacheFile(context: Context, projectFile: File): File = exportPortableTzToCacheFileImpl(context, projectFile)
    fun importProjectFromBytes(context: Context, bytes: ByteArray, fallbackName: String? = null): ProjectState = importProjectFromBytesImpl(context, bytes, fallbackName)
    fun importProjectFromFile(context: Context, file: File, fallbackName: String? = null): ProjectState = importProjectFromFileImpl(context, file, fallbackName)
    fun importProjectFromRawText(context: Context, rawText: String, fallbackName: String? = null): ProjectState = importProjectFromRawTextImpl(context, rawText, fallbackName)
    internal fun thumbCacheKey(file: File): String = thumbCacheKeyImpl(file)
    fun getCachedThumbnail(file: File): Bitmap? = getCachedThumbnailImpl(file)
    fun getCachedPresetThumb(uri: String): Bitmap? = getCachedPresetThumbImpl(uri)
    fun putCachedPresetThumb(uri: String, bmp: Bitmap) = putCachedPresetThumbImpl(uri, bmp)
    fun saveThumbnailForProject(context: Context, projectFile: File, bmp: Bitmap) = saveThumbnailForProjectImpl(context, projectFile, bmp)
    fun loadOrRenderThumbnail(context: Context, projectFile: File): Bitmap? = loadOrRenderThumbnailImpl(context, projectFile)
    fun writeAutoSaveSnapshot(context: Context, project: ProjectState, forceHistory: Boolean = false) = writeAutoSaveSnapshotImpl(context, project, forceHistory)
    internal fun deleteProjectArtifacts(context: Context?, file: File) = deleteProjectArtifactsImpl(context, file)
    internal fun sortAutoSaveFilesNewestFirst(files: List<File>): List<File> = sortAutoSaveFilesNewestFirstImpl(files)
    internal fun selectExpiredAutoSaveFilesFifo(
        files: List<File>,
        maxEntries: Int = MAX_AUTO_SAVE_FILES
    ): List<File> = selectExpiredAutoSaveFilesFifoImpl(files, maxEntries)
    internal fun selectExpiredAutoSaveFilesTiered(
        files: List<File>,
        nowMs: Long = System.currentTimeMillis(),
        maxEntries: Int = MAX_AUTO_SAVE_FILES) = selectExpiredAutoSaveFilesTieredImpl(files, nowMs, maxEntries)
    internal fun formatAutoSaveSlotLabel(slotIndex: Int, ageMs: Long): String = formatAutoSaveSlotLabelImpl(slotIndex, ageMs)
    internal fun pruneAutoSaveHistory(context: Context?, dir: File, nowMs: Long = System.currentTimeMillis()) = pruneAutoSaveHistoryImpl(context, dir, nowMs)
    fun listAutoSaveEntries(context: Context): List<AutoSaveEntry> = listAutoSaveEntriesImpl(context)
    fun deleteAutoSaveFile(context: Context, file: File) = deleteAutoSaveFileImpl(context, file)
    fun clearAutoSaveHistory(context: Context) = clearAutoSaveHistoryImpl(context)
    fun listJsonFiles(context: Context, type: JsonFolderType): List<File> = listJsonFilesImpl(context, type)
    fun listSettingsBackupFiles(context: Context): List<File> = listSettingsBackupFilesImpl(context)
    fun saveJsonToFolder(
        context: Context,
        type: JsonFolderType,
        rawFileName: String,
        jsonContent: String
    ): File? = saveJsonToFolderImpl(context, type, rawFileName, jsonContent)
    fun saveUniqueJsonToFolder(
        context: Context,
        type: JsonFolderType,
        desiredBaseName: String,
        jsonContent: String
    ): File? = saveUniqueJsonToFolderImpl(context, type, desiredBaseName, jsonContent)
    fun saveBatchJsonToFolder(
        context: Context,
        type: JsonFolderType,
        items: List<Pair<String, String>>
    ): List<File> = saveBatchJsonToFolderImpl(context, type, items)
    fun saveExportedBitmap(
        context: Context,
        bmp: Bitmap,
        isPng: Boolean,
        fileNameBase: String? = null
    ): Pair<Boolean, String> = saveExportedBitmapImpl(context, bmp, isPng, fileNameBase)
    fun saveExportedSvg(
        context: Context,
        svgContent: String,
        fileNameBase: String? = null
    ): Pair<Boolean, String> = saveExportedSvgImpl(context, svgContent, fileNameBase)
    fun saveExportedZip(
        context: Context,
        zipFileNameBase: String,
        entries: List<Pair<String, ByteArray>>
    ): Pair<Boolean, String> = saveExportedZipImpl(context, zipFileNameBase, entries)
    fun saveExportedDocument(
        context: Context,
        bytes: ByteArray,
        extension: String,
        mimeType: String,
        fileNameBase: String? = null
    ): Pair<Boolean, String> = saveExportedDocumentImpl(context, bytes, extension, mimeType, fileNameBase)
}
