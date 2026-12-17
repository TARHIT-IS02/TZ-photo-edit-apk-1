package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Persistence & asset manager for imported custom brushes, favorites, and PNG brush tip I/O.
 * Stores custom brush tips and manifest.json inside TZ Photo Edit/Brushes/.
 */
object BrushPackRepository : BrushPackCodec.PngCodecDelegate {

    enum class DuplicateStrategy {
        SKIP,
        REPLACE,
        KEEP_BOTH
    }

    data class ImportSummary(
        val added: Int,
        val replaced: Int,
        val skipped: Int
    )

    private data class StoredBrushRecord(
        val id: String,
        val name: String,
        val category: String,
        val tipFileName: String,
        val width: Int,
        val height: Int,
        val defaultHardness: Int,
        val spacing: Float,
        val rot: Boolean,
        val sourceFormat: String
    )

    private const val PREFS_BRUSHES = "tz_brush_prefs_v1"
    private const val KEY_FAVORITES = "favorite_brush_ids_v1"
    private const val MANIFEST_FILE = "manifest.json"
    private const val TIPS_SUBDIR = "tips"

    private val lock = Any()
    @Volatile
    private var loadedOnce = false
    private val records = ArrayList<StoredBrushRecord>()
    private val favoriteIds = LinkedHashSet<String>()
    @Volatile
    private var favoritesLoaded = false

    private val builtinIds: Set<String> by lazy {
        BrushEngine.PRESETS.map { it.id }.toSet()
    }

    fun isBuiltIn(id: String): Boolean = id in builtinIds

    fun ensureLoaded(context: Context) {
        synchronized(lock) {
            loadFavoritesLocked(context)
            if (loadedOnce) return
            reloadFromDiskLocked(context)
            loadedOnce = true
        }
    }

    fun forceReload(context: Context) {
        synchronized(lock) {
            loadFavoritesLocked(context)
            reloadFromDiskLocked(context)
            loadedOnce = true
        }
    }

    private fun loadFavoritesLocked(context: Context) {
        if (favoritesLoaded) return
        val prefs = context.getSharedPreferences(PREFS_BRUSHES, Context.MODE_PRIVATE)
        val saved = prefs.getStringSet(KEY_FAVORITES, emptySet()).orEmpty()
        favoriteIds.clear()
        favoriteIds.addAll(saved)
        favoritesLoaded = true
    }

    private fun saveFavoritesLocked(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_BRUSHES, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_FAVORITES, favoriteIds.toSet()).apply()
    }

    fun getFavoriteIds(context: Context): Set<String> {
        synchronized(lock) {
            loadFavoritesLocked(context)
            return favoriteIds.toSet()
        }
    }

    fun isFavorite(context: Context, id: String): Boolean {
        synchronized(lock) {
            loadFavoritesLocked(context)
            return id in favoriteIds
        }
    }

    /**
     * If all [ids] are currently favorited, un-favorites them; otherwise marks all [ids] as favorites.
     * Returns true if the batch action resulted in favoriting them.
     */
    fun toggleFavorites(context: Context, ids: Collection<String>): Boolean {
        if (ids.isEmpty()) return false
        synchronized(lock) {
            loadFavoritesLocked(context)
            val allFav = ids.all { it in favoriteIds }
            if (allFav) {
                favoriteIds.removeAll(ids.toSet())
            } else {
                favoriteIds.addAll(ids)
            }
            saveFavoritesLocked(context)
            return !allFav
        }
    }

    private fun reloadFromDiskLocked(context: Context) {
        val baseDir = AppStorageManager.getBrushesDir(context)
        val tipsDir = File(baseDir, TIPS_SUBDIR).apply { mkdirs() }
        val manifest = File(baseDir, MANIFEST_FILE)
        records.clear()
        if (manifest.exists() && manifest.isFile) {
            runCatching {
                val root = JSONObject(manifest.readText(Charsets.UTF_8))
                val arr = root.optJSONArray("brushes") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim()
                    val tipFileName = o.optString("tipFile").trim()
                    if (id.isBlank() || name.isBlank() || tipFileName.isBlank()) continue
                    val tipFile = File(tipsDir, tipFileName)
                    if (!tipFile.exists() || tipFile.length() <= 0L) continue
                    records.add(
                        StoredBrushRecord(
                            id = id,
                            name = name,
                            category = o.optString("category", "Imported").ifBlank { "Imported" },
                            tipFileName = tipFileName,
                            width = o.optInt("width", 128).coerceIn(8, BrushPackCodec.MAX_TIP_DIM),
                            height = o.optInt("height", 128).coerceIn(8, BrushPackCodec.MAX_TIP_DIM),
                            defaultHardness = o.optInt("hardness", 85).coerceIn(0, 100),
                            spacing = o.optDouble("spacing", 0.18).toFloat().coerceIn(0.04f, 1.5f),
                            rot = o.optBoolean("rot", false),
                            sourceFormat = o.optString("sourceFormat", "custom")
                        )
                    )
                }
            }
        }
        syncEngineLocked(tipsDir)
    }

    private fun writeManifestLocked(context: Context) {
        val baseDir = AppStorageManager.getBrushesDir(context)
        val manifest = File(baseDir, MANIFEST_FILE)
        val arr = JSONArray()
        for (r in records) {
            arr.put(
                JSONObject().apply {
                    put("id", r.id)
                    put("name", r.name)
                    put("category", r.category)
                    put("tipFile", r.tipFileName)
                    put("width", r.width)
                    put("height", r.height)
                    put("hardness", r.defaultHardness)
                    put("spacing", r.spacing.toDouble())
                    put("rot", r.rot)
                    put("sourceFormat", r.sourceFormat)
                }
            )
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("brushes", arr)
        }
        manifest.writeText(root.toString(2), Charsets.UTF_8)
        syncEngineLocked(File(baseDir, TIPS_SUBDIR))
    }

    private fun syncEngineLocked(tipsDir: File) {
        val list = records.map { r ->
            BrushEngine.BrushPreset(
                id = r.id,
                name = r.name,
                category = r.category,
                shape = BrushEngine.TipShape.ROUND,
                defaultHardness = r.defaultHardness,
                tex = null,
                pow = 1f,
                rot = r.rot,
                spacing = r.spacing,
                isCustom = true,
                customTipPath = File(tipsDir, r.tipFileName).absolutePath,
                sourceFormat = r.sourceFormat,
                sizePx = max(r.width, r.height)
            )
        }
        BrushEngine.setCustomPresets(list)
    }

    fun getAllPresets(context: Context): List<BrushEngine.BrushPreset> {
        ensureLoaded(context)
        return BrushEngine.getAllPresets()
    }

    fun getCustomPresets(context: Context): List<BrushEngine.BrushPreset> {
        ensureLoaded(context)
        return BrushEngine.getCustomPresets()
    }

    fun hasDuplicateName(context: Context, name: String): Boolean {
        ensureLoaded(context)
        val key = name.trim()
        synchronized(lock) {
            return records.any { it.name.equals(key, ignoreCase = true) }
        }
    }

    fun addImportedBrushes(
        context: Context,
        tips: List<BrushPackCodec.ImportedBrushTip>,
        duplicateStrategy: DuplicateStrategy
    ): ImportSummary {
        ensureLoaded(context)
        var added = 0
        var replaced = 0
        var skipped = 0

        synchronized(lock) {
            val baseDir = AppStorageManager.getBrushesDir(context)
            val tipsDir = File(baseDir, TIPS_SUBDIR).apply { mkdirs() }

            for (tip in tips) {
                val pngBytes = encodeAlphaToPng(tip.width, tip.height, tip.alphaBytes) ?: continue
                val cleanName = tip.name.trim().ifBlank { "Imported Brush" }
                val existingIdx = records.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }

                if (existingIdx >= 0) {
                    when (duplicateStrategy) {
                        DuplicateStrategy.SKIP -> {
                            skipped++
                            continue
                        }
                        DuplicateStrategy.REPLACE -> {
                            val existing = records[existingIdx]
                            val tipFile = File(tipsDir, existing.tipFileName)
                            tipFile.writeBytes(pngBytes)
                            records[existingIdx] = existing.copy(
                                category = categoryLabelForFormat(tip.sourceFormat),
                                width = tip.width,
                                height = tip.height,
                                defaultHardness = tip.hardness,
                                spacing = tip.spacing,
                                rot = tip.rot,
                                sourceFormat = tip.sourceFormat
                            )
                            replaced++
                            continue
                        }
                        DuplicateStrategy.KEEP_BOTH -> {
                            // Fall through with deduplicated name
                        }
                    }
                }

                val uniqueName = makeUniqueNameLocked(cleanName)
                val id = "cb_${UUID.randomUUID().toString().replace("-", "").take(12)}"
                val fileName = "$id.png"
                File(tipsDir, fileName).writeBytes(pngBytes)
                records.add(
                    StoredBrushRecord(
                        id = id,
                        name = uniqueName,
                        category = categoryLabelForFormat(tip.sourceFormat),
                        tipFileName = fileName,
                        width = tip.width,
                        height = tip.height,
                        defaultHardness = tip.hardness,
                        spacing = tip.spacing,
                        rot = tip.rot,
                        sourceFormat = tip.sourceFormat
                    )
                )
                added++
            }
            if (added > 0 || replaced > 0) {
                writeManifestLocked(context)
            }
        }
        return ImportSummary(added, replaced, skipped)
    }

    private fun categoryLabelForFormat(fmt: String): String = when (fmt.lowercase()) {
        "abr" -> "Imported • ABR"
        "ai", "ai_zip", "illustrator" -> "Imported • AI"
        "svg" -> "Imported • SVG"
        else -> "Imported"
    }

    private fun makeUniqueNameLocked(base: String): String {
        if (records.none { it.name.equals(base, ignoreCase = true) }) return base
        var n = 2
        while (true) {
            val candidate = "$base ($n)"
            if (records.none { it.name.equals(candidate, ignoreCase = true) }) return candidate
            n++
        }
    }

    fun renameCustomBrush(context: Context, id: String, newName: String): Boolean {
        if (isBuiltIn(id)) return false
        val trimmed = newName.trim()
        if (trimmed.isBlank()) return false
        ensureLoaded(context)
        synchronized(lock) {
            val idx = records.indexOfFirst { it.id == id }
            if (idx < 0) return false
            records[idx] = records[idx].copy(name = trimmed)
            writeManifestLocked(context)
            return true
        }
    }

    fun duplicateBrushes(context: Context, ids: Collection<String>): List<BrushEngine.BrushPreset> {
        ensureLoaded(context)
        val targets = getAllPresets(context).filter { it.id in ids }
        if (targets.isEmpty()) return emptyList()
        val tips = toExportableTips(context, targets).map {
            it.copy(
                idHint = "dup_${UUID.randomUUID().toString().take(8)}",
                name = "${it.name} Copy"
            )
        }
        addImportedBrushes(context, tips, DuplicateStrategy.KEEP_BOTH)
        return getCustomPresets(context).takeLast(tips.size)
    }

    /**
     * Deletes custom brushes only. Built-in presets are always ignored/protected.
     * Returns count actually deleted.
     */
    fun deleteCustomBrushes(context: Context, ids: Collection<String>): Int {
        ensureLoaded(context)
        val deletable = ids.filterNot { isBuiltIn(it) }.toSet()
        if (deletable.isEmpty()) return 0
        var removed = 0
        synchronized(lock) {
            val tipsDir = File(AppStorageManager.getBrushesDir(context), TIPS_SUBDIR)
            val iter = records.iterator()
            while (iter.hasNext()) {
                val rec = iter.next()
                if (rec.id in deletable) {
                    runCatching { File(tipsDir, rec.tipFileName).delete() }
                    favoriteIds.remove(rec.id)
                    iter.remove()
                    removed++
                }
            }
            if (removed > 0) {
                saveFavoritesLocked(context)
                writeManifestLocked(context)
            }
        }
        return removed
    }

    fun toExportableTips(
        context: Context,
        presets: List<BrushEngine.BrushPreset>
    ): List<BrushPackCodec.ImportedBrushTip> {
        ensureLoaded(context)
        val out = ArrayList<BrushPackCodec.ImportedBrushTip>(presets.size)
        for (p in presets) {
            if (p.isCustom && !p.customTipPath.isNullOrBlank()) {
                val file = File(p.customTipPath)
                if (file.exists() && file.isFile) {
                    val decoded = runCatching { decodePngToAlpha(file.readBytes(), BrushPackCodec.MAX_TIP_DIM) }.getOrNull()
                    if (decoded != null) {
                        out.add(
                            BrushPackCodec.ImportedBrushTip(
                                idHint = p.id,
                                name = p.name,
                                width = decoded.first,
                                height = decoded.second,
                                alphaBytes = decoded.third,
                                spacing = p.spacing,
                                hardness = p.defaultHardness,
                                rot = p.rot,
                                sourceFormat = p.sourceFormat
                            )
                        )
                        continue
                    }
                }
            }
            // Render built-in procedural brush tip cleanly at 256x256
            val dim = 256
            val tipBmp = BrushEngine.makeTip(p, dim.toFloat(), p.defaultHardness)
            val w = tipBmp.width.coerceAtLeast(1)
            val h = tipBmp.height.coerceAtLeast(1)
            val px = IntArray(w * h)
            tipBmp.getPixels(px, 0, w, 0, 0, w, h)
            val alpha = ByteArray(w * h)
            for (i in px.indices) {
                alpha[i] = ((px[i] ushr 24) and 0xFF).toByte()
            }
            out.add(
                BrushPackCodec.ImportedBrushTip(
                    idHint = p.id,
                    name = p.name,
                    width = w,
                    height = h,
                    alphaBytes = alpha,
                    spacing = p.spacing,
                    hardness = p.defaultHardness,
                    rot = p.rot,
                    sourceFormat = if (p.isCustom) p.sourceFormat else "tz"
                )
            )
        }
        return out
    }

    // =========================================================================
    // PngCodecDelegate Implementation (OOM-guarded BitmapFactory PNG <-> Alpha)
    // =========================================================================

    override fun decodePngToAlpha(bytes: ByteArray, maxDim: Int): Triple<Int, Int, ByteArray>? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight
            if (rawW <= 0 || rawH <= 0) return null

            var sampleSize = 1
            while (max(rawW / sampleSize, rawH / sampleSize) > maxDim * 2) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            try {
                bmp.getPixels(px, 0, w, 0, 0, w, h)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }

            var minA = 255
            for (c in px) {
                val a = (c ushr 24) and 0xFF
                if (a < minA) minA = a
                if (minA < 250) break
            }
            val alpha = ByteArray(w * h)
            if (minA < 250) {
                for (i in px.indices) {
                    alpha[i] = ((px[i] ushr 24) and 0xFF).toByte()
                }
            } else {
                // Opaque monochrome stamp (black ink on white paper) -> invert luminance to alpha
                for (i in px.indices) {
                    val c = px[i]
                    val r = Color.red(c)
                    val g = Color.green(c)
                    val b = Color.blue(c)
                    val lum = (r * 77 + g * 150 + b * 29) ushr 8
                    alpha[i] = (255 - lum).coerceIn(0, 255).toByte()
                }
            }
            BrushPackCodec.downscaleAlphaIfNeeded(w, h, alpha, maxDim)
        }.getOrNull()
    }

    override fun encodeAlphaToPng(width: Int, height: Int, alphaBytes: ByteArray): ByteArray? {
        val countLong = width.toLong() * height.toLong()
        if (width <= 0 || height <= 0 || countLong > Int.MAX_VALUE.toLong() || alphaBytes.size < countLong.toInt()) {
            return null
        }
        return runCatching {
            val count = countLong.toInt()
            val px = IntArray(count)
            for (i in 0 until count) {
                val a = alphaBytes[i].toInt() and 0xFF
                px[i] = (a shl 24) // Black brush tip on transparent alpha
            }
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            try {
                bmp.setPixels(px, 0, width, 0, 0, width, height)
                val out = ByteArrayOutputStream()
                val ok = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                if (ok) out.toByteArray() else null
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }.getOrNull()
    }
}
