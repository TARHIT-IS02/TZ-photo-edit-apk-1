package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

internal fun pointsToJson(pts: List<DrawPoint>): JSONArray {
    val arr = JSONArray()
    for (pt in pts) {
        arr.put(JSONObject().apply {
            put("x", pt.x.toDouble())
            put("y", pt.y.toDouble())
        })
    }
    return arr
}

internal fun jsonToPoints(arr: JSONArray?): List<DrawPoint> {
    if (arr == null) return emptyList()
    val out = mutableListOf<DrawPoint>()
    for (i in 0 until arr.length()) {
        val p = arr.getJSONObject(i)
        out.add(DrawPoint(p.optDouble("x", 0.0).toFloat(), p.optDouble("y", 0.0).toFloat()))
    }
    return out
}

internal fun strokesToJson(strokes: List<DrawingStroke>): JSONArray {
    val strokesArr = JSONArray()
    for (st in strokes) {
        val sj = JSONObject()
        sj.put("col", st.color)
        sj.put("w", st.width.toDouble())
        sj.put("bl", st.blur.toDouble())
        sj.put("da", st.dashed)
        sj.put("ne", st.neon)
        sj.put("fi", st.fill)
        sj.put("er", st.eraser)
        sj.put("pr", st.presetId)
        sj.put("hd", st.hardness)
        sj.put("op", st.opacity)
        sj.put("fl", st.flow)
        sj.put("sd", st.seed)
        sj.put("pts", pointsToJson(st.points))
        strokesArr.put(sj)
    }
    return strokesArr
}

internal fun jsonToStrokes(strokesArr: JSONArray?): List<DrawingStroke> {
    if (strokesArr == null) return emptyList()
    val strokes = mutableListOf<DrawingStroke>()
    for (sIdx in 0 until strokesArr.length()) {
        val sj = strokesArr.getJSONObject(sIdx)
        strokes.add(
            DrawingStroke(
                points = jsonToPoints(sj.optJSONArray("pts")),
                color = sj.optInt("col", Color.BLACK),
                width = sj.optDouble("w", 12.0).toFloat(),
                blur = sj.optDouble("bl", 0.0).toFloat(),
                dashed = sj.optBoolean("da", false),
                neon = sj.optBoolean("ne", false),
                fill = sj.optBoolean("fi", false),
                eraser = sj.optBoolean("er", false),
                presetId = sj.optString("pr", "legacy").ifEmpty { "legacy" },
                hardness = sj.optInt("hd", 100),
                opacity = sj.optInt("op", 100),
                flow = sj.optInt("fl", 100),
                seed = sj.optInt("sd", 1)
            )
        )
    }
    return strokes
}

internal fun defaultPerspective(): List<DrawPoint> = listOf(
    DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
)

internal fun floatsToJson(vals: List<Float>): JSONArray = JSONArray().apply {
    for (v in vals) put(v.toDouble())
}

internal fun jsonToFloats(arr: JSONArray?, expectedSize: Int): List<Float>? {
    if (arr == null || arr.length() < expectedSize) return null
    return List(expectedSize) { i -> arr.optDouble(i, 0.0).toFloat() }
}

internal fun boolsToJson(vals: List<Boolean>): JSONArray = JSONArray().apply {
    for (v in vals) put(v)
}

internal fun jsonToBools(arr: JSONArray?, expectedSize: Int): List<Boolean> {
    if (arr == null || arr.length() < expectedSize) return List(expectedSize) { true }
    return List(expectedSize) { i -> arr.optBoolean(i, true) }
}

internal fun intsToJson(vals: List<Int>): JSONArray = JSONArray().apply {
    for (v in vals) put(v)
}

internal fun jsonToInts(arr: JSONArray?): List<Int> {
    if (arr == null || arr.length() == 0) return emptyList()
    return List(arr.length()) { i -> arr.optInt(i, Color.WHITE) }
}

internal fun gradToJson(g: GradientFill): JSONObject {
    val j = JSONObject()
    j.put("type", g.type.name)
    j.put("angle", g.angle.toDouble())
    g.startX?.let { j.put("sx", it.toDouble()) }
    g.startY?.let { j.put("sy", it.toDouble()) }
    g.endX?.let { j.put("ex", it.toDouble()) }
    g.endY?.let { j.put("ey", it.toDouble()) }
    val s = JSONArray()
    for (st in g.stops) {
        s.put(JSONObject().apply {
            put("o", st.offset.toDouble())
            put("c", st.color)
        })
    }
    j.put("stops", s)
    return j
}

internal fun jsonToGrad(j: JSONObject?): GradientFill {
    if (j == null) return GradientFill()
    val t = runCatching { GradientDirection.valueOf(j.optString("type", "LINEAR_V")) }.getOrDefault(GradientDirection.LINEAR_V)
    val ang = j.optDouble("angle", 180.0).toFloat()
    val sx = if (j.has("sx")) j.optDouble("sx").toFloat() else null
    val sy = if (j.has("sy")) j.optDouble("sy").toFloat() else null
    val ex = if (j.has("ex")) j.optDouble("ex").toFloat() else null
    val ey = if (j.has("ey")) j.optDouble("ey").toFloat() else null
    val stopsArr = j.optJSONArray("stops")
    val stops = mutableListOf<GradientStop>()
    if (stopsArr != null) {
        for (i in 0 until stopsArr.length()) {
            val sj = stopsArr.getJSONObject(i)
            stops.add(GradientStop(sj.optDouble("o", 0.0).toFloat(), sj.optInt("c", Color.BLACK)))
        }
    }
    return GradientFill(t, ang, if (stops.size >= 2) stops else GradientFill().stops, sx, sy, ex, ey)
}

internal fun blurToJson(b: BlurConfig): JSONObject = JSONObject().apply {
    put("en", b.enabled)
    put("mode", b.mode.name)
    put("rad", b.radius)
    put("int", b.intensity)
    put("cx", b.centerX.toDouble())
    put("cy", b.centerY.toDouble())
}

internal fun jsonToBlur(j: JSONObject?): BlurConfig {
    if (j == null) return BlurConfig()
    val mode = runCatching { BlurMode.valueOf(j.optString("mode", BlurMode.NORMAL.name)) }.getOrDefault(BlurMode.NORMAL)
    return BlurConfig(
        enabled = j.optBoolean("en", false),
        mode = mode,
        radius = j.optInt("rad", 12).coerceIn(0, 120),
        intensity = j.optInt("int", 100).coerceIn(10, 100),
        centerX = j.optDouble("cx", 0.5).toFloat().coerceIn(0.05f, 0.95f),
        centerY = j.optDouble("cy", 0.5).toFloat().coerceIn(0.05f, 0.95f)
    )
}

internal fun threeDShadowToJson(s: ThreeDShadowConfig): JSONObject = JSONObject().apply {
    put("en", s.enabled)
    put("op", s.opacity)
    put("exp", s.expand)
    put("bl", s.blur.toDouble())
    put("hard", s.hardness)
    put("dx", s.offsetX.toDouble())
    put("dy", s.offsetY.toDouble())
    put("isGrad", s.isGradient)
    put("col", s.color)
    put("grad", gradToJson(s.gradient))
    put("preset", s.preset.name)
    put("str", s.stretch)
    put("cAuto", s.colorAuto)
    put("fScale", s.floorScale)
    put("fRot", s.floorRotation.toDouble())
    put("shAng", s.shadowAngle.toDouble())
}

internal fun jsonToThreeDShadow(j: JSONObject?): ThreeDShadowConfig {
    if (j == null) return ThreeDShadowConfig()
    val defGrad = ThreeDShadowConfig().gradient
    val rawPreset = j.optString("preset", ThreeDShadowPreset.ATTACHED.name)
    val preset = if (rawPreset == "FLOATING") {
        ThreeDShadowPreset.ATTACHED
    } else {
        runCatching { ThreeDShadowPreset.valueOf(rawPreset) }.getOrDefault(ThreeDShadowPreset.ATTACHED)
    }
    val hasExplicitColor = j.has("col") || j.optBoolean("isGrad", false)
    val colorAuto = if (j.has("cAuto")) {
        j.optBoolean("cAuto", !hasExplicitColor)
    } else {
        !hasExplicitColor
    }
    return ThreeDShadowConfig(
        enabled = j.optBoolean("en", false),
        opacity = j.optInt("op", 70).coerceIn(0, 100),
        expand = j.optInt("exp", 25).coerceIn(0, 200),
        blur = j.optDouble("bl", 16.0).toFloat().coerceIn(0f, 100f),
        hardness = j.optInt("hard", 65).coerceIn(0, 100),
        offsetX = j.optDouble("dx", 0.0).toFloat().coerceIn(-500f, 500f),
        offsetY = j.optDouble("dy", 14.0).toFloat().coerceIn(-500f, 500f),
        isGradient = j.optBoolean("isGrad", false),
        color = j.optInt("col", Color.argb(180, 0, 0, 0)),
        gradient = if (j.has("grad")) jsonToGrad(j.optJSONObject("grad")) else defGrad,
        preset = preset,
        stretch = j.optInt("str", 100).coerceIn(15, 350),
        colorAuto = colorAuto,
        floorScale = j.optInt("fScale", 100).coerceIn(15, 350),
        floorRotation = j.optDouble("fRot", 0.0).toFloat().coerceIn(-180f, 180f),
        shadowAngle = j.optDouble("shAng", 236.0).toFloat().coerceIn(0f, 360f)
    )
}

internal fun parseReflectionFromJson(lj: JSONObject): ReflectionConfig = ReflectionConfig(
    enabled = lj.optBoolean("rfEn", false),
    offset = lj.optDouble("rfOff", 0.0).toFloat(),
    opacity = lj.optInt("rfOp", 55).coerceIn(0, 100),
    stretch = lj.optInt("rfStr", 100).coerceIn(10, 300),
    gradient = lj.optInt("rfGrad", 75).coerceIn(0, 100),
    gradientReverse = lj.optBoolean("rfRev", false)
)

internal fun shiningToJson(s: ShiningConfig): JSONObject = JSONObject().apply {
    put("en", s.enabled)
    put("st", s.style.name)
    put("cAuto", s.colorAuto)
    put("ft", s.fillType.name)
    put("col", s.color)
    put("grad", gradToJson(s.gradient))
    put("ang", s.angle)
    put("int", s.intensity)
    put("w", s.width)
    put("soft", s.softness)
    put("pos", s.position)
    put("spec", s.specularBoost)
    put("op", s.opacity)
}

internal fun jsonToShining(j: JSONObject?): ShiningConfig {
    if (j == null) return ShiningConfig()
    val def = ShiningConfig()
    return ShiningConfig(
        enabled = j.optBoolean("en", false),
        style = runCatching { ShiningStyle.valueOf(j.optString("st", def.style.name)) }.getOrDefault(def.style),
        colorAuto = j.optBoolean("cAuto", true),
        fillType = runCatching { FillType.valueOf(j.optString("ft", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
        color = j.optInt("col", def.color),
        gradient = if (j.has("grad")) jsonToGrad(j.optJSONObject("grad")) else def.gradient,
        angle = j.optInt("ang", def.angle).coerceIn(0, 360),
        intensity = j.optInt("int", def.intensity).coerceIn(0, 100),
        width = j.optInt("w", def.width).coerceIn(8, 100),
        softness = j.optInt("soft", def.softness).coerceIn(0, 100),
        position = j.optInt("pos", def.position).coerceIn(0, 100),
        specularBoost = j.optInt("spec", def.specularBoost).coerceIn(0, 100),
        opacity = j.optInt("op", def.opacity).coerceIn(0, 100)
    )
}

internal fun glowToJson(g: GlowConfig): JSONObject = JSONObject().apply {
    put("en", g.enabled)
    put("md", g.mode.name)
    put("cAuto", g.colorAuto)
    put("ft", g.fillType.name)
    put("col", g.color)
    put("grad", gradToJson(g.gradient))
    put("rad", g.radius.toDouble())
    put("spr", g.spread)
    put("int", g.intensity)
    put("op", g.opacity)
}

internal fun jsonToGlow(j: JSONObject?): GlowConfig {
    if (j == null) return GlowConfig()
    val def = GlowConfig()
    return GlowConfig(
        enabled = j.optBoolean("en", false),
        mode = runCatching { GlowMode.valueOf(j.optString("md", def.mode.name)) }.getOrDefault(def.mode),
        colorAuto = j.optBoolean("cAuto", true),
        fillType = runCatching { FillType.valueOf(j.optString("ft", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
        color = j.optInt("col", def.color),
        gradient = if (j.has("grad")) jsonToGrad(j.optJSONObject("grad")) else def.gradient,
        radius = j.optDouble("rad", def.radius.toDouble()).toFloat().coerceIn(1f, 120f),
        spread = j.optInt("spr", def.spread).coerceIn(0, 100),
        intensity = j.optInt("int", def.intensity).coerceIn(0, 100),
        opacity = j.optInt("op", def.opacity).coerceIn(0, 100)
    )
}

internal fun relightToJson(r: RelightConfig): JSONObject = JSONObject().apply {
    put("en", r.enabled)
    put("kCol", r.keyColor)
    put("kAng", r.keyAngle)
    put("kInt", r.keyIntensity)
    put("fCol", r.fillColor)
    put("fAng", r.fillAngle)
    put("fInt", r.fillIntensity)
    put("aCol", r.ambientColor)
    put("aStr", r.ambientStrength)
    put("fall", r.falloff)
    put("cm", r.colorMatch)
    put("op", r.opacity)
}

internal fun jsonToRelight(j: JSONObject?): RelightConfig {
    if (j == null) return RelightConfig()
    val def = RelightConfig()
    return RelightConfig(
        enabled = j.optBoolean("en", false),
        keyColor = j.optInt("kCol", def.keyColor),
        keyAngle = j.optInt("kAng", def.keyAngle).coerceIn(0, 360),
        keyIntensity = j.optInt("kInt", def.keyIntensity).coerceIn(0, 100),
        fillColor = j.optInt("fCol", def.fillColor),
        fillAngle = j.optInt("fAng", def.fillAngle).coerceIn(0, 360),
        fillIntensity = j.optInt("fInt", def.fillIntensity).coerceIn(0, 100),
        ambientColor = j.optInt("aCol", def.ambientColor),
        ambientStrength = j.optInt("aStr", def.ambientStrength).coerceIn(0, 100),
        falloff = j.optInt("fall", def.falloff).coerceIn(0, 100),
        colorMatch = j.optInt("cm", def.colorMatch).coerceIn(0, 100),
        opacity = j.optInt("op", def.opacity).coerceIn(0, 100)
    )
}

internal fun rimLightToJson(r: RimLightConfig): JSONObject = JSONObject().apply {
    put("en", r.enabled)
    put("cAuto", r.colorAuto)
    put("ft", r.fillType.name)
    put("col", r.color)
    put("grad", gradToJson(r.gradient))
    put("ang", r.angle)
    put("w", r.width)
    put("soft", r.softness)
    put("cov", r.coverage)
    put("int", r.intensity)
    put("halo", r.outerHalo)
    put("op", r.opacity)
}

internal fun jsonToRimLight(j: JSONObject?): RimLightConfig {
    if (j == null) return RimLightConfig()
    val def = RimLightConfig()
    return RimLightConfig(
        enabled = j.optBoolean("en", false),
        colorAuto = j.optBoolean("cAuto", true),
        fillType = runCatching { FillType.valueOf(j.optString("ft", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
        color = j.optInt("col", def.color),
        gradient = if (j.has("grad")) jsonToGrad(j.optJSONObject("grad")) else def.gradient,
        angle = j.optInt("ang", def.angle).coerceIn(0, 360),
        width = j.optInt("w", def.width).coerceIn(4, 100),
        softness = j.optInt("soft", def.softness).coerceIn(0, 100),
        coverage = j.optInt("cov", def.coverage).coerceIn(15, 100),
        intensity = j.optInt("int", def.intensity).coerceIn(0, 100),
        outerHalo = j.optInt("halo", def.outerHalo).coerceIn(0, 100),
        opacity = j.optInt("op", def.opacity).coerceIn(0, 100)
    )
}

internal fun colorGradingToJson(c: ColorGradingConfig): JSONObject = JSONObject().apply {
    put("en", c.enabled)
    put("shH", c.shadowHue)
    put("shS", c.shadowSat)
    put("shL", c.shadowLum)
    put("mdH", c.midtoneHue)
    put("mdS", c.midtoneSat)
    put("mdL", c.midtoneLum)
    put("hiH", c.highlightHue)
    put("hiS", c.highlightSat)
    put("hiL", c.highlightLum)
    put("bal", c.balance)
    put("bld", c.blending)
    put("tmp", c.temperature)
    put("tnt", c.tint)
    put("vib", c.vibrance)
    put("fad", c.fade)
}

internal fun jsonToColorGrading(j: JSONObject?): ColorGradingConfig {
    if (j == null) return ColorGradingConfig()
    val def = ColorGradingConfig()
    return ColorGradingConfig(
        enabled = j.optBoolean("en", false),
        shadowHue = j.optInt("shH", def.shadowHue).coerceIn(0, 360),
        shadowSat = j.optInt("shS", def.shadowSat).coerceIn(0, 100),
        shadowLum = j.optInt("shL", def.shadowLum).coerceIn(-100, 100),
        midtoneHue = j.optInt("mdH", def.midtoneHue).coerceIn(0, 360),
        midtoneSat = j.optInt("mdS", def.midtoneSat).coerceIn(0, 100),
        midtoneLum = j.optInt("mdL", def.midtoneLum).coerceIn(-100, 100),
        highlightHue = j.optInt("hiH", def.highlightHue).coerceIn(0, 360),
        highlightSat = j.optInt("hiS", def.highlightSat).coerceIn(0, 100),
        highlightLum = j.optInt("hiL", def.highlightLum).coerceIn(-100, 100),
        balance = j.optInt("bal", def.balance).coerceIn(-100, 100),
        blending = j.optInt("bld", def.blending).coerceIn(0, 100),
        temperature = j.optInt("tmp", def.temperature).coerceIn(-100, 100),
        tint = j.optInt("tnt", def.tint).coerceIn(-100, 100),
        vibrance = j.optInt("vib", def.vibrance).coerceIn(-100, 100),
        fade = j.optInt("fad", def.fade).coerceIn(0, 100)
    )
}

internal fun parseShadowFromJson(lj: JSONObject, defaultColor: Int = Color.BLACK): ShadowConfig {
    val defGrad = ShadowConfig().gradient
    return ShadowConfig(
        enabled = lj.optBoolean("shEn", false),
        color = lj.optInt("shCol", defaultColor),
        blur = lj.optDouble("shBlur", 12.0).toFloat(),
        offsetX = lj.optDouble("shDx", 0.0).toFloat(),
        offsetY = lj.optDouble("shDy", 6.0).toFloat(),
        outerGlow = lj.optBoolean("shGlow", false),
        opacity = lj.optInt("shOp", 100).coerceIn(0, 100),
        isGradient = lj.optBoolean("shIsGrad", false),
        gradient = if (lj.has("shGrad")) jsonToGrad(lj.optJSONObject("shGrad")) else defGrad,
        spread = lj.optInt("shSpread", 0).coerceIn(0, 100)
    )
}

internal fun parseInnerShadowFromJson(lj: JSONObject): ShadowConfig {
    val defGrad = ShadowConfig().gradient
    return ShadowConfig(
        enabled = lj.optBoolean("ishEn", false),
        color = lj.optInt("ishCol", Color.BLACK),
        blur = lj.optDouble("ishBlur", 8.0).toFloat(),
        offsetX = lj.optDouble("ishDx", 3.0).toFloat(),
        offsetY = lj.optDouble("ishDy", 3.0).toFloat(),
        outerGlow = lj.optBoolean("ishGlow", false),
        opacity = lj.optInt("ishOp", 100).coerceIn(0, 100),
        isGradient = lj.optBoolean("ishIsGrad", false),
        gradient = if (lj.has("ishGrad")) jsonToGrad(lj.optJSONObject("ishGrad")) else defGrad,
        spread = lj.optInt("ishSpread", 0).coerceIn(0, 100)
    )
}

internal fun putStrokeToJson(lj: JSONObject, st: StrokeConfig) {
    lj.put("stEn", st.enabled)
    lj.put("stCol", st.color)
    lj.put("stW", st.width.toDouble())
    lj.put("stOp", st.opacity)
    lj.put("stFill", st.fillType.name)
    lj.put("stGrad", gradToJson(st.gradient))
    lj.put("stBlur", st.blurRadius.toDouble())
    lj.put("stJoin", st.joinStyle)
    if (st.capStyle in 0..2) lj.put("stCap", st.capStyle)
    if (st.miterLimit != 4f) lj.put("stMit", st.miterLimit.toDouble())
    if (st.dashPattern.isNotEmpty()) lj.put("stDash", floatsToJson(st.dashPattern))
    if (st.dashPhase != 0f) lj.put("stDashPh", st.dashPhase.toDouble())
}

internal fun paddingToJson(p: LayerPaddingConfig): JSONObject = JSONObject().apply {
    put("en", p.enabled)
    put("lk", p.locked)
    put("t", p.top.toDouble())
    put("b", p.bottom.toDouble())
    put("l", p.left.toDouble())
    put("r", p.right.toDouble())
}

internal fun jsonToPadding(j: JSONObject?): LayerPaddingConfig {
    if (j == null) return LayerPaddingConfig()
    return LayerPaddingConfig(
        enabled = j.optBoolean("en", false),
        locked = j.optBoolean("lk", true),
        top = j.optDouble("t", 0.0).toFloat().coerceIn(0f, 400f),
        bottom = j.optDouble("b", 0.0).toFloat().coerceIn(0f, 400f),
        left = j.optDouble("l", 0.0).toFloat().coerceIn(0f, 400f),
        right = j.optDouble("r", 0.0).toFloat().coerceIn(0f, 400f)
    )
}

internal fun shapeMaskToJson(m: ShapeMaskConfig): JSONObject = JSONObject().apply {
    put("en", m.enabled)
    put("sh", m.shape.name)
    put("cx", m.centerX.toDouble())
    put("cy", m.centerY.toDouble())
    put("wr", m.widthRatio.toDouble())
    put("hr", m.heightRatio.toDouble())
    put("cr", m.cornerRadius)
    put("inv", m.invert)
}

internal fun jsonToShapeMask(j: JSONObject?): ShapeMaskConfig {
    if (j == null) return ShapeMaskConfig()
    val sh = runCatching {
        MaskOverlayShape.valueOf(j.optString("sh", MaskOverlayShape.RECTANGLE.name))
    }.getOrDefault(MaskOverlayShape.RECTANGLE)
    return ShapeMaskConfig(
        enabled = j.optBoolean("en", false),
        shape = sh,
        centerX = j.optDouble("cx", 0.5).toFloat().coerceIn(-0.5f, 1.5f),
        centerY = j.optDouble("cy", 0.5).toFloat().coerceIn(-0.5f, 1.5f),
        widthRatio = j.optDouble("wr", 0.72).toFloat().coerceIn(0.05f, 2f),
        heightRatio = j.optDouble("hr", 0.72).toFloat().coerceIn(0.05f, 2f),
        cornerRadius = j.optInt("cr", 0).coerceIn(0, 100),
        invert = j.optBoolean("inv", false)
    )
}

internal fun gradCropToJson(g: GradientCropConfig): JSONObject = JSONObject().apply {
    put("en", g.enabled)
    put("md", g.mode.name)
    put("ang", g.angleDeg.toDouble())
    put("inv", g.inverted)
    put("st", g.startPos)
    put("ed", g.endPos)
    put("fe", g.feather)
    put("cv", g.curve.name)
    put("bx1", g.bezierX1.toDouble())
    put("by1", g.bezierY1.toDouble())
    put("bx2", g.bezierX2.toDouble())
    put("by2", g.bezierY2.toDouble())
    put("so", g.startOpacity)
    put("eo", g.endOpacity)
    put("hd", g.hardness)
    put("dt", g.dither)
    put("rcx", g.radialCenterX.toDouble())
    put("rcy", g.radialCenterY.toDouble())
    put("rir", g.radialInnerRadius)
    put("ror", g.radialOuterRadius)
    put("rer", g.radialEllipseRatio)
    put("rrot", g.radialRotationDeg.toDouble())
    put("et", g.edgeTop)
    put("eb", g.edgeBottom)
    put("el", g.edgeLeft)
    put("er", g.edgeRight)
    put("str", g.strength)
}

internal fun jsonToGradCrop(j: JSONObject?): GradientCropConfig {
    if (j == null) return GradientCropConfig()
    val def = GradientCropConfig()
    return GradientCropConfig(
        enabled = j.optBoolean("en", false),
        mode = runCatching { GradCropMode.valueOf(j.optString("md", def.mode.name)) }.getOrDefault(def.mode),
        angleDeg = j.optDouble("ang", def.angleDeg.toDouble()).toFloat(),
        inverted = j.optBoolean("inv", false),
        startPos = j.optInt("st", def.startPos).coerceIn(0, 100),
        endPos = j.optInt("ed", def.endPos).coerceIn(0, 100),
        feather = j.optInt("fe", def.feather).coerceIn(0, 100),
        curve = runCatching { GradCropCurve.valueOf(j.optString("cv", def.curve.name)) }.getOrDefault(def.curve),
        bezierX1 = j.optDouble("bx1", def.bezierX1.toDouble()).toFloat().coerceIn(0f, 1f),
        bezierY1 = j.optDouble("by1", def.bezierY1.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
        bezierX2 = j.optDouble("bx2", def.bezierX2.toDouble()).toFloat().coerceIn(0f, 1f),
        bezierY2 = j.optDouble("by2", def.bezierY2.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
        startOpacity = j.optInt("so", def.startOpacity).coerceIn(0, 100),
        endOpacity = j.optInt("eo", def.endOpacity).coerceIn(0, 100),
        hardness = j.optInt("hd", def.hardness).coerceIn(0, 100),
        dither = j.optBoolean("dt", def.dither),
        radialCenterX = j.optDouble("rcx", def.radialCenterX.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
        radialCenterY = j.optDouble("rcy", def.radialCenterY.toDouble()).toFloat().coerceIn(-0.5f, 1.5f),
        radialInnerRadius = j.optInt("rir", def.radialInnerRadius).coerceIn(0, 100),
        radialOuterRadius = j.optInt("ror", def.radialOuterRadius).coerceIn(5, 150),
        radialEllipseRatio = j.optInt("rer", def.radialEllipseRatio).coerceIn(25, 200),
        radialRotationDeg = j.optDouble("rrot", def.radialRotationDeg.toDouble()).toFloat(),
        edgeTop = j.optInt("et", def.edgeTop).coerceIn(0, 100),
        edgeBottom = j.optInt("eb", def.edgeBottom).coerceIn(0, 100),
        edgeLeft = j.optInt("el", def.edgeLeft).coerceIn(0, 100),
        edgeRight = j.optInt("er", def.edgeRight).coerceIn(0, 100),
        strength = j.optInt("str", def.strength).coerceIn(0, 100)
    )
}

internal fun realisticShadowToJson(r: RealisticShadowConfig): JSONObject = JSONObject().apply {
    put("en", r.enabled)
    put("md", r.mode.name)
    put("pr", r.preset.name)
    put("int", r.intensity)
    put("sof", r.softness)
    put("ang", r.angleDeg)
    put("spr", r.spread)
    put("elv", r.elevation)
    put("con", r.contactStrength)
    put("amb", r.ambientStrength)
    put("prs", r.perspective)
    put("goff", r.groundOffset)
    put("at", r.autoTint)
    put("col", r.color)
    put("bm", r.blendMode.name)
    put("sd", r.variationSeed)
    put("ep", r.analysisEpoch)
}

internal fun jsonToRealisticShadow(j: JSONObject?): RealisticShadowConfig {
    if (j == null) return RealisticShadowConfig()
    val def = RealisticShadowConfig()
    return RealisticShadowConfig(
        enabled = j.optBoolean("en", false),
        mode = runCatching { RealisticShadowMode.valueOf(j.optString("md", def.mode.name)) }.getOrDefault(def.mode),
        preset = runCatching { RealisticShadowPreset.valueOf(j.optString("pr", def.preset.name)) }.getOrDefault(def.preset),
        intensity = j.optInt("int", def.intensity).coerceIn(0, 100),
        softness = j.optInt("sof", def.softness).coerceIn(0, 100),
        angleDeg = ((j.optInt("ang", def.angleDeg) % 360) + 360) % 360,
        spread = j.optInt("spr", def.spread).coerceIn(0, 100),
        elevation = j.optInt("elv", def.elevation).coerceIn(0, 100),
        contactStrength = j.optInt("con", def.contactStrength).coerceIn(0, 100),
        ambientStrength = j.optInt("amb", def.ambientStrength).coerceIn(0, 100),
        perspective = j.optInt("prs", def.perspective).coerceIn(0, 100),
        groundOffset = j.optInt("goff", def.groundOffset).coerceIn(-50, 50),
        autoTint = j.optBoolean("at", def.autoTint),
        color = j.optInt("col", def.color),
        blendMode = runCatching { RealisticShadowBlendMode.valueOf(j.optString("bm", def.blendMode.name)) }.getOrDefault(def.blendMode),
        variationSeed = j.optInt("sd", def.variationSeed).coerceAtLeast(1),
        analysisEpoch = j.optInt("ep", def.analysisEpoch).coerceAtLeast(0)
    )
}

internal fun parseStrokeFromJson(
    lj: JSONObject,
    defaultEnabled: Boolean = false,
    defaultColor: Int = Color.BLACK,
    defaultWidth: Double = 6.0
): StrokeConfig {
    val fillType = runCatching {
        FillType.valueOf(lj.optString("stFill", FillType.COLOR.name))
    }.getOrDefault(FillType.COLOR)
    val grad = if (lj.has("stGrad")) jsonToGrad(lj.optJSONObject("stGrad")) else GradientFill()
    val dashArr = lj.optJSONArray("stDash")
    val dashes = if (dashArr != null && dashArr.length() > 0) {
        val list = ArrayList<Float>(dashArr.length())
        for (idx in 0 until dashArr.length()) {
            val dv = dashArr.optDouble(idx, 0.0).toFloat()
            if (dv > 0f && dv.isFinite()) list.add(dv.coerceIn(0.1f, 2000f))
        }
        list
    } else emptyList()
    return StrokeConfig(
        enabled = lj.optBoolean("stEn", defaultEnabled),
        color = lj.optInt("stCol", defaultColor),
        width = lj.optDouble("stW", defaultWidth).toFloat().coerceIn(0f, 200f),
        opacity = lj.optInt("stOp", 100).coerceIn(0, 100),
        fillType = fillType,
        gradient = grad,
        blurRadius = lj.optDouble("stBlur", 0.0).toFloat().coerceIn(0f, 60f),
        joinStyle = lj.optInt("stJoin", 0).coerceIn(0, 2),
        capStyle = if (lj.has("stCap")) lj.optInt("stCap", -1).coerceIn(-1, 2) else -1,
        miterLimit = lj.optDouble("stMit", 4.0).toFloat().coerceIn(1f, 100f),
        dashPattern = dashes,
        dashPhase = lj.optDouble("stDashPh", 0.0).toFloat().coerceIn(0f, 2000f)
    )
}

internal fun putBackgroundToJson(obj: JSONObject, background: BackgroundState) {
    obj.put("bgType", background.type.name)
    obj.put("bgColor", background.color)
    obj.put("bgImageUri", background.imageUri ?: "")
    obj.put("bgRot", background.imageRotation)
    obj.put("bgFlipH", background.flipH)
    obj.put("bgFlipV", background.flipV)
    obj.put("bgCircular", background.circular)
    obj.put("bgCrList", floatsToJson(background.cornerRadii))
    obj.put("bgCrEn", boolsToJson(background.cornerEnabled))
    obj.put("bgCrLock", background.cornerLocked)
    obj.put("bgGrad", gradToJson(background.gradient))
    obj.put("bgBlur", blurToJson(background.blur))
    if (!background.cropOriginalUri.isNullOrBlank()) {
        obj.put("bgCropOrigUri", background.cropOriginalUri)
        obj.put("bgCropL", background.cropLeft.toDouble())
        obj.put("bgCropT", background.cropTop.toDouble())
        obj.put("bgCropR", background.cropRight.toDouble())
        obj.put("bgCropB", background.cropBottom.toDouble())
        obj.put("bgCropAng", background.cropStraightenAngle.toDouble())
        obj.put("bgCropFH", background.cropFlipH)
        obj.put("bgCropFV", background.cropFlipV)
        obj.put("bgCropRot", background.cropImageRotation)
    }
}

internal fun parseBackgroundFromJson(obj: JSONObject): BackgroundState {
    val bgType = runCatching { BackgroundType.valueOf(obj.optString("bgType", "GRADIENT")) }.getOrDefault(BackgroundType.GRADIENT)
    return BackgroundState(
        type = bgType,
        color = obj.optInt("bgColor", Color.GRAY),
        gradient = jsonToGrad(obj.optJSONObject("bgGrad")),
        imageUri = obj.optString("bgImageUri").ifEmpty { null },
        imageRotation = obj.optInt("bgRot", 0),
        flipH = obj.optBoolean("bgFlipH", false),
        flipV = obj.optBoolean("bgFlipV", false),
        circular = obj.optBoolean("bgCircular", false),
        cornerRadii = jsonToFloats(obj.optJSONArray("bgCrList"), 4) ?: listOf(0f, 0f, 0f, 0f),
        cornerEnabled = jsonToBools(obj.optJSONArray("bgCrEn"), 4),
        cornerLocked = obj.optBoolean("bgCrLock", true),
        blur = jsonToBlur(obj.optJSONObject("bgBlur")),
        cropOriginalUri = obj.optString("bgCropOrigUri").ifEmpty { null },
        cropLeft = obj.optDouble("bgCropL", 0.0).toFloat().coerceIn(0f, 1f),
        cropTop = obj.optDouble("bgCropT", 0.0).toFloat().coerceIn(0f, 1f),
        cropRight = obj.optDouble("bgCropR", 1.0).toFloat().coerceIn(0f, 1f),
        cropBottom = obj.optDouble("bgCropB", 1.0).toFloat().coerceIn(0f, 1f),
        cropStraightenAngle = obj.optDouble("bgCropAng", 0.0).toFloat(),
        cropFlipH = obj.optBoolean("bgCropFH", false),
        cropFlipV = obj.optBoolean("bgCropFV", false),
        cropImageRotation = obj.optInt("bgCropRot", 0)
    )
}

