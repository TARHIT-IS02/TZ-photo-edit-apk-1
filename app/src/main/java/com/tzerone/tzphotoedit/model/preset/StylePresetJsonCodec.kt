package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal fun JsonPresetCodec.loadMyStylesImpl(context: Context): List<SavedTextStyle> {
    val file = File(context.filesDir, FILE_MY_STYLES)
    if (!file.exists()) return emptyList()
    return runCatching {
        val arr = JSONObject(file.readText()).optJSONArray("styles") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i -> parseStyleJson(arr.optJSONObject(i), "sty_$i") }
    }.getOrDefault(emptyList())
}

internal fun JsonPresetCodec.saveMyStylesImpl(context: Context, styles: List<SavedTextStyle>) {
    val root = JSONObject().apply {
        put("app", "pixellab")
        put("type", "text-styles")
        put("version", 1)
        put("styles", JSONArray().apply { styles.forEach { put(styleToJson(it)) } })
    }
    File(context.filesDir, FILE_MY_STYLES).writeText(root.toString(2))
    com.tzerone.tzphotoedit.ui.dialogs.StylesBrowserDialog.invalidateMyStylesCache()
}

internal fun JsonPresetCodec.appendMyStyleImpl(context: Context, style: SavedTextStyle): List<SavedTextStyle> {
    val updated = loadMyStyles(context) + style
    saveMyStyles(context, updated)
    return updated
}

internal fun JsonPresetCodec.exportSingleStyleJsonImpl(style: SavedTextStyle): String {
    return exportStylesJson(listOf(style))
}

internal fun JsonPresetCodec.exportStylesJsonImpl(styles: List<SavedTextStyle>): String {
    val root = JSONObject().apply {
        put("app", "pixellab")
        put("type", "text-styles")
        put("version", 1)
        put("styles", JSONArray().apply { styles.forEach { put(styleToJson(it)) } })
    }
    return root.toString(2)
}

internal fun JsonPresetCodec.importStylesJsonImpl(rawJson: String): List<SavedTextStyle> {
    val trimmed = rawJson.trim()
    val out = mutableListOf<SavedTextStyle>()
    val baseId = System.currentTimeMillis()
    if (trimmed.startsWith("[")) {
        val arr = JSONArray(trimmed)
        for (i in 0 until arr.length()) {
            parseStyleJson(arr.optJSONObject(i), "imp_${baseId}_$i")?.let { out.add(it) }
        }
    } else {
        val obj = JSONObject(trimmed)
        val arr = obj.optJSONArray("styles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                parseStyleJson(arr.optJSONObject(i), "imp_${baseId}_$i")?.let { out.add(it) }
            }
        } else {
            parseStyleJson(obj, "imp_${baseId}_0")?.let { out.add(it) }
        }
    }
    return out
}

internal fun JsonPresetCodec.styleToJsonImpl(s: SavedTextStyle): JSONObject {
    val obj = JSONObject()
    obj.put("id", s.id)
    // Reference HTML compatible fields
    obj.put("font", mapFontToShort(s.fontName))
    obj.put("fontKey", s.fontName)
    obj.put("bold", if (s.bold) 1 else 0)
    obj.put("italic", if (s.italic) 1 else 0)
    obj.put("underline", if (s.underline) 1 else 0)
    obj.put("strike", if (s.strikethrough) 1 else 0)
    obj.put("ls", (s.letterSpacing * 100f).toDouble())

    val fillJson = JSONObject()
    if (s.fillType == FillType.GRADIENT) {
        fillJson.put("kind", "gradient")
        fillJson.put("g", gradToWebJson(s.gradient))
    } else {
        fillJson.put("kind", "color")
        fillJson.put("color", colorToHex(s.color))
    }
    obj.put("fill", fillJson)

    if (s.stroke.enabled) {
        obj.put("ol", JSONObject().apply {
            put("w", (s.stroke.width / 100f).coerceIn(0.01f, 0.35f).toDouble())
            put("widthPx", s.stroke.width.toDouble())
            put("color", colorToHex(s.stroke.color))
        })
    }
    if (s.shadow.enabled) {
        obj.put("sh", JSONObject().apply {
            put("on", 1)
            put("em", 1)
            put("dx", (s.shadow.offsetX / 100f).toDouble())
            put("dy", (s.shadow.offsetY / 100f).toDouble())
            put("b", (s.shadow.blur / 100f).toDouble())
            put("blurPx", s.shadow.blur.toDouble())
            put("dxPx", s.shadow.offsetX.toDouble())
            put("dyPx", s.shadow.offsetY.toDouble())
            put("a", (Color.alpha(s.shadow.color) / 255f).toDouble())
            put("op", s.shadow.opacity)
            put("color", colorToHex(Color.rgb(Color.red(s.shadow.color), Color.green(s.shadow.color), Color.blue(s.shadow.color))))
            put("glow", s.shadow.outerGlow)
            put("isGrad", s.shadow.isGradient)
            put("spread", s.shadow.spread)
            if (s.shadow.isGradient) {
                put("grad", gradToWebJson(s.shadow.gradient))
            }
        })
    }
    if (s.background.enabled) {
        obj.put("bx", JSONObject().apply {
            put("fillType", s.background.fillType.name)
            put("color", colorToHex(s.background.color))
            if (s.background.fillType == FillType.GRADIENT) {
                put("grad", gradToWebJson(s.background.gradient))
            }
            put("pad", 0.1)
            put("padL", s.background.padLeft.toDouble())
            put("padR", s.background.padRight.toDouble())
            put("padT", s.background.padTop.toDouble())
            put("padB", s.background.padBottom.toDouble())
            put("radius", s.background.radius.toDouble())
            put("size", s.background.size)
        })
    }
    // Extended native PixelLab properties
    obj.put("plab", JSONObject().apply {
        put("colEn", s.colorEnabled)
        put("ishEn", s.innerShadow.enabled)
        put("ishCol", s.innerShadow.color)
        put("ishBlur", s.innerShadow.blur.toDouble())
        put("ishDx", s.innerShadow.offsetX.toDouble())
        put("ishDy", s.innerShadow.offsetY.toDouble())
        put("ishGlow", s.innerShadow.outerGlow)
        put("ishOp", s.innerShadow.opacity)
        put("ishIsGrad", s.innerShadow.isGradient)
        if (s.innerShadow.isGradient) {
            put("ishGrad", gradToWebJson(s.innerShadow.gradient))
        }
        put("ishSpread", s.innerShadow.spread)
        put("emEn", s.emboss.enabled)
        put("emAng", s.emboss.lightAngle)
        put("emInt", s.emboss.intensity)
        put("emAmb", s.emboss.ambient)
        put("emHard", s.emboss.hardness)
        put("emBev", s.emboss.bevel)
        put("emSim", s.emboss.simulateLighting)
        put("tdEn", s.threeD.enabled)
        put("tdView", s.threeD.viewMode.name)
        put("tdDepth", s.threeD.depth)
        put("tdDark", s.threeD.darken)
        put("tdAng", s.threeD.angle)
        put("tdAuto", s.threeD.colorAuto)
        put("tdCol", s.threeD.color)
        put("tdSim", s.threeD.simulateLighting)
        put("tdLAng", s.threeD.lightAngle)
        put("tdLInt", s.threeD.lightIntensity)
        put("tdSh", threeDShadowToJson(s.threeDShadow))
        put("rfEn", s.reflection.enabled)
        put("rfOff", s.reflection.offset.toDouble())
        put("rfOp", s.reflection.opacity)
        put("rfStr", s.reflection.stretch)
        put("rfGrad", s.reflection.gradient)
        put("rfRev", s.reflection.gradientReverse)
        if (s.blendMode != LayerBlendMode.NORMAL) put("blend", s.blendMode.name)
        if (s.shining.enabled) put("shin", shiningToJson(s.shining))
        if (s.glow.enabled) put("glow", glowToJson(s.glow))
        if (s.relight.enabled) put("rlgt", relightToJson(s.relight))
        if (s.rimLight.enabled) put("rimL", rimLightToJson(s.rimLight))
        if (s.colorGrading.enabled) put("cg", colorGradingToJson(s.colorGrading))
    })
    return obj
}

internal fun JsonPresetCodec.parseStyleJsonImpl(obj: JSONObject?, fallbackId: String): SavedTextStyle? {
    if (obj == null) return null
    val fillObj = obj.optJSONObject("fill") ?: return null
    val fillKind = fillObj.optString("kind", "color")
    val fillType: FillType
    val color: Int
    val gradient: GradientFill
    if (fillKind == "gradient") {
        val g = parseWebOrNativeGrad(fillObj.optJSONObject("g")) ?: GradientFill()
        fillType = FillType.GRADIENT
        gradient = g
        color = g.stops.firstOrNull()?.color ?: Color.WHITE
    } else {
        fillType = FillType.COLOR
        color = parseHexColor(fillObj.optString("color")) ?: fillObj.optInt("color", Color.WHITE)
        gradient = GradientFill()
    }

    val fontRaw = obj.optString("fontKey").ifBlank { obj.optString("font", "Sans") }
    val fontName = mapShortToFont(fontRaw)
    val bold = obj.optInt("bold", 0) != 0 || obj.optBoolean("bold", false)
    val italic = obj.optInt("italic", 0) != 0 || obj.optBoolean("italic", false)
    val underline = obj.optInt("underline", 0) != 0 || obj.optBoolean("underline", false)
    val strike = obj.optInt("strike", 0) != 0 || obj.optBoolean("strike", false)
    val lsRaw = obj.optDouble("ls", 0.0).toFloat()
    val letterSpacing = if (kotlin.math.abs(lsRaw) > 2f) (lsRaw / 100f).coerceIn(-0.5f, 2.0f) else lsRaw

    val ol = obj.optJSONObject("ol")
    val stroke = if (ol != null) {
        val wPx = if (ol.has("widthPx")) ol.optDouble("widthPx", 4.0).toFloat()
        else (ol.optDouble("w", 0.04) * 100.0).toFloat().coerceIn(1f, 150f)
        val sCol = parseHexColor(ol.optString("color")) ?: Color.BLACK
        StrokeConfig(enabled = wPx > 0f, color = sCol, width = wPx)
    } else StrokeConfig()

    val sh = obj.optJSONObject("sh")
    val shadow = if (sh != null && (sh.optInt("on", 0) != 0 || sh.optBoolean("on", false))) {
        val baseCol = parseHexColor(sh.optString("color")) ?: Color.BLACK
        val aFrac = sh.optDouble("a", 0.55).toFloat().coerceIn(0f, 1f)
        val sCol = Color.argb((aFrac * 255).toInt(), Color.red(baseCol), Color.green(baseCol), Color.blue(baseCol))
        val em = sh.optInt("em", 0) != 0
        val blur = if (sh.has("blurPx")) sh.optDouble("blurPx", 8.0).toFloat()
        else if (em) (sh.optDouble("b", 0.06) * 100.0).toFloat().coerceIn(1f, 120f)
        else sh.optDouble("b", 8.0).toFloat().coerceIn(1f, 120f)
        val dx = if (sh.has("dxPx")) sh.optDouble("dxPx", 0.0).toFloat()
        else if (em) (sh.optDouble("dx", 0.0) * 100.0).toFloat() else 0f
        val dy = if (sh.has("dyPx")) sh.optDouble("dyPx", 4.0).toFloat()
        else if (em) (sh.optDouble("dy", 0.04) * 100.0).toFloat() else (blur / 3f)
        val shGrad = parseWebOrNativeGrad(sh.optJSONObject("grad")) ?: ShadowConfig().gradient
        ShadowConfig(
            enabled = true,
            color = sCol,
            blur = blur,
            offsetX = dx,
            offsetY = dy,
            outerGlow = sh.optBoolean("glow", false),
            opacity = sh.optInt("op", 100).coerceIn(0, 100),
            isGradient = sh.optBoolean("isGrad", false),
            gradient = shGrad,
            spread = sh.optInt("spread", 0).coerceIn(0, 100)
        )
    } else ShadowConfig(enabled = false)

    val bx = obj.optJSONObject("bx")
    val background = if (bx != null) {
        val bgFillType = runCatching { FillType.valueOf(bx.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR)
        val bgCol = parseHexColor(bx.optString("color")) ?: Color.parseColor("#222222")
        val bgGrad = parseWebOrNativeGrad(bx.optJSONObject("grad")) ?: GradientFill()
        val padL = bx.optDouble("padL", 18.0).toFloat()
        val padR = bx.optDouble("padR", 18.0).toFloat()
        val padT = bx.optDouble("padT", 12.0).toFloat()
        val padB = bx.optDouble("padB", 12.0).toFloat()
        val rad = bx.optDouble("radius", 10.0).toFloat()
        val bgSize = bx.optInt("size", 100).coerceIn(0, 500)
        TextBackgroundConfig(enabled = true, fillType = bgFillType, color = bgCol, gradient = bgGrad, padLeft = padL, padRight = padR, padTop = padT, padBottom = padB, radius = rad, size = bgSize)
    } else TextBackgroundConfig()

    val plab = obj.optJSONObject("plab")
    val innerShadow = if (plab != null) {
        ShadowConfig(
            enabled = plab.optBoolean("ishEn", false),
            color = plab.optInt("ishCol", Color.BLACK),
            blur = plab.optDouble("ishBlur", 8.0).toFloat(),
            offsetX = plab.optDouble("ishDx", 3.0).toFloat(),
            offsetY = plab.optDouble("ishDy", 3.0).toFloat(),
            outerGlow = plab.optBoolean("ishGlow", false),
            opacity = plab.optInt("ishOp", 100).coerceIn(0, 100),
            isGradient = plab.optBoolean("ishIsGrad", false),
            gradient = parseWebOrNativeGrad(plab.optJSONObject("ishGrad")) ?: ShadowConfig().gradient,
            spread = plab.optInt("ishSpread", 0).coerceIn(0, 100)
        )
    } else ShadowConfig(enabled = false)

    val emboss = if (plab != null) {
        EmbossConfig(
            enabled = plab.optBoolean("emEn", false),
            lightAngle = plab.optInt("emAng", 45),
            intensity = plab.optInt("emInt", 55),
            ambient = plab.optInt("emAmb", 40),
            hardness = plab.optInt("emHard", 55),
            bevel = plab.optInt("emBev", 22),
            simulateLighting = plab.optBoolean("emSim", true)
        )
    } else EmbossConfig()

    val threeD = if (plab != null) {
        ThreeDConfig(
            enabled = plab.optBoolean("tdEn", false),
            viewMode = runCatching { ThreeDViewMode.valueOf(plab.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
            depth = plab.optInt("tdDepth", 14),
            darken = plab.optInt("tdDark", 45),
            angle = plab.optInt("tdAng", 135),
            colorAuto = plab.optBoolean("tdAuto", true),
            color = plab.optInt("tdCol", Color.DKGRAY),
            simulateLighting = plab.optBoolean("tdSim", false),
            lightAngle = plab.optInt("tdLAng", 45),
            lightIntensity = plab.optInt("tdLInt", 60)
        )
    } else ThreeDConfig()

    val threeDShadow = if (plab != null) {
        jsonToThreeDShadow(plab.optJSONObject("tdSh"))
    } else ThreeDShadowConfig()

    val reflection = if (plab != null) {
        ReflectionConfig(
            enabled = plab.optBoolean("rfEn", false),
            offset = plab.optDouble("rfOff", 0.0).toFloat(),
            opacity = plab.optInt("rfOp", 55).coerceIn(0, 100),
            stretch = plab.optInt("rfStr", 100).coerceIn(10, 300),
            gradient = plab.optInt("rfGrad", 75).coerceIn(0, 100),
            gradientReverse = plab.optBoolean("rfRev", false)
        )
    } else ReflectionConfig()

    return SavedTextStyle(
        id = obj.optString("id").ifBlank { fallbackId },
        fontName = fontName,
        bold = bold,
        italic = italic,
        underline = underline,
        strikethrough = strike,
        letterSpacing = letterSpacing,
        fillType = fillType,
        colorEnabled = plab?.optBoolean("colEn", true) ?: true,
        color = color,
        gradient = gradient,
        stroke = stroke,
        shadow = shadow,
        innerShadow = innerShadow,
        emboss = emboss,
        background = background,
        threeD = threeD,
        threeDShadow = threeDShadow,
        reflection = reflection,
        blendMode = if (plab != null) runCatching {
            LayerBlendMode.valueOf(plab.optString("blend", LayerBlendMode.NORMAL.name))
        }.getOrDefault(LayerBlendMode.NORMAL) else LayerBlendMode.NORMAL,
        shining = jsonToShining(plab?.optJSONObject("shin")),
        glow = jsonToGlow(plab?.optJSONObject("glow")),
        relight = jsonToRelight(plab?.optJSONObject("rlgt")),
        rimLight = jsonToRimLight(plab?.optJSONObject("rimL")),
        colorGrading = jsonToColorGrading(plab?.optJSONObject("cg"))
    )
}

internal fun JsonPresetCodec.mapFontToShortImpl(fontKey: String): String {
    val lower = fontKey.lowercase(Locale.ROOT)
    return when {
        lower.contains("serif") && !lower.contains("sans") -> "Serif"
        lower.contains("mono") -> "Mono"
        lower.contains("cursive") || lower.contains("script") -> "Script"
        lower.contains("condensed") || lower.contains("impact") || lower.contains("black") -> "Impact"
        else -> "Sans"
    }
}

internal fun JsonPresetCodec.mapShortToFontImpl(raw: String): String {
    return when (raw) {
        "Sans" -> "Sans Bold"
        "Serif" -> "Serif Bold"
        "Mono" -> "Monospace"
        "Impact", "Black" -> "Sans Condensed"
        "Script" -> "Cursive / Script"
        "Rounded" -> "Casual"
        "Slab" -> "Serif Bold"
        else -> raw
    }
}

// ---- Custom Background Presets Persistence ----

