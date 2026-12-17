package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.ConcurrentHashMap
import java.util.Locale
import java.util.zip.ZipInputStream

data class FontEntry(
    val displayName: String,
    val fontKey: String,
    val category: String,
    val assetPath: String? = null,
    val filePath: String? = null,
    val systemTypeface: Typeface? = null
)

data class AssetImageItem(
    val title: String,
    val category: String,
    val thumbUri: String,
    val fullUri: String
)

data class AssetPreset(
    val id: String,
    val name: String,
    val thumbUri: String?,
    val project: ProjectState
)

data class AssetTextStyle(
    val id: String,
    val name: String,
    val thumbUri: String?,
    val template: TextLayer
)

object AssetRepository {

    private val typefaceCache = ConcurrentHashMap<String, Typeface>()
    @Volatile
    private var cachedFonts: List<FontEntry>? = null
    @Volatile
    private var cachedBackgrounds: List<AssetImageItem>? = null
    @Volatile
    private var cachedPresets: List<AssetPreset>? = null
    @Volatile
    private var cachedTextStyles: List<AssetTextStyle>? = null
    private val cachedQuotesByLang = ConcurrentHashMap<String, Map<String, List<String>>>()

    private const val RECENT_FONTS_PREFS = "tz_font_prefs"
    private const val KEY_RECENT_FONTS = "recent_font_keys_v1"
    private const val MAX_RECENT_FONTS = 25

    fun getRecentFontKeys(context: Context): List<String> {
        val raw = runCatching {
            context.applicationContext
                .getSharedPreferences(RECENT_FONTS_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_RECENT_FONTS, null)
        }.getOrNull() ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim()
                if (s.isNotEmpty() && s !in list) list.add(s)
            }
            list
        }.getOrDefault(emptyList())
    }

    fun recordRecentFont(context: Context, fontKey: String) {
        val clean = fontKey.trim()
        if (clean.isEmpty()) return
        val cur = getRecentFontKeys(context).toMutableList()
        cur.removeAll { it == clean }
        cur.add(0, clean)
        if (cur.size > MAX_RECENT_FONTS) {
            cur.subList(MAX_RECENT_FONTS, cur.size).clear()
        }
        val arr = org.json.JSONArray()
        for (k in cur) arr.put(k)
        runCatching {
            context.applicationContext
                .getSharedPreferences(RECENT_FONTS_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_RECENT_FONTS, arr.toString())
                .apply()
        }
    }

    @Volatile
    private var lastFontsDirSignature: String? = null

    fun invalidateFontsCache() {
        synchronized(this) {
            cachedFonts = null
            lastFontsDirSignature = null
        }
    }

    private fun computeFontsDirSignature(myFontsDir: File?): String {
        val files = myFontsDir?.listFiles { f ->
            f.isFile && !f.name.startsWith(".") && (
                f.extension.equals("ttf", true) ||
                    f.extension.equals("otf", true) ||
                    f.extension.equals("ttc", true)
                )
        }?.sortedBy { it.name.lowercase(Locale.ROOT) }.orEmpty()
        if (files.isEmpty()) return ""
        return buildString(files.size * 32) {
            for (f in files) {
                append(f.name).append(':').append(f.length()).append(':').append(f.lastModified()).append('|')
            }
        }
    }

    fun syncCustomFontsIfChanged(context: Context): Boolean {
        val myFontsDir = runCatching { AppStorageManager.getMyFontsDir(context) }.getOrNull()
        val sig = computeFontsDirSignature(myFontsDir)
        synchronized(this) {
            val prev = lastFontsDirSignature
            if (prev == null || prev != sig) {
                lastFontsDirSignature = sig
                cachedFonts = null
                val staleKeys = typefaceCache.keys.filter {
                    it.startsWith("/") || it.startsWith("file://") || it.startsWith("tz_font://")
                }
                for (k in staleKeys) {
                    typefaceCache.remove(k)
                }
                return prev != null
            }
            return false
        }
    }

    fun loadFonts(context: Context): List<FontEntry> {
        syncCustomFontsIfChanged(context)
        cachedFonts?.let { return it }
        synchronized(this) {
            cachedFonts?.let { return it }
            val result = ArrayList<FontEntry>()

            // Load user-imported custom fonts into "My Fonts"
            val myFontsDir = runCatching { AppStorageManager.getMyFontsDir(context) }.getOrNull()
            val customFiles = myFontsDir?.listFiles { f ->
                f.isFile && !f.name.startsWith(".") && (
                    f.extension.equals("ttf", true) ||
                        f.extension.equals("otf", true) ||
                        f.extension.equals("ttc", true)
                    )
            }?.sortedByDescending { it.lastModified() }.orEmpty()
            val customStemCounts = customFiles.groupingBy { it.nameWithoutExtension }.eachCount()
            for (cf in customFiles) {
                val cleanName = buildFontDisplayName(cf.name, (customStemCounts[cf.nameWithoutExtension] ?: 0) > 1)
                result.add(
                    FontEntry(
                        displayName = cleanName,
                        fontKey = cf.absolutePath,
                        category = "My Fonts",
                        filePath = cf.absolutePath
                    )
                )
            }

            val categoriesText = runCatching {
                context.assets.open("fonts/list").bufferedReader().use { it.readText().trim() }
            }.getOrNull()

            val listedCategories = categoriesText
                ?.split(";")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?: listOf("Basic", "Poppins", "Poster", "Fancy", "Bangla", "non-Latin")

            // Also auto-discover any extra folders added under assets/fonts/ in the future
            val assetSubDirs = runCatching { context.assets.list("fonts")?.toList().orEmpty() }
                .getOrDefault(emptyList())
                .filter { name ->
                    name != "list" &&
                        !name.startsWith(".") &&
                        !name.contains(".")
                }
            val categories = (listedCategories + assetSubDirs).distinct()

            for (cat in categories) {
                val files = runCatching { context.assets.list("fonts/$cat")?.toList().orEmpty() }.getOrDefault(emptyList())
                val fontFiles = files.filter {
                    val lower = it.lowercase(Locale.ROOT)
                    lower.endsWith(".ttf") || lower.endsWith(".otf") || lower.endsWith(".ttc")
                }.sorted()
                val stemCounts = fontFiles.groupingBy { it.substringBeforeLast(".") }.eachCount()
                for (fn in fontFiles) {
                    val assetPath = "fonts/$cat/$fn"
                    val stem = fn.substringBeforeLast(".")
                    val cleanName = buildFontDisplayName(fn, (stemCounts[stem] ?: 0) > 1)
                    result.add(
                        FontEntry(
                            displayName = cleanName,
                            fontKey = assetPath,
                            category = cat,
                            assetPath = assetPath
                        )
                    )
                }
            }

            for ((name, tf) in AppDefaults.fontMap) {
                result.add(
                    FontEntry(
                        displayName = name,
                        fontKey = name,
                        category = "System",
                        assetPath = null,
                        systemTypeface = tf
                    )
                )
            }

            cachedFonts = result
            return result
        }
    }

    internal fun buildFontDisplayName(fileName: String, hasDuplicateStem: Boolean): String {
        val stem = fileName.substringBeforeLast(".")
        val ext = fileName.substringAfterLast(".", "").uppercase(Locale.ROOT)
        val baseClean = stem
            .replace("_", " ")
            .replace("-", " ")
            .trim()
            .ifBlank { fileName }
        return if (hasDuplicateStem && ext.isNotEmpty()) {
            "$baseClean ($ext)"
        } else {
            baseClean
        }
    }

    fun prewarmFontsAsync(context: Context, limit: Int = 40) {
        val appCtx = context.applicationContext
        runCatching {
            com.tzerone.tzphotoedit.engine.RenderCacheManager.ioExecutor.execute {
                try {
                    val entries = runCatching { loadFonts(appCtx) }.getOrNull() ?: return@execute
                    var count = 0
                    for (entry in entries) {
                        if (count >= limit) break
                        if (entry.assetPath != null || entry.filePath != null) {
                            resolveTypeface(appCtx, entry.fontKey, Typeface.NORMAL)
                            count++
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
    }

    fun getCachedTypeface(fontKeyOrName: String, styleBits: Int = Typeface.NORMAL): Typeface? {
        val cleanKey = fontKeyOrName.trim()
        if (cleanKey.isEmpty()) {
            return if (styleBits == Typeface.NORMAL) Typeface.SANS_SERIF else Typeface.create(Typeface.SANS_SERIF, styleBits)
        }
        val cacheKey = if (styleBits == Typeface.NORMAL) cleanKey else "$cleanKey#$styleBits"
        typefaceCache[cacheKey]?.let { return it }
        val base = AppDefaults.systemFontFallbackMap[cleanKey] ?: typefaceCache[cleanKey] ?: return null
        if (styleBits == Typeface.NORMAL) return base
        val styled = Typeface.create(base, styleBits)
        typefaceCache.putIfAbsent(cacheKey, styled)
        return styled
    }

    fun resolveTypeface(context: Context?, fontKeyOrName: String, styleBits: Int = Typeface.NORMAL): Typeface {
        val cleanKey = fontKeyOrName.trim()
        if (cleanKey.isEmpty()) {
            return if (styleBits == Typeface.NORMAL) Typeface.SANS_SERIF else Typeface.create(Typeface.SANS_SERIF, styleBits)
        }
        val cacheKey = if (styleBits == Typeface.NORMAL) cleanKey else "$cleanKey#$styleBits"
        typefaceCache[cacheKey]?.let { return it }

        val base = AppDefaults.systemFontFallbackMap[cleanKey] ?: run {
            typefaceCache[cleanKey]?.let { return@run it }
            if (context == null) return@run Typeface.SANS_SERIF

            var found: Typeface? = null
            if (cleanKey.startsWith("tz_font://fonts/")) {
                val leaf = cleanKey.removePrefix("tz_font://fonts/").substringAfterLast('/')
                if (leaf.isNotEmpty()) {
                    val f = File(AppStorageManager.getMyFontsDir(context), leaf)
                    if (f.exists() && f.isFile) {
                        found = runCatching { Typeface.createFromFile(f) }.getOrNull()
                    }
                }
            } else if (cleanKey.startsWith("fonts/")) {
                found = runCatching { Typeface.createFromAsset(context.assets, cleanKey) }.getOrNull()
                if (found == null) {
                    val cat = cleanKey.removePrefix("fonts/").substringBefore('/', "")
                    if (cat.isNotEmpty()) {
                        val fallbackAsset = loadFonts(context)
                            .firstOrNull { it.category.equals(cat, ignoreCase = true) && it.assetPath != null }
                            ?.assetPath
                        if (fallbackAsset != null) {
                            found = runCatching { Typeface.createFromAsset(context.assets, fallbackAsset) }.getOrNull()
                        }
                    }
                }
            } else if (cleanKey.startsWith("/") || cleanKey.startsWith("file://")) {
                val file = File(cleanKey.removePrefix("file://"))
                if (file.exists() && file.isFile) {
                    found = runCatching { Typeface.createFromFile(file) }.getOrNull()
                }
            }
            if (found == null) {
                val fonts = loadFonts(context)
                val cleanLeaf = cleanKey.substringAfterLast('/')
                val normalized = cleanLeaf.substringBeforeLast('.')
                    .replace("_", " ").replace("-", " ").trim()
                val match = fonts.firstOrNull {
                    it.fontKey.equals(cleanKey, ignoreCase = true) ||
                        it.displayName.equals(cleanKey, ignoreCase = true)
                } ?: fonts.firstOrNull {
                    val entryFile = it.fontKey.substringAfterLast('/')
                    entryFile.equals(cleanKey, ignoreCase = true) ||
                        entryFile.equals(cleanLeaf, ignoreCase = true) ||
                        entryFile.substringBeforeLast('.').equals(cleanKey, ignoreCase = true) ||
                        entryFile.substringBeforeLast('.').equals(cleanLeaf, ignoreCase = true) ||
                        entryFile.substringBeforeLast('.').replace("_", " ").replace("-", " ").trim()
                            .equals(normalized, ignoreCase = true)
                }
                found = when {
                    match?.filePath != null -> runCatching {
                        Typeface.createFromFile(File(match.filePath))
                    }.getOrNull()
                    match?.assetPath != null -> runCatching {
                        Typeface.createFromAsset(context.assets, match.assetPath)
                    }.getOrNull()
                    match?.systemTypeface != null -> match.systemTypeface
                    else -> null
                }
            }
            val resolvedBase = found ?: Typeface.SANS_SERIF
            typefaceCache.putIfAbsent(cleanKey, resolvedBase)
            resolvedBase
        }

        if (styleBits == Typeface.NORMAL) return base
        val styled = Typeface.create(base, styleBits)
        typefaceCache.putIfAbsent(cacheKey, styled)
        return styled
    }

    fun loadBackgrounds(context: Context): List<AssetImageItem> {
        cachedBackgrounds?.let { return it }
        synchronized(this) {
            cachedBackgrounds?.let { return it }
            val items = ArrayList<AssetImageItem>()
            val folders = runCatching { context.assets.list("bg")?.toList().orEmpty() }.getOrDefault(emptyList())
            for (folder in folders.sorted()) {
                val files = runCatching { context.assets.list("bg/$folder")?.toList().orEmpty() }.getOrDefault(emptyList())
                val fullFile = files.firstOrNull { it.startsWith("1.") }
                    ?: files.firstOrNull { !it.startsWith("thumb") }
                    ?: continue
                val thumbFile = files.firstOrNull { it.startsWith("thumb") } ?: fullFile
                items.add(
                    AssetImageItem(
                        title = cleanAssetTitle(folder),
                        category = "bg",
                        thumbUri = "asset://bg/$folder/$thumbFile",
                        fullUri = "asset://bg/$folder/$fullFile"
                    )
                )
            }
            cachedBackgrounds = items
            return items
        }
    }

    fun loadQuotes(context: Context, langCode: String): Map<String, List<String>> {
        cachedQuotesByLang[langCode]?.let { return it }
        val appCtx = context.applicationContext
        val out = LinkedHashMap<String, List<String>>()
        val files = runCatching { appCtx.assets.list("quotes/$langCode")?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .sortedWith(
                compareBy<String>(
                    { it.substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE },
                    { it }
                )
            )
        for (fn in files) {
            val parsed = runCatching {
                val raw = appCtx.assets.open("quotes/$langCode/$fn")
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
                val obj = JSONObject(raw)
                val arr = obj.optJSONArray("quotes") ?: return@runCatching null
                val list = List(arr.length()) { idx -> arr.optString(idx) }.filter { it.isNotBlank() }
                val jsonCategory = obj.optString("category").ifBlank { obj.optString("title") }
                Pair(resolveQuoteCategoryTitle(fn, jsonCategory), list)
            }.getOrNull()
            if (parsed != null && parsed.second.isNotEmpty()) {
                out[parsed.first] = parsed.second
            }
        }
        val result = if (out.isEmpty()) {
            if (langCode == "bn") AppDefaults.quotesBn else AppDefaults.quotesEn
        } else {
            out
        }
        cachedQuotesByLang.putIfAbsent(langCode, result)
        return cachedQuotesByLang[langCode] ?: result
    }

    private fun resolveAssetFontKey(context: Context, rawFontKey: String): String {
        val cleanKey = rawFontKey.trim()
        if (cleanKey.isEmpty()) return "Sans Regular"
        if (AppDefaults.systemFontFallbackMap.containsKey(cleanKey)) return cleanKey
        if (cleanKey.startsWith("fonts/")) return cleanKey
        if (cleanKey.startsWith("/") || cleanKey.startsWith("file://")) {
            val file = File(cleanKey.removePrefix("file://"))
            if (file.exists() && file.isFile) return cleanKey
        }
        val fonts = loadFonts(context)
        val cleanLeaf = cleanKey.substringAfterLast('/')
        val normalized = cleanLeaf.substringBeforeLast('.')
            .replace("_", " ").replace("-", " ").trim()
        val match = fonts.firstOrNull {
            it.fontKey.equals(cleanKey, ignoreCase = true) ||
                it.displayName.equals(cleanKey, ignoreCase = true)
        } ?: fonts.firstOrNull {
            val entryFile = it.fontKey.substringAfterLast('/')
            entryFile.equals(cleanLeaf, ignoreCase = true) ||
                entryFile.substringBeforeLast('.').equals(cleanLeaf, ignoreCase = true) ||
                entryFile.substringBeforeLast('.').replace("_", " ").replace("-", " ").trim()
                    .equals(normalized, ignoreCase = true)
        }
        return match?.fontKey ?: cleanKey
    }

    private fun loadPresetFromTzAsset(context: Context, presetId: String, assetPath: String): AssetPreset? {
        return runCatching {
            val safeDirName = presetId.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "preset" }
            val presetDir = File(context.filesDir, "preset_assets/$safeDirName").apply { mkdirs() }
            val presetDirCanon = presetDir.canonicalPath

            var projectJsonText: String? = null
            var thumbFile: File? = null
            val mediaMap = HashMap<String, String>()
            val fontMap = HashMap<String, String>()

            context.assets.open(assetPath).use { rawStream ->
                ZipInputStream(rawStream).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val name = entry.name.replace('\\', '/').trimStart('/')
                            if (name.isNotEmpty() && !name.contains("..")) {
                                when {
                                    name == "project.json" -> {
                                        projectJsonText = zis.readBytes().toString(Charsets.UTF_8)
                                    }
                                    name == "thumb.png" -> {
                                        val bytes = zis.readBytes()
                                        val target = File(presetDir, "thumb.png")
                                        if (target.canonicalPath.startsWith(presetDirCanon + File.separator)) {
                                            if (!target.exists() || target.length() != bytes.size.toLong()) {
                                                target.writeBytes(bytes)
                                            }
                                            thumbFile = target
                                        }
                                    }
                                    name.startsWith("media/") -> {
                                        val bytes = zis.readBytes()
                                        val target = File(presetDir, name)
                                        if (target.canonicalPath.startsWith(presetDirCanon + File.separator)) {
                                            target.parentFile?.mkdirs()
                                            if (!target.exists() || target.length() != bytes.size.toLong()) {
                                                target.writeBytes(bytes)
                                            }
                                            mediaMap["tz_asset://$name"] = target.absolutePath
                                        }
                                    }
                                    name.startsWith("fonts/") -> {
                                        val bytes = zis.readBytes()
                                        val leaf = name.substringAfterLast('/')
                                        val tzFontUri = "tz_font://$name"
                                        val bundled = resolveAssetFontKey(context, tzFontUri)
                                        if (bundled != tzFontUri) {
                                            fontMap[tzFontUri] = bundled
                                            if (leaf.isNotEmpty()) {
                                                fontMap["tz_font://fonts/$leaf"] = bundled
                                            }
                                        } else {
                                            val target = File(presetDir, name)
                                            if (target.canonicalPath.startsWith(presetDirCanon + File.separator)) {
                                                target.parentFile?.mkdirs()
                                                if (!target.exists() || target.length() != bytes.size.toLong()) {
                                                    target.writeBytes(bytes)
                                                }
                                                fontMap[tzFontUri] = target.absolutePath
                                                if (leaf.isNotEmpty()) {
                                                    fontMap["tz_font://fonts/$leaf"] = target.absolutePath
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        zis.closeEntry()
                        entry = zis.nextEntry
                    }
                }
            }

            val jsonStr = projectJsonText ?: return@runCatching null
            val parsed = ProjectState.fromJson(JSONObject(jsonStr))
            val rewritten = AppStorageManager.rewriteProjectMediaAndFontPaths(parsed, mediaMap, fontMap)
            val displayTitle = cleanAssetTitle(presetId)
            val finalProject = rewritten.copy(id = "preset_$presetId", name = displayTitle)
            AssetPreset(
                id = presetId,
                name = displayTitle,
                thumbUri = thumbFile?.absolutePath,
                project = finalProject
            )
        }.getOrNull()
    }

    fun loadDefaultPreset(context: Context): ProjectState? {
        cachedPresets?.firstOrNull {
            it.id.equals("Default", ignoreCase = true) || it.id == "1.default"
        }?.let { return it.project }

        loadPresetFromTzAsset(context, "Default", "presets/Default.tz")?.let { return it.project }

        return runCatching {
            val raw = context.assets.open("presets/1.default/data.plab").bufferedReader().use { it.readText() }
            parsePlabProject(context, "1.default", JSONObject(raw))
        }.getOrNull() ?: loadPresets(context).firstOrNull()?.project
    }

    fun loadPresets(context: Context): List<AssetPreset> {
        cachedPresets?.let { return it }
        synchronized(this) {
            cachedPresets?.let { return it }
            val list = ArrayList<AssetPreset>()
            val entries = runCatching { context.assets.list("presets")?.toList().orEmpty() }.getOrDefault(emptyList())

            val tzFiles = entries
                .filter { it.endsWith(".tz", ignoreCase = true) }
                .sortedWith(
                    compareBy<String>(
                        { !it.equals("Default.tz", ignoreCase = true) },
                        { it.lowercase(Locale.ROOT) }
                    )
                )

            for (tzName in tzFiles) {
                val presetId = tzName.substringBeforeLast('.')
                val preset = loadPresetFromTzAsset(context, presetId, "presets/$tzName") ?: continue
                list.add(preset)
            }

            for (folder in entries.filterNot { it.endsWith(".tz", ignoreCase = true) }.sorted()) {
                val dir = "presets/$folder"
                val files = runCatching { context.assets.list(dir)?.toList().orEmpty() }.getOrDefault(emptyList())
                if (!files.contains("data.plab")) continue
                val thumb = if (files.contains("thumb")) "asset://$dir/thumb" else null

                val parsed = runCatching {
                    val raw = context.assets.open("$dir/data.plab").bufferedReader().use { it.readText() }
                    parsePlabProject(context, folder, JSONObject(raw))
                }.getOrNull() ?: continue

                list.add(
                    AssetPreset(
                        id = folder,
                        name = cleanAssetTitle(folder),
                        thumbUri = thumb,
                        project = parsed
                    )
                )
            }
            cachedPresets = list
            return list
        }
    }

    fun loadTextStyles(context: Context): List<AssetTextStyle> {
        cachedTextStyles?.let { return it }
        synchronized(this) {
            cachedTextStyles?.let { return it }
            val list = ArrayList<AssetTextStyle>()
            val entries = runCatching { context.assets.list("textstyles")?.toList().orEmpty() }.getOrDefault(emptyList())
            for (entry in entries.sorted()) {
                if (entry.endsWith(".json", ignoreCase = true)) {
                    val raw = runCatching {
                        context.assets.open("textstyles/$entry").bufferedReader().use { it.readText() }
                    }.getOrNull() ?: continue
                    val imported = runCatching { JsonPresetCodec.importStylesJson(raw) }.getOrDefault(emptyList())
                    val baseName = cleanAssetTitle(entry.substringBeforeLast('.'))
                    imported.forEachIndexed { idx, st ->
                        val resolvedFont = resolveAssetFontKey(context, st.fontName)
                        val resolvedStyle = if (resolvedFont != st.fontName) st.copy(fontName = resolvedFont) else st
                        val tpl = resolvedStyle.toTemplateTextLayer(id = "style_${entry.substringBeforeLast('.')}_$idx")
                        val (mw, mh) = com.tzerone.tzphotoedit.engine.PixelLabRenderer.measureTextBounds(tpl, context)
                        list.add(
                            AssetTextStyle(
                                id = resolvedStyle.id,
                                name = if (imported.size == 1) baseName else "$baseName ${idx + 1}",
                                thumbUri = null,
                                template = tpl.copy(width = mw, height = mh)
                            )
                        )
                    }
                    continue
                }
                val dir = "textstyles/$entry"
                val files = runCatching { context.assets.list(dir)?.toList().orEmpty() }.getOrDefault(emptyList())
                if (!files.contains("data.plab")) continue
                val thumb = if (files.contains("thumb")) "asset://$dir/thumb" else null

                val parsed = runCatching {
                    val raw = context.assets.open("$dir/data.plab").bufferedReader().use { it.readText() }
                    parsePlabTextLayer(context, "style_$entry", JSONObject(raw), 1080, 1080)
                }.getOrNull() ?: continue

                list.add(
                    AssetTextStyle(
                        id = entry,
                        name = "Style $entry",
                        thumbUri = thumb,
                        template = parsed
                    )
                )
            }
            cachedTextStyles = list
            return list
        }
    }

    private fun parsePlabProject(context: Context, id: String, json: JSONObject): ProjectState {
        val rawW = json.optInt("bgWidth", 1080)
        val rawH = json.optInt("bgHeight", 1080)
        val w = if (rawW < 64) 1080 else rawW.coerceIn(240, 2560)
        val h = if (rawH < 64) 1080 else rawH.coerceIn(240, 2560)

        val bgTypeInt = json.optInt("bgType", 2)
        val bgPhoto = json.optString("bgPhotoPath", "")
        val bgType = when (bgTypeInt) {
            1 -> BackgroundType.COLOR
            2 -> BackgroundType.GRADIENT
            3 -> if (bgPhoto.isNotBlank()) BackgroundType.IMAGE else BackgroundType.GRADIENT
            4 -> BackgroundType.TRANSPARENT
            else -> BackgroundType.GRADIENT
        }
        val gradType = if (json.optInt("bgGradientType", 1) == 2) GradientDirection.RADIAL else GradientDirection.LINEAR_V
        val gStart = json.optInt("bgGradientStart", Color.parseColor("#B8C6DB"))
        val gEnd = json.optInt("bgGradientEnd", Color.parseColor("#6B7B8C"))
        val bgGrad = parseV2Gradient(json.optString("bgGradientV2", "")) ?: GradientFill(
            type = gradType,
            stops = listOf(GradientStop(0f, gStart), GradientStop(1f, gEnd))
        )

        val bg = BackgroundState(
            type = bgType,
            color = json.optInt("bgColor", Color.WHITE),
            gradient = bgGrad,
            imageUri = if (bgPhoto.isNotBlank()) "asset://$bgPhoto" else null,
            imageRotation = json.optInt("bgRotation", 0)
        )

        val fx = EffectsState(
            vignetteEnabled = json.optBoolean("effectVignetteEnabled", false),
            vignetteColor = json.optInt("effectVignetteColor", Color.BLACK),
            vignetteAlpha = json.optInt("effectVignetteAlpha", 170),
            noiseEnabled = json.optBoolean("effectNoiseEnabled", false),
            noiseAlpha = json.optInt("effectNoiseAlpha", 50),
            noiseScale = json.optInt("effectNoiseVal2", 7),
            stripesEnabled = json.optBoolean("effectStripesEnabled", false),
            stripesAlpha = json.optInt("effectStripesAlpha", 90),
            stripesRepeat = json.optInt("effectStripesVal2", 10),
            brightness = json.optInt("effectBrightnessVal", 0),
            contrast = json.optInt("effectContrastVal", 0),
            hue = json.optInt("effectHueVal", 0),
            saturation = json.optInt("effectSaturationVal", 0)
        )

        val layers = ArrayList<CanvasLayer>()
        val ids = json.optJSONArray("objectsIds")
        val bundle = json.optJSONObject("objectsBundle")
        if (ids != null && bundle != null) {
            for (i in 0 until ids.length()) {
                val oid = ids.optString(i)
                val obj = bundle.optJSONObject(oid) ?: continue
                if (oid.startsWith("text")) {
                    layers.add(parsePlabTextLayer(context, oid, obj, w, h))
                }
            }
        }

        return ProjectState(
            id = "preset_$id",
            name = cleanAssetTitle(id),
            width = w,
            height = h,
            background = bg,
            effects = fx,
            layers = layers
        )
    }

    private fun parsePlabTextLayer(
        context: Context,
        id: String,
        obj: JSONObject,
        targetW: Int,
        targetH: Int
    ): TextLayer {
        val text = obj.optString("textTextString", "New Text").ifBlank { "New Text" }
        val oldW = obj.optDouble("shapeOldContainerWidth", 790.0).toFloat().coerceAtLeast(1f)
        val oldH = obj.optDouble("shapeOldContainerHeight", 790.0).toFloat().coerceAtLeast(1f)
        val scaleFactor = minOf(targetW / oldW, targetH / oldH)

        val fontObj = obj.optJSONObject("textTextFont")?.optJSONObject("interval1")
        val fontPath = fontObj?.optString("textsIntervalsFont", "").orEmpty().ifBlank { "Sans Regular" }

        val colorObj = obj.optJSONObject("textTextColor")?.optJSONObject("interval1")
        val textColor = colorObj?.optInt("textsIntervalsColor", Color.WHITE) ?: Color.WHITE

        val fillInt = obj.optInt("textTextFillType", 1)
        val fillType = if (fillInt == 2) FillType.GRADIENT else FillType.COLOR

        val gDir = if (obj.optInt("textTextGradientType", 1) == 2) GradientDirection.RADIAL else GradientDirection.LINEAR_V
        val textGrad = parseV2Gradient(obj.optString("textTextGradientV2", "")) ?: GradientFill(
            type = gDir,
            stops = listOf(
                GradientStop(0f, obj.optInt("textTextGradientStartColor", -3355444)),
                GradientStop(1f, obj.optInt("textTextGradientEndColor", -12303292))
            )
        )

        val rawSize = obj.optString("textTextSize", "79.0").toFloatOrNull() ?: 79f
        val fontSize = (rawSize * scaleFactor).coerceIn(28f, 260f)

        val rawAlign = obj.optInt("textAlignment", 17)
        val align = when {
            rawAlign == 3 -> 0
            rawAlign == 5 -> 2
            else -> 1
        }

        val isBold = (obj.optJSONObject("textBold")?.length() ?: 0) > 0
        val isItalic = (obj.optJSONObject("textItalic")?.length() ?: 0) > 0
        val isUnder = (obj.optJSONObject("textUnder")?.length() ?: 0) > 0

        val strokeEnabled = obj.optBoolean("textStrokeEnabled", false)
        val strokeWidth = (obj.optString("textStrokeWidth", "4.0").toFloatOrNull() ?: 4f) * scaleFactor
        val strokeColor = obj.optInt("textStrokeColor", Color.BLACK)

        val outerEnabled = obj.optBoolean("textOuterEnabled", false)
        val outerColor = obj.optInt("textOuterColor", Color.argb(140, 0, 0, 0))
        val outerRadius = (obj.optString("textOuterRadius", "10.0").toFloatOrNull() ?: 10f) * scaleFactor
        val outerDx = obj.optInt("textOuterDx", 0).toFloat() * scaleFactor
        val outerDy = obj.optInt("textOuterDy", 0).toFloat() * scaleFactor

        val innerEnabled = obj.optBoolean("textInnerEnabled", false)
        val innerColor = obj.optInt("textInnerColor", Color.BLACK)
        val innerRadius = (obj.optString("textInnerRadius", "3.0").toFloatOrNull() ?: 3f) * scaleFactor
        val innerDx = (obj.optString("textInnerDx", "0.0").toFloatOrNull() ?: 0f) * scaleFactor
        val innerDy = (obj.optString("textInnerDy", "0.0").toFloatOrNull() ?: 0f) * scaleFactor

        val embossEnabled = obj.optBoolean("textEmbossEnabled", false)
        val threeDEnabled = obj.optBoolean("textThreeDEnabled", false)
        val reflectionEnabled = obj.optBoolean("textReflectionEnabled", false)

        val texPath = obj.optString("textTextureImagePath", "")
        val texUri = if (texPath.isNotBlank() && !texPath.startsWith("/")) "asset://$texPath" else null

        val layer = TextLayer(
            id = id,
            name = text.take(18),
            x = targetW / 2f,
            y = targetH / 2f,
            rotation = obj.optString("textRotation", "0.0").toFloatOrNull() ?: 0f,
            rotX = obj.optDouble("textRotationX", 0.0).toFloat(),
            rotY = obj.optDouble("textRotationY", 0.0).toFloat(),
            opacity = obj.optInt("textOpacity", 100),
            text = text,
            fontName = fontPath,
            fontSize = fontSize,
            bold = isBold,
            italic = isItalic,
            underline = isUnder,
            align = align,
            letterSpacing = (obj.optDouble("textLetterSpacing", 0.0).toFloat() / 100f).coerceIn(-0.1f, 0.8f),
            curve = obj.optInt("textTextCurve", 0),
            fillType = fillType,
            colorEnabled = true,
            color = textColor,
            gradient = textGrad,
            textureUri = texUri,
            stroke = StrokeConfig(enabled = strokeEnabled, color = strokeColor, width = strokeWidth.coerceIn(1f, 32f)),
            shadow = ShadowConfig(
                enabled = outerEnabled,
                color = outerColor,
                blur = outerRadius.coerceIn(0f, 50f),
                offsetX = outerDx,
                offsetY = outerDy,
                outerGlow = obj.optBoolean("textOuterGlowEnabled", false)
            ),
            innerShadow = ShadowConfig(
                enabled = innerEnabled,
                color = innerColor,
                blur = innerRadius.coerceIn(0f, 40f),
                offsetX = innerDx,
                offsetY = innerDy
            ),
            emboss = EmbossConfig(
                enabled = embossEnabled,
                lightAngle = obj.optInt("textEmbossLightAngle", 90),
                intensity = obj.optInt("textEmbossIntensity", 60),
                ambient = obj.optInt("textEmbossAmbient", 50),
                hardness = obj.optInt("textEmbossHardness", 40),
                bevel = obj.optInt("textEmbossBevel", 30)
            ),
            background = TextBackgroundConfig(
                enabled = obj.optBoolean("textBgEnabled", false),
                fillType = if (obj.optInt("textBgFillType", 1) == 2) FillType.GRADIENT else FillType.COLOR,
                color = obj.optInt("textBgColor", Color.parseColor("#0079FF")),
                padLeft = obj.optDouble("textBgPaddingLeft", 12.0).toFloat(),
                padRight = obj.optDouble("textBgPaddingRight", 12.0).toFloat(),
                padTop = obj.optDouble("textBgPaddingTop", 8.0).toFloat(),
                padBottom = obj.optDouble("textBgPaddingBottom", 8.0).toFloat(),
                radius = obj.optDouble("textBgBorderRadius", 0.0).toFloat()
            ),
            threeD = ThreeDConfig(
                enabled = threeDEnabled,
                depth = obj.optInt("textThreeDDepth", 25).coerceIn(1, 45),
                darken = obj.optInt("textThreeDDepthDarken", 30),
                angle = 135,
                colorAuto = obj.optBoolean("textThreeDDepthColorAutomatic", true),
                color = obj.optInt("textThreeDDepthColorFill", Color.parseColor("#1E293B"))
            ),
            reflection = ReflectionConfig(
                enabled = reflectionEnabled,
                offset = obj.optDouble("textReflectionOffset", 0.0).toFloat(),
                opacity = 40
            )
        )

        val (mw, mh) = com.tzerone.tzphotoedit.engine.PixelLabRenderer.measureTextBounds(layer, context)
        return layer.copy(width = mw, height = mh)
    }

    private fun parseV2Gradient(raw: String): GradientFill? {
        if (!raw.startsWith("v2;")) return null
        val parts = raw.split(";")
        if (parts.size < 5) return null
        val typeInt = parts[1].toIntOrNull() ?: 1
        val colors = parts[3].split("/").mapNotNull { it.toIntOrNull() }
        val positions = parts[4].split("/").mapNotNull { it.toFloatOrNull() }
        if (colors.size < 2) return null
        val stops = colors.mapIndexed { idx, col ->
            GradientStop(positions.getOrElse(idx) { idx.toFloat() / (colors.size - 1) }, col)
        }
        val dir = when (typeInt) {
            2 -> GradientDirection.LINEAR_H
            4, 5, 6 -> GradientDirection.RADIAL
            else -> GradientDirection.LINEAR_V
        }
        return GradientFill(type = dir, angle = 180f, stops = stops)
    }

    fun resolveQuoteCategoryTitle(rawFileName: String, jsonCategory: String? = null): String {
        val fromJson = jsonCategory?.trim().orEmpty()
        if (fromJson.isNotEmpty()) {
            return repairUtf8Mojibake(fromJson).trim()
        }
        return cleanAssetTitle(repairUtf8Mojibake(rawFileName))
    }

    internal fun repairUtf8Mojibake(raw: String): String {
        if (raw.isEmpty() || raw.all { it.code < 0x80 }) return raw
        var cur = raw
        var candidate = raw
        var recoveredNonLatin1 = false
        for (pass in 0 until 4) {
            if (candidate.all { it.code < 0x80 }) break
            val bytes = encodeSingleByteUtf8Leak(candidate) ?: break
            val decoded = decodeStrictUtf8OrNull(bytes) ?: break
            if (decoded == candidate) break
            candidate = decoded
            if (candidate.any { it.code > 0xFF }) {
                cur = candidate
                recoveredNonLatin1 = true
                break
            }
        }
        return if (recoveredNonLatin1) cur else raw
    }

    private fun decodeStrictUtf8OrNull(bytes: ByteArray): String? = try {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: Exception) {
        null
    }

    private fun encodeSingleByteUtf8Leak(s: String): ByteArray? {
        var hasHighByte = false
        val out = ByteArray(s.length)
        for (i in s.indices) {
            val code = s[i].code
            val b: Int = when {
                code <= 0xFF -> code
                else -> cp1252UnicodeToByte(code) ?: return null
            }
            if (b >= 0x80) hasHighByte = true
            out[i] = b.toByte()
        }
        return if (hasHighByte) out else null
    }

    private fun cp1252UnicodeToByte(code: Int): Int? = when (code) {
        0x20AC -> 0x80
        0x201A -> 0x82
        0x0192 -> 0x83
        0x201E -> 0x84
        0x2026 -> 0x85
        0x2020 -> 0x86
        0x2021 -> 0x87
        0x02C6 -> 0x88
        0x2030 -> 0x89
        0x0160 -> 0x8A
        0x2039 -> 0x8B
        0x0152 -> 0x8C
        0x017D -> 0x8E
        0x2018 -> 0x91
        0x2019 -> 0x92
        0x201C -> 0x93
        0x201D -> 0x94
        0x2022 -> 0x95
        0x2013 -> 0x96
        0x2014 -> 0x97
        0x02DC -> 0x98
        0x2122 -> 0x99
        0x0161 -> 0x9A
        0x203A -> 0x9B
        0x0153 -> 0x9C
        0x017E -> 0x9E
        0x0178 -> 0x9F
        else -> null
    }

    private fun cleanAssetTitle(raw: String): String {
        val stripped = raw.replace(Regex("^[0-9z]+\\."), "")
        return stripped.replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .replace("_", " ")
            .replace("-", " ")
            .trim()
            .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
    }
}
