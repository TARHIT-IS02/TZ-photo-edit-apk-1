package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class SavedTextStyle(
    val id: String,
    val fontName: String = "Sans Regular",
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val letterSpacing: Float = 0f,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = true,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(enabled = false),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false),
    val emboss: EmbossConfig = EmbossConfig(),
    val background: TextBackgroundConfig = TextBackgroundConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val reflection: ReflectionConfig = ReflectionConfig(),
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val shining: ShiningConfig = ShiningConfig(),
    val glow: GlowConfig = GlowConfig(),
    val relight: RelightConfig = RelightConfig(),
    val rimLight: RimLightConfig = RimLightConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig()
) {
    fun applyTo(layer: TextLayer): TextLayer = layer.copy(
        fontName = fontName,
        bold = bold,
        italic = italic,
        underline = underline,
        strikethrough = strikethrough,
        letterSpacing = letterSpacing,
        fillType = fillType,
        colorEnabled = colorEnabled,
        color = color,
        gradient = gradient,
        textureUri = null,
        stroke = stroke,
        shadow = shadow,
        innerShadow = innerShadow,
        emboss = emboss,
        background = background,
        threeD = threeD,
        threeDShadow = threeDShadow,
        reflection = reflection,
        blendMode = blendMode,
        shining = shining,
        glow = glow,
        relight = relight,
        rimLight = rimLight,
        colorGrading = colorGrading
    )

    fun toTemplateTextLayer(id: String = this.id): TextLayer = applyTo(
        TextLayer(
            id = id,
            name = "New Text",
            x = 540f,
            y = 540f,
            text = "New Text",
            fontSize = 96f
        )
    )

    companion object {
        fun fromTextLayer(layer: TextLayer, id: String = "sty_${System.currentTimeMillis()}"): SavedTextStyle {
            return SavedTextStyle(
                id = id,
                fontName = layer.fontName,
                bold = layer.bold,
                italic = layer.italic,
                underline = layer.underline,
                strikethrough = layer.strikethrough,
                letterSpacing = layer.letterSpacing,
                fillType = layer.fillType,
                colorEnabled = layer.colorEnabled,
                color = layer.color,
                gradient = layer.gradient,
                stroke = layer.stroke,
                shadow = layer.shadow,
                innerShadow = layer.innerShadow,
                emboss = layer.emboss,
                background = layer.background,
                threeD = layer.threeD,
                threeDShadow = layer.threeDShadow,
                reflection = layer.reflection,
                blendMode = layer.blendMode,
                shining = layer.shining,
                glow = layer.glow,
                relight = layer.relight,
                rimLight = layer.rimLight,
                colorGrading = layer.colorGrading
            )
        }
    }
}

object JsonPresetCodec {
    internal const val PREFS_NAME = "pixellab_presets"
    internal const val KEY_CUSTOM_COLORS = "pl_colors"
    internal const val KEY_CUSTOM_GRADS = "pl_grads"
    internal const val KEY_RECENT_PALETTE = "pl_recent_palette_v1"
    internal const val KEY_SAVED_BG_PRESETS = "pl_bg_presets"
    internal const val KEY_CUSTOM_LAYOUTS = "pl_custom_layouts"
    const val MAX_RECENT_PALETTE_ITEMS = 10
    const val MAX_RECENT_COLORS = 10
    const val MAX_CUSTOM_GRADIENTS = 10
    internal const val FILE_MY_STYLES = "my_styles.json"

    val referenceDefaultStyles: List<SavedTextStyle> by lazy {
        listOf(
            SavedTextStyle(
                id = "def_1",
                fontName = "Sans Bold",
                bold = true,
                fillType = FillType.COLOR,
                color = Color.WHITE,
                stroke = StrokeConfig(enabled = true, color = Color.BLACK, width = 5f),
                shadow = ShadowConfig(enabled = true, color = Color.BLACK, blur = 1f, offsetX = 6f, offsetY = 6f)
            ),
            SavedTextStyle(
                id = "def_2",
                fontName = "Serif Bold",
                bold = true,
                fillType = FillType.GRADIENT,
                gradient = linearGrad(GradientDirection.LINEAR_V, "#F2A3BD", "#FDEEF3"),
                shadow = ShadowConfig(enabled = true, color = Color.argb(140, 0, 0, 0), blur = 10f, offsetX = 0f, offsetY = 5f)
            )
        )
    }

    internal fun linearGrad(dir: GradientDirection, startHex: String, endHex: String): GradientFill {
        return GradientFill(
            type = dir,
            angle = if (dir == GradientDirection.LINEAR_H) 90f else 180f,
            stops = listOf(GradientStop(0f, Color.parseColor(startHex)), GradientStop(1f, Color.parseColor(endHex)))
        )
    }

    fun colorToHex(color: Int): String {
        val a = Color.alpha(color)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return if (a >= 255) {
            String.format(Locale.US, "#%02x%02x%02x", r, g, b)
        } else {
            String.format(Locale.US, "#%02x%02x%02x%02x", r, g, b, a)
        }
    }

    fun parseHexColor(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val s = raw.trim().removePrefix("#")
        return runCatching {
            when (s.length) {
                3 -> {
                    val r = "${s[0]}${s[0]}".toInt(16)
                    val g = "${s[1]}${s[1]}".toInt(16)
                    val b = "${s[2]}${s[2]}".toInt(16)
                    Color.rgb(r, g, b)
                }
                6 -> Color.parseColor("#$s")
                8 -> {
                    // Support #RRGGBBAA (CSS from reference HTML) and #AARRGGBB gracefully
                    // In CSS / reference HTML, 8-char hex is #RRGGBBAA
                    val r = s.substring(0, 2).toInt(16)
                    val g = s.substring(2, 4).toInt(16)
                    val b = s.substring(4, 6).toInt(16)
                    val a = s.substring(6, 8).toInt(16)
                    Color.argb(a, r, g, b)
                }
                else -> null
            }
        }.getOrNull()
    }

    fun gradToWebJson(g: GradientFill): JSONObject {
        val obj = JSONObject()
        obj.put("type", if (g.type == GradientDirection.RADIAL) "radial" else "linear")
        val angle = when (g.type) {
            GradientDirection.LINEAR_H -> 90.0
            GradientDirection.LINEAR_V -> 180.0
            GradientDirection.LINEAR_DIAG -> 135.0
            GradientDirection.RADIAL -> 0.0
        }
        obj.put("angle", if (g.angle > 0f) g.angle.toDouble() else angle)
        g.startX?.let { obj.put("sx", it.toDouble()) }
        g.startY?.let { obj.put("sy", it.toDouble()) }
        g.endX?.let { obj.put("ex", it.toDouble()) }
        g.endY?.let { obj.put("ey", it.toDouble()) }
        val stops = JSONArray()
        for (st in g.stops) {
            stops.put(JSONObject().apply {
                put("pos", (st.offset.coerceIn(0f, 1f) * 100f).toInt())
                put("color", colorToHex(st.color))
            })
        }
        obj.put("stops", stops)
        return obj
    }

    fun parseWebOrNativeGrad(obj: JSONObject?): GradientFill? {
        if (obj == null) return null
        // Check native format first if stops use "o" & numeric "c"
        val stopsArr = obj.optJSONArray("stops") ?: return null
        val stops = mutableListOf<GradientStop>()
        for (i in 0 until stopsArr.length()) {
            val sj = stopsArr.optJSONObject(i) ?: continue
            val offset = if (sj.has("pos")) {
                (sj.optDouble("pos", 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            } else {
                sj.optDouble("o", 0.0).toFloat().coerceIn(0f, 1f)
            }
            val colorVal = when {
                sj.has("color") && sj.opt("color") is String -> parseHexColor(sj.optString("color"))
                sj.has("color") && sj.opt("color") is Int -> sj.optInt("color")
                sj.has("c") && sj.opt("c") is Int -> sj.optInt("c")
                sj.has("c") && sj.opt("c") is String -> parseHexColor(sj.optString("c"))
                else -> null
            } ?: continue
            stops.add(GradientStop(offset, colorVal))
        }
        if (stops.size < 2) return null

        val typeStr = obj.optString("type", "linear").lowercase(Locale.ROOT)
        val angle = obj.optDouble("angle", 180.0).toFloat()
        val sx = if (obj.has("sx")) obj.optDouble("sx").toFloat() else null
        val sy = if (obj.has("sy")) obj.optDouble("sy").toFloat() else null
        val ex = if (obj.has("ex")) obj.optDouble("ex").toFloat() else null
        val ey = if (obj.has("ey")) obj.optDouble("ey").toFloat() else null
        val dir = when {
            typeStr == "radial" -> GradientDirection.RADIAL
            typeStr.contains("linear_h") -> GradientDirection.LINEAR_H
            typeStr.contains("linear_diag") -> GradientDirection.LINEAR_DIAG
            typeStr.contains("linear_v") -> GradientDirection.LINEAR_V
            else -> {
                val norm = ((angle % 360f) + 360f) % 360f
                when {
                    norm in 65f..115f || norm in 245f..295f -> GradientDirection.LINEAR_H
                    norm in 20f..64f || norm in 116f..160f || norm in 200f..244f || norm in 296f..340f -> GradientDirection.LINEAR_DIAG
                    else -> GradientDirection.LINEAR_V
                }
            }
        }
        return GradientFill(type = dir, angle = angle, stops = stops.sortedBy { it.offset }, startX = sx, startY = sy, endX = ex, endY = ey)
    }

    // ---- Custom Colors & Gradients Persistence & JSON (Combined Max 10 FIFO) ----

    internal sealed class RecentPaletteEntry {
        data class Solid(val color: Int) : RecentPaletteEntry()
        data class Grad(val gradient: GradientFill, val signature: String) : RecentPaletteEntry()
    }

    internal fun loadLegacyColors(prefs: android.content.SharedPreferences): List<Int> {
        val raw = prefs.getString(KEY_CUSTOM_COLORS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                when (val v = arr.opt(i)) {
                    is Int -> v
                    is String -> parseHexColor(v)
                    else -> null
                }
            }.distinct()
        }.getOrDefault(emptyList())
    }

    internal fun loadLegacyGradients(prefs: android.content.SharedPreferences): List<GradientFill> {
        val raw = prefs.getString(KEY_CUSTOM_GRADS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> parseWebOrNativeGrad(arr.optJSONObject(i)) }
        }.getOrDefault(emptyList())
    }

    internal fun loadUnifiedRecentPalette(context: Context): MutableList<RecentPaletteEntry> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rawUnified = prefs.getString(KEY_RECENT_PALETTE, null)
        if (rawUnified != null) {
            val parsed = runCatching {
                val arr = JSONArray(rawUnified)
                val list = ArrayList<RecentPaletteEntry>(MAX_RECENT_PALETTE_ITEMS)
                val seenColors = HashSet<Int>()
                val seenGrads = HashSet<String>()
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    when (obj.optString("k")) {
                        "c" -> {
                            val col = when (val v = obj.opt("c")) {
                                is Int -> v
                                is String -> parseHexColor(v)
                                else -> null
                            }
                            if (col != null && seenColors.add(col)) {
                                list.add(RecentPaletteEntry.Solid(col))
                            }
                        }
                        "g" -> {
                            val grad = parseWebOrNativeGrad(obj.optJSONObject("g"))
                            if (grad != null) {
                                val sig = gradToWebJson(grad).toString()
                                if (seenGrads.add(sig)) {
                                    list.add(RecentPaletteEntry.Grad(grad, sig))
                                }
                            }
                        }
                    }
                    if (list.size >= MAX_RECENT_PALETTE_ITEMS) break
                }
                list
            }.getOrNull()
            if (parsed != null) return parsed
        }

        val legacyColors = loadLegacyColors(prefs)
        val legacyGrads = loadLegacyGradients(prefs)
        val merged = ArrayList<RecentPaletteEntry>(MAX_RECENT_PALETTE_ITEMS)
        var ci = 0
        var gi = 0
        while (merged.size < MAX_RECENT_PALETTE_ITEMS && (ci < legacyColors.size || gi < legacyGrads.size)) {
            if (ci < legacyColors.size) {
                merged.add(RecentPaletteEntry.Solid(legacyColors[ci++]))
            }
            if (merged.size < MAX_RECENT_PALETTE_ITEMS && gi < legacyGrads.size) {
                val g = legacyGrads[gi++]
                merged.add(RecentPaletteEntry.Grad(g, gradToWebJson(g).toString()))
            }
        }
        persistUnifiedRecentPalette(context, merged)
        return merged
    }

    internal fun persistUnifiedRecentPalette(context: Context, items: List<RecentPaletteEntry>) {
        val capped = items.take(MAX_RECENT_PALETTE_ITEMS)
        val unifiedArr = JSONArray()
        val colorsArr = JSONArray()
        val gradsArr = JSONArray()
        for (entry in capped) {
            when (entry) {
                is RecentPaletteEntry.Solid -> {
                    val hex = colorToHex(entry.color)
                    unifiedArr.put(JSONObject().apply {
                        put("k", "c")
                        put("c", hex)
                    })
                    colorsArr.put(hex)
                }
                is RecentPaletteEntry.Grad -> {
                    val gj = gradToWebJson(entry.gradient)
                    unifiedArr.put(JSONObject().apply {
                        put("k", "g")
                        put("g", gj)
                    })
                    gradsArr.put(gj)
                }
            }
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT_PALETTE, unifiedArr.toString())
            .putString(KEY_CUSTOM_COLORS, colorsArr.toString())
            .putString(KEY_CUSTOM_GRADS, gradsArr.toString())
            .apply()
    }

    fun loadCustomColors(context: Context): List<Int> {
        return loadUnifiedRecentPalette(context)
            .mapNotNull { (it as? RecentPaletteEntry.Solid)?.color }
    }

    fun saveCustomColor(context: Context, color: Int) {
        val current = loadUnifiedRecentPalette(context)
        current.removeAll { it is RecentPaletteEntry.Solid && it.color == color }
        current.add(0, RecentPaletteEntry.Solid(color))
        persistUnifiedRecentPalette(context, current)
    }

    fun saveCustomColors(context: Context, colors: List<Int>) {
        if (colors.isEmpty()) return
        val current = loadUnifiedRecentPalette(context)
        for (color in colors.asReversed()) {
            current.removeAll { it is RecentPaletteEntry.Solid && it.color == color }
            current.add(0, RecentPaletteEntry.Solid(color))
        }
        persistUnifiedRecentPalette(context, current)
    }

    // ---- Custom Layout & Artboard Configuration Presets ----

    fun loadCustomLayoutPresets(context: Context): List<com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CUSTOM_LAYOUTS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id").ifBlank { "custom_$i" }
                val title = obj.optString("title").ifBlank { "Custom Layout" }
                val framesArr = obj.optJSONArray("frames") ?: continue
                val frames = ArrayList<com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec>(framesArr.length())
                for (j in 0 until framesArr.length()) {
                    val fo = framesArr.optJSONObject(j) ?: continue
                    val w = fo.optInt("width", 0).coerceIn(64, 8192)
                    val h = fo.optInt("height", 0).coerceIn(64, 8192)
                    val fn = fo.optString("name").ifBlank { "Artboard ${j + 1}" }
                    frames.add(com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec(fn, w, h))
                }
                if (frames.isEmpty()) continue
                val subtitle = obj.optString("subtitle").ifBlank {
                    if (frames.size == 1) {
                        "${frames.first().width} × ${frames.first().height}"
                    } else {
                        "${frames.size} artboards • " + frames.take(2).joinToString(" + ") { "${it.width}×${it.height}" }
                    }
                }
                out.add(
                    com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset(
                        id = id,
                        category = com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutCategory.CUSTOM,
                        title = title,
                        subtitle = subtitle,
                        frames = frames
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    fun saveCustomLayoutPreset(
        context: Context,
        title: String,
        frames: List<com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec>
    ): com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset {
        val cleanFrames = frames.mapIndexed { idx, f ->
            com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec(
                name = f.name.ifBlank { "Artboard ${idx + 1}" },
                width = f.width.coerceIn(64, 8192),
                height = f.height.coerceIn(64, 8192)
            )
        }
        val cleanTitle = title.trim().ifBlank {
            if (cleanFrames.size == 1) {
                "Custom ${cleanFrames.first().width}×${cleanFrames.first().height}"
            } else {
                "Custom ${cleanFrames.size}-Board Layout"
            }
        }
        val subtitle = if (cleanFrames.size == 1) {
            "${cleanFrames.first().width} × ${cleanFrames.first().height}"
        } else {
            "${cleanFrames.size} artboards • " + cleanFrames.take(2).joinToString(" + ") { "${it.width}×${it.height}" }
        }
        val created = com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset(
            id = "custom_layout_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            category = com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutCategory.CUSTOM,
            title = cleanTitle,
            subtitle = subtitle,
            frames = cleanFrames
        )
        val existing = loadCustomLayoutPresets(context).toMutableList()
        existing.add(0, created)
        persistCustomLayoutPresets(context, existing.take(30))
        return created
    }

    fun deleteCustomLayoutPreset(context: Context, id: String) {
        val updated = loadCustomLayoutPresets(context).filterNot { it.id == id }
        persistCustomLayoutPresets(context, updated)
    }

    internal fun persistCustomLayoutPresets(
        context: Context,
        list: List<com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset>
    ) {
        val arr = JSONArray()
        for (preset in list) {
            val framesArr = JSONArray()
            for (f in preset.frames) {
                framesArr.put(JSONObject().apply {
                    put("name", f.name)
                    put("width", f.width)
                    put("height", f.height)
                })
            }
            arr.put(JSONObject().apply {
                put("id", preset.id)
                put("title", preset.title)
                put("subtitle", preset.subtitle)
                put("frames", framesArr)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_CUSTOM_LAYOUTS, arr.toString()).apply()
    }

    fun loadCustomGradients(context: Context): List<GradientFill> {
        return loadUnifiedRecentPalette(context)
            .mapNotNull { (it as? RecentPaletteEntry.Grad)?.gradient }
    }

    fun saveCustomGradient(context: Context, gradient: GradientFill) {
        val current = loadUnifiedRecentPalette(context)
        val key = gradToWebJson(gradient).toString()
        current.removeAll { it is RecentPaletteEntry.Grad && it.signature == key }
        current.add(0, RecentPaletteEntry.Grad(gradient, key))
        persistUnifiedRecentPalette(context, current)
    }

    fun saveCustomGradients(context: Context, gradients: List<GradientFill>) {
        if (gradients.isEmpty()) return
        val current = loadUnifiedRecentPalette(context)
        for (gradient in gradients.asReversed()) {
            val key = gradToWebJson(gradient).toString()
            current.removeAll { it is RecentPaletteEntry.Grad && it.signature == key }
            current.add(0, RecentPaletteEntry.Grad(gradient, key))
        }
        persistUnifiedRecentPalette(context, current)
    }

    fun exportColorsOnlyJson(
        context: Context,
        activeFillColor: Int? = null
    ): String {
        val colorsOut = loadCustomColors(context).toMutableList()
        if (activeFillColor != null) {
            colorsOut.remove(activeFillColor)
            colorsOut.add(0, activeFillColor)
        }
        if (colorsOut.isEmpty()) {
            colorsOut.addAll(AppDefaults.defaultColors.take(8))
        }
        val root = JSONObject().apply {
            put("app", "tz_photo_edit")
            put("type", "colors")
            put("version", 1)
            put("colors", JSONArray().apply { colorsOut.forEach { put(colorToHex(it)) } })
        }
        return root.toString(2)
    }

    fun exportGradientsOnlyJson(
        context: Context,
        activeGradient: GradientFill? = null
    ): String {
        val gradsOut = loadCustomGradients(context).toMutableList()
        if (activeGradient != null) {
            val gStr = gradToWebJson(activeGradient).toString()
            gradsOut.removeAll { gradToWebJson(it).toString() == gStr }
            gradsOut.add(0, activeGradient)
        }
        if (gradsOut.isEmpty()) {
            gradsOut.addAll(AppDefaults.defaultGradients.take(6))
        }
        val root = JSONObject().apply {
            put("app", "tz_photo_edit")
            put("type", "gradients")
            put("version", 1)
            put("gradients", JSONArray().apply { gradsOut.forEach { put(gradToWebJson(it)) } })
        }
        return root.toString(2)
    }

    fun exportSingleColorJson(color: Int): String {
        val root = JSONObject().apply {
            put("app", "tz_photo_edit")
            put("type", "colors")
            put("version", 1)
            put("colors", JSONArray().apply { put(colorToHex(color)) })
        }
        return root.toString(2)
    }

    fun exportSingleGradientJson(gradient: GradientFill): String {
        val root = JSONObject().apply {
            put("app", "tz_photo_edit")
            put("type", "gradients")
            put("version", 1)
            put("gradients", JSONArray().apply { put(gradToWebJson(gradient)) })
        }
        return root.toString(2)
    }

    fun exportColorsAndGradientsJson(
        context: Context,
        activeFillColor: Int?,
        activeGradient: GradientFill?
    ): String {
        val colorsOut = loadCustomColors(context).toMutableList()
        if (activeFillColor != null && !colorsOut.contains(activeFillColor)) {
            colorsOut.add(activeFillColor)
        }
        val gradsOut = loadCustomGradients(context).toMutableList()
        if (activeGradient != null) {
            val gStr = gradToWebJson(activeGradient).toString()
            if (gradsOut.none { gradToWebJson(it).toString() == gStr }) {
                gradsOut.add(activeGradient)
            }
        }
        if (gradsOut.isEmpty() && colorsOut.isEmpty()) {
            gradsOut.addAll(AppDefaults.defaultGradients.take(4))
        }

        val root = JSONObject().apply {
            put("app", "tz_photo_edit")
            put("type", "gradients")
            put("version", 1)
            put("colors", JSONArray().apply { colorsOut.forEach { put(colorToHex(it)) } })
            put("gradients", JSONArray().apply { gradsOut.forEach { put(gradToWebJson(it)) } })
        }
        return root.toString(2)
    }

    data class ImportedPalette(val colors: List<Int>, val gradients: List<GradientFill>)

    fun importColorsAndGradientsJson(context: Context, rawJson: String): ImportedPalette {
        val trimmed = rawJson.trim()
        val importedColors = mutableListOf<Int>()
        val importedGrads = mutableListOf<GradientFill>()

        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                when (val item = arr.opt(i)) {
                    is String -> parseHexColor(item)?.let { importedColors.add(it) }
                    is Int -> importedColors.add(item)
                    is JSONObject -> {
                        if (item.has("color") && !item.has("stops") && !item.has("g")) {
                            parseHexColor(item.optString("color"))?.let { importedColors.add(it) }
                        } else {
                            val candidate = if (item.has("g") && !item.has("stops")) item.optJSONObject("g") else item
                            parseWebOrNativeGrad(candidate)?.let { importedGrads.add(it) }
                        }
                    }
                }
            }
        } else {
            val obj = JSONObject(trimmed)
            obj.optJSONArray("colors")?.let { cArr ->
                for (i in 0 until cArr.length()) {
                    when (val item = cArr.opt(i)) {
                        is String -> parseHexColor(item)?.let { importedColors.add(it) }
                        is Int -> importedColors.add(item)
                    }
                }
            }
            if (importedColors.isEmpty() && obj.has("color") && !obj.has("stops")) {
                parseHexColor(obj.optString("color"))?.let { importedColors.add(it) }
            }
            val gArr = obj.optJSONArray("gradients")
            if (gArr != null) {
                for (i in 0 until gArr.length()) {
                    val item = gArr.optJSONObject(i) ?: continue
                    val candidate = if (item.has("g") && !item.has("stops")) item.optJSONObject("g") else item
                    parseWebOrNativeGrad(candidate)?.let { importedGrads.add(it) }
                }
            } else if (obj.has("g")) {
                parseWebOrNativeGrad(obj.optJSONObject("g"))?.let { importedGrads.add(it) }
            } else if (obj.has("stops")) {
                parseWebOrNativeGrad(obj)?.let { importedGrads.add(it) }
            }
        }

        val distinctColors = importedColors.distinct()
        distinctColors.reversed().forEach { saveCustomColor(context, it) }
        importedGrads.reversed().forEach { saveCustomGradient(context, it) }
        return ImportedPalette(distinctColors, importedGrads)
    }

    // ---- Saved Text Styles ("My Styles") Persistence & JSON ----

    fun loadMyStyles(context: Context): List<SavedTextStyle> = loadMyStylesImpl(context)
    fun saveMyStyles(context: Context, styles: List<SavedTextStyle>) = saveMyStylesImpl(context, styles)
    fun appendMyStyle(context: Context, style: SavedTextStyle): List<SavedTextStyle> = appendMyStyleImpl(context, style)
    fun exportSingleStyleJson(style: SavedTextStyle): String = exportSingleStyleJsonImpl(style)
    fun exportStylesJson(styles: List<SavedTextStyle>): String = exportStylesJsonImpl(styles)
    fun importStylesJson(rawJson: String): List<SavedTextStyle> = importStylesJsonImpl(rawJson)
    internal fun styleToJson(s: SavedTextStyle): JSONObject = styleToJsonImpl(s)
    internal fun parseStyleJson(obj: JSONObject?, fallbackId: String): SavedTextStyle? = parseStyleJsonImpl(obj, fallbackId)
    internal fun mapFontToShort(fontKey: String): String = mapFontToShortImpl(fontKey)
    internal fun mapShortToFont(raw: String): String = mapShortToFontImpl(raw)
    fun loadSavedBgPresets(context: Context): List<SavedBackgroundPreset> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SAVED_BG_PRESETS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id").ifBlank { "bg_$i" }
                val name = obj.optString("name", "Preset")
                val type = runCatching { BackgroundType.valueOf(obj.optString("type", "COLOR")) }
                    .getOrDefault(BackgroundType.COLOR)
                val color = obj.optInt("color", Color.WHITE)
                val gradient = parseWebOrNativeGrad(obj.optJSONObject("gradient")) ?: GradientFill()
                val imageUri = obj.optString("imageUri").ifBlank { null }
                if (type == BackgroundType.IMAGE && imageUri != null && imageUri.startsWith("/") && !File(imageUri).exists()) {
                    null
                } else {
                    SavedBackgroundPreset(
                        id = id,
                        name = name,
                        type = type,
                        color = color,
                        gradient = gradient,
                        imageUri = imageUri,
                        isCustom = true
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun saveBgPreset(context: Context, preset: SavedBackgroundPreset): List<SavedBackgroundPreset> {
        val current = loadSavedBgPresets(context).filterNot { it.id == preset.id }.toMutableList()
        current.add(0, preset.copy(isCustom = true))
        persistBgPresets(context, current)
        return current
    }

    fun deleteBgPreset(context: Context, id: String): List<SavedBackgroundPreset> {
        val current = loadSavedBgPresets(context)
        val removed = current.firstOrNull { it.id == id }
        val updated = current.filterNot { it.id == id }
        if (removed?.imageUri?.startsWith("/") == true) {
            val f = File(removed.imageUri)
            if (f.parentFile?.name == "bg_presets" && f.exists()) {
                runCatching { f.delete() }
            }
        }
        persistBgPresets(context, updated)
        return updated
    }

    internal fun persistBgPresets(context: Context, list: List<SavedBackgroundPreset>) {
        val arr = JSONArray()
        for (p in list) {
            arr.put(JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("type", p.type.name)
                put("color", p.color)
                put("gradient", gradToWebJson(p.gradient))
                put("imageUri", p.imageUri ?: "")
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_SAVED_BG_PRESETS, arr.toString()).apply()
    }
}
