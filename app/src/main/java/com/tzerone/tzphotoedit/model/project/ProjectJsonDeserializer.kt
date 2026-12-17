package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

internal fun ProjectState.Companion.fromJsonImpl(obj: JSONObject): ProjectState {
    val bg = parseBackgroundFromJson(obj)
    val artboardsArr = obj.optJSONArray("artboards")
    val parsedArtboards = if (artboardsArr != null && artboardsArr.length() > 0) {
        val list = ArrayList<ArtboardState>(artboardsArr.length())
        for (i in 0 until artboardsArr.length()) {
            val aj = artboardsArr.optJSONObject(i) ?: continue
            list.add(
                ArtboardState(
                    id = aj.optString("id", "ab_$i").ifBlank { "ab_$i" },
                    name = aj.optString("name", "Artboard ${i + 1}").ifBlank { "Artboard ${i + 1}" },
                    x = aj.optDouble("x", 0.0).toFloat(),
                    y = aj.optDouble("y", 0.0).toFloat(),
                    width = aj.optInt("w", 1280).coerceIn(64, 8192),
                    height = aj.optInt("h", 1280).coerceIn(64, 8192),
                    background = parseBackgroundFromJson(aj)
                )
            )
        }
        list
    } else emptyList()
    val parsedActiveAbId = obj.optString("activeAbId", parsedArtboards.firstOrNull()?.id ?: "ab_main")
        .ifBlank { parsedArtboards.firstOrNull()?.id ?: "ab_main" }
    val fxJ = obj.optJSONObject("effects")
    val fx = if (fxJ != null) EffectsState(
        vignetteEnabled = fxJ.optBoolean("vEn", false),
        vignetteColor = fxJ.optInt("vCol", Color.BLACK),
        vignetteAlpha = fxJ.optInt("vAlp", 110),
        noiseEnabled = fxJ.optBoolean("nEn", false),
        noiseAlpha = fxJ.optInt("nAlp", 50),
        noiseScale = fxJ.optInt("nScl", 7),
        stripesEnabled = fxJ.optBoolean("sEn", false),
        stripesAlpha = fxJ.optInt("sAlp", 90),
        stripesRepeat = fxJ.optInt("sRep", 10),
        brightness = fxJ.optInt("br", 0),
        contrast = fxJ.optInt("co", 0),
        hue = fxJ.optInt("hu", 0),
        saturation = fxJ.optInt("sa", 0),
        colorGrading = jsonToColorGrading(fxJ.optJSONObject("cg"))
    ) else EffectsState()

    val groupsArr = obj.optJSONArray("layerGroups")
    val parsedGroups = if (groupsArr != null && groupsArr.length() > 0) {
        val list = ArrayList<LayerGroup>(groupsArr.length())
        for (gi in 0 until groupsArr.length()) {
            val gj = groupsArr.optJSONObject(gi) ?: continue
            val gid = gj.optString("id")
            if (gid.isBlank()) continue
            list.add(
                LayerGroup(
                    id = gid,
                    name = gj.optString("name", "Group").ifBlank { "Group" },
                    parentGroupId = gj.optString("parent").ifEmpty { null },
                    expanded = gj.optBoolean("exp", true),
                    hidden = gj.optBoolean("hid", false),
                    locked = gj.optBoolean("lock", false),
                    kind = runCatching {
                        LayerContainerKind.valueOf(gj.optString("kind", LayerContainerKind.FOLDER.name))
                    }.getOrDefault(LayerContainerKind.FOLDER)
                )
            )
        }
        list
    } else emptyList()

    val layers = mutableListOf<CanvasLayer>()
    val arr = obj.optJSONArray("layers") ?: JSONArray()
    for (i in 0 until arr.length()) {
        val lj = arr.getJSONObject(i)
        val id = lj.optString("id", "layer_$i")
        val name = lj.optString("name", "Layer")
        val x = lj.optDouble("x", 640.0).toFloat()
        val y = lj.optDouble("y", 640.0).toFloat()
        val w = lj.optDouble("w", 320.0).toFloat()
        val h = lj.optDouble("h", 320.0).toFloat()
        val rot = lj.optDouble("rot", 0.0).toFloat()
        val rotX = lj.optDouble("rotX", 0.0).toFloat()
        val rotY = lj.optDouble("rotY", 0.0).toFloat()
        val op = lj.optInt("op", 100)
        val locked = lj.optBoolean("locked", false)
        val hidden = lj.optBoolean("hidden", false)
        val groupId = lj.optString("gid").ifEmpty { null }
        val linkGroupId = lj.optString("lnk").ifEmpty { null }
        val blendMode = runCatching {
            LayerBlendMode.valueOf(lj.optString("blend", LayerBlendMode.NORMAL.name))
        }.getOrDefault(LayerBlendMode.NORMAL)

        when (lj.optString("kind")) {
            "text" -> {
                val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                layers.add(
                    TextLayer(
                        id = id, name = name, x = x, y = y, width = w, height = h,
                        rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                        text = lj.optString("text", "New Text"),
                        fontName = lj.optString("font", "Sans Regular"),
                        fontSize = lj.optDouble("size", 96.0).toFloat(),
                        bold = lj.optBoolean("bold", false),
                        italic = lj.optBoolean("italic", false),
                        underline = lj.optBoolean("under", false),
                        strikethrough = lj.optBoolean("strike", false),
                        align = lj.optInt("align", 1),
                        letterSpacing = lj.optDouble("lSpace", 0.0).toFloat(),
                        lineSpacing = lj.optDouble("lineSpace", 1.15).toFloat(),
                        curve = lj.optInt("curve", 0),
                        paddingLeft = lj.optDouble("padL", 12.0).toFloat(),
                        paddingRight = lj.optDouble("padR", 12.0).toFloat(),
                        fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                        colorEnabled = if (lj.has("colEn")) {
                            lj.optBoolean("colEn", false)
                        } else {
                            lj.optInt("color", Color.WHITE) != Color.WHITE ||
                                lj.optString("fillType", "COLOR") == FillType.GRADIENT.name
                        },
                        color = lj.optInt("color", Color.WHITE),
                        gradient = jsonToGrad(lj.optJSONObject("grad")),
                        textureUri = lj.optString("tex").ifEmpty { null },
                        fillOpacity = lj.optInt("fillOp", 100).coerceIn(0, 100),
                        stroke = parseStrokeFromJson(lj),
                        shadow = parseShadowFromJson(lj, Color.argb(120, 0, 0, 0)),
                        innerShadow = parseInnerShadowFromJson(lj),
                        emboss = EmbossConfig(
                            enabled = lj.optBoolean("emEn", false),
                            lightAngle = lj.optInt("emAng", 45),
                            intensity = lj.optInt("emInt", 55),
                            ambient = lj.optInt("emAmb", 40),
                            hardness = lj.optInt("emHard", 55),
                            bevel = lj.optInt("emBev", 22),
                            simulateLighting = lj.optBoolean("emSim", true)
                        ),
                        background = TextBackgroundConfig(
                            enabled = lj.optBoolean("bgEn", false),
                            fillType = runCatching { FillType.valueOf(lj.optString("bgFillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                            color = lj.optInt("bgCol", Color.parseColor("#0079FF")),
                            gradient = jsonToGrad(lj.optJSONObject("bgGrad")),
                            padLeft = lj.optDouble("bgPadL", 24.0).toFloat(),
                            padRight = lj.optDouble("bgPadR", 24.0).toFloat(),
                            padTop = lj.optDouble("bgPadT", 12.0).toFloat(),
                            padBottom = lj.optDouble("bgPadB", 12.0).toFloat(),
                            radius = lj.optDouble("bgRad", 14.0).toFloat(),
                            size = lj.optInt("bgSize", 100).coerceIn(0, 500)
                        ),
                        threeD = ThreeDConfig(
                            enabled = lj.optBoolean("tdEn", false),
                            viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                            depth = lj.optInt("tdDepth", 14),
                            darken = lj.optInt("tdDarken", 45),
                            angle = lj.optInt("tdAngle", 135),
                            colorAuto = lj.optBoolean("tdAuto", true),
                            fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                            color = lj.optInt("tdColor", Color.DKGRAY),
                            gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                            simulateLighting = lj.optBoolean("tdSim", false),
                            lightAngle = lj.optInt("tdLAng", 45),
                            lightIntensity = lj.optInt("tdLInt", 60)
                        ),
                        threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                        reflection = parseReflectionFromJson(lj),
                        shining = jsonToShining(lj.optJSONObject("shin")),
                        glow = jsonToGlow(lj.optJSONObject("glow")),
                        relight = jsonToRelight(lj.optJSONObject("rlgt")),
                        rimLight = jsonToRimLight(lj.optJSONObject("rimL")),
                        colorGrading = jsonToColorGrading(lj.optJSONObject("cg")),
                        maskEnabled = lj.optBoolean("mEn", false),
                        maskInvert = lj.optBoolean("mInv", false),
                        maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                        shapeMask = jsonToShapeMask(lj.optJSONObject("sMask")),
                        boxPadding = jsonToPadding(lj.optJSONObject("bPad")),
                        perspectiveEnabled = lj.optBoolean("pEn", false),
                        perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective(),
                        gradientCrop = jsonToGradCrop(lj.optJSONObject("gCrop")),
                        realisticShadow = jsonToRealisticShadow(lj.optJSONObject("rSh"))
                    )
                )
            }
            "shape" -> {
                val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                layers.add(
                    ShapeLayer(
                        id = id, name = name, x = x, y = y, width = w, height = h,
                        rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                        shapeLabel = runCatching { BoundedShapeLabel.valueOf(lj.optString("shape", "RECT")) }.getOrDefault(BoundedShapeLabel.RECT),
                        cornerRadius = lj.optInt("cr", 0),
                        cornerRadii = jsonToFloats(lj.optJSONArray("crList"), 4),
                        cornerEnabled = jsonToBools(lj.optJSONArray("crEn"), 4),
                        cornerLocked = lj.optBoolean("crLock", true),
                        fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                        colorEnabled = if (lj.has("colEn")) {
                            lj.optBoolean("colEn", false)
                        } else {
                            lj.optInt("color", Color.WHITE) != Color.WHITE ||
                                lj.optString("fillType", "COLOR") == FillType.GRADIENT.name
                        },
                        color = lj.optInt("color", Color.WHITE),
                        gradient = jsonToGrad(lj.optJSONObject("grad")),
                        textureUri = lj.optString("tex").ifEmpty { null },
                        fillOpacity = lj.optInt("fillOp", 100).coerceIn(0, 100),
                        stroke = parseStrokeFromJson(lj),
                        shadow = parseShadowFromJson(lj, Color.BLACK),
                        innerShadow = parseInnerShadowFromJson(lj),
                        emboss = EmbossConfig(
                            enabled = lj.optBoolean("emEn", false),
                            lightAngle = lj.optInt("emAng", 45),
                            intensity = lj.optInt("emInt", 55),
                            ambient = lj.optInt("emAmb", 40),
                            hardness = lj.optInt("emHard", 55),
                            bevel = lj.optInt("emBev", 22),
                            simulateLighting = lj.optBoolean("emSim", true)
                        ),
                        threeD = ThreeDConfig(
                            enabled = lj.optBoolean("tdEn", false),
                            viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                            depth = lj.optInt("tdDepth", 14),
                            darken = lj.optInt("tdDarken", 45),
                            angle = lj.optInt("tdAngle", 135),
                            colorAuto = lj.optBoolean("tdAuto", true),
                            fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                            color = lj.optInt("tdColor", Color.parseColor("#1E293B")),
                            gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                            simulateLighting = lj.optBoolean("tdSim", false),
                            lightAngle = lj.optInt("tdLAng", 45),
                            lightIntensity = lj.optInt("tdLInt", 60)
                        ),
                        threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                        shining = jsonToShining(lj.optJSONObject("shin")),
                        glow = jsonToGlow(lj.optJSONObject("glow")),
                        relight = jsonToRelight(lj.optJSONObject("rlgt")),
                        rimLight = jsonToRimLight(lj.optJSONObject("rimL")),
                        colorGrading = jsonToColorGrading(lj.optJSONObject("cg")),
                        maskEnabled = lj.optBoolean("mEn", false),
                        maskInvert = lj.optBoolean("mInv", false),
                        maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                        shapeMask = jsonToShapeMask(lj.optJSONObject("sMask")),
                        boxPadding = jsonToPadding(lj.optJSONObject("bPad")),
                        perspectiveEnabled = lj.optBoolean("pEn", false),
                        perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective(),
                        customVectorPath = lj.optString("cvp").takeIf { it.isNotBlank() }?.let { cmd ->
                            SerializedVectorPath(
                                fillEvenOdd = lj.optBoolean("cvpEo", false),
                                commands = cmd
                            )
                        },
                        gradientCrop = jsonToGradCrop(lj.optJSONObject("gCrop")),
                        realisticShadow = jsonToRealisticShadow(lj.optJSONObject("rSh"))
                    )
                )
            }
            "bezier" -> {
                val ancArr = lj.optJSONArray("anchors") ?: JSONArray()
                val anchors = mutableListOf<BezierAnchor>()
                for (aIdx in 0 until ancArr.length()) {
                    val aj = ancArr.getJSONObject(aIdx)
                    val ax = aj.optDouble("x", 0.0).toFloat()
                    val ay = aj.optDouble("y", 0.0).toFloat()
                    anchors.add(
                        BezierAnchor(
                            x = ax, y = ay,
                            ctrlInX = aj.optDouble("ix", ax.toDouble()).toFloat(),
                            ctrlInY = aj.optDouble("iy", ay.toDouble()).toFloat(),
                            ctrlOutX = aj.optDouble("ox", ax.toDouble()).toFloat(),
                            ctrlOutY = aj.optDouble("oy", ay.toDouble()).toFloat()
                        )
                    )
                }
                layers.add(
                    BezierLayer(
                        id = id, name = name, x = x, y = y, width = w, height = h,
                        rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                        anchors = anchors,
                        closed = lj.optBoolean("closed", false),
                        fillEnabled = lj.optBoolean("fillEn", false),
                        fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                        color = lj.optInt("color", Color.WHITE),
                        gradient = jsonToGrad(lj.optJSONObject("grad")),
                        stroke = parseStrokeFromJson(lj, defaultEnabled = true, defaultColor = Color.WHITE, defaultWidth = 8.0),
                        shadow = parseShadowFromJson(lj, Color.BLACK)
                    )
                )
            }
            "arrow" -> layers.add(
                ArrowLayer(
                    id = id, name = name, x = x, y = y, width = w, height = h,
                    rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                    startStyle = runCatching { ArrowHeadStyle.valueOf(lj.optString("start", "NONE")) }.getOrDefault(ArrowHeadStyle.NONE),
                    endStyle = runCatching { ArrowHeadStyle.valueOf(lj.optString("end", "TRIANGLE")) }.getOrDefault(ArrowHeadStyle.TRIANGLE),
                    headSize = lj.optDouble("head", 48.0).toFloat(),
                    stemWidth = lj.optDouble("stem", 18.0).toFloat(),
                    fillType = runCatching { FillType.valueOf(lj.optString("fillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                    color = lj.optInt("color", Color.WHITE),
                    gradient = jsonToGrad(lj.optJSONObject("grad")),
                    stroke = parseStrokeFromJson(lj),
                    shadow = parseShadowFromJson(lj, Color.BLACK)
                )
            )
            "image" -> {
                val pPts = jsonToPoints(lj.optJSONArray("pPts"))
                layers.add(
                    ImageLayer(
                        id = id, name = name, x = x, y = y, width = w, height = h,
                        rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                        uriString = lj.optString("uri", ""),
                        flipH = lj.optBoolean("flipH", false),
                        flipV = lj.optBoolean("flipV", false),
                        circularCrop = lj.optBoolean("circ", false),
                        cornerRadii = jsonToFloats(lj.optJSONArray("crList"), 4) ?: listOf(0f, 0f, 0f, 0f),
                        cornerEnabled = jsonToBools(lj.optJSONArray("crEn"), 4),
                        cornerLocked = lj.optBoolean("crLock", true),
                        colorOverlayEnabled = lj.optBoolean("coEn", false),
                        colorOverlayFillType = runCatching { FillType.valueOf(lj.optString("coFillType", "COLOR")) }.getOrDefault(FillType.COLOR),
                        colorOverlay = lj.optInt("coCol", Color.parseColor("#0079FF")),
                        colorOverlayGradient = jsonToGrad(lj.optJSONObject("coGrad")),
                        removeColorEnabled = lj.optBoolean("rcEn", false),
                        removeColorTarget = lj.optInt("rcTarget", Color.WHITE),
                        removeColorTolerance = lj.optInt("rcTol", 25),
                        removeColorSmoothEdges = lj.optInt("rcSmooth", 0).coerceIn(0, 100),
                        removeColorAdditional = jsonToInts(lj.optJSONArray("rcExtraCols")),
                        brightness = lj.optInt("br", 0),
                        contrast = lj.optInt("ct", 0),
                        saturation = lj.optInt("sa", 0),
                        hue = lj.optInt("hu", 0),
                        details = lj.optInt("det", 0).coerceIn(-100, 100),
                        grain = lj.optInt("grn", 0).coerceIn(0, 100),
                        stroke = parseStrokeFromJson(lj),
                        shadow = parseShadowFromJson(lj, Color.BLACK),
                        innerShadow = parseInnerShadowFromJson(lj),
                        blur = jsonToBlur(lj.optJSONObject("blur")),
                        emboss = EmbossConfig(
                            enabled = lj.optBoolean("emEn", false),
                            lightAngle = lj.optInt("emAng", 45),
                            intensity = lj.optInt("emInt", 55),
                            ambient = lj.optInt("emAmb", 40),
                            hardness = lj.optInt("emHard", 55),
                            bevel = lj.optInt("emBev", 22),
                            simulateLighting = lj.optBoolean("emSim", true)
                        ),
                        threeD = ThreeDConfig(
                            enabled = lj.optBoolean("tdEn", false),
                            viewMode = runCatching { ThreeDViewMode.valueOf(lj.optString("tdView", ThreeDViewMode.PERSPECTIVE.name)) }.getOrDefault(ThreeDViewMode.PERSPECTIVE),
                            depth = lj.optInt("tdDepth", 14),
                            darken = lj.optInt("tdDarken", 45),
                            angle = lj.optInt("tdAngle", 135),
                            colorAuto = lj.optBoolean("tdAuto", true),
                            fillType = runCatching { FillType.valueOf(lj.optString("tdFillType", FillType.COLOR.name)) }.getOrDefault(FillType.COLOR),
                            color = lj.optInt("tdColor", Color.parseColor("#1E293B")),
                            gradient = if (lj.has("tdGrad")) jsonToGrad(lj.optJSONObject("tdGrad")) else GradientFill(),
                            simulateLighting = lj.optBoolean("tdSim", false),
                            lightAngle = lj.optInt("tdLAng", 45),
                            lightIntensity = lj.optInt("tdLInt", 60)
                        ),
                        threeDShadow = jsonToThreeDShadow(lj.optJSONObject("tdSh")),
                        reflection = parseReflectionFromJson(lj),
                        shining = jsonToShining(lj.optJSONObject("shin")),
                        glow = jsonToGlow(lj.optJSONObject("glow")),
                        relight = jsonToRelight(lj.optJSONObject("rlgt")),
                        rimLight = jsonToRimLight(lj.optJSONObject("rimL")),
                        colorGrading = jsonToColorGrading(lj.optJSONObject("cg")),
                        eraserStrokes = jsonToStrokes(lj.optJSONArray("erStrokes")),
                        maskEnabled = lj.optBoolean("mEn", false),
                        maskInvert = lj.optBoolean("mInv", false),
                        maskPoints = jsonToPoints(lj.optJSONArray("mPts")),
                        shapeMask = jsonToShapeMask(lj.optJSONObject("sMask")),
                        boxPadding = jsonToPadding(lj.optJSONObject("bPad")),
                        perspectiveEnabled = lj.optBoolean("pEn", false),
                        perspectivePoints = if (pPts.size == 4) pPts else defaultPerspective(),
                        cropOriginalUri = lj.optString("cropOrigUri").ifEmpty { null },
                        cropLeft = lj.optDouble("cropL", 0.0).toFloat().coerceIn(0f, 1f),
                        cropTop = lj.optDouble("cropT", 0.0).toFloat().coerceIn(0f, 1f),
                        cropRight = lj.optDouble("cropR", 1.0).toFloat().coerceIn(0f, 1f),
                        cropBottom = lj.optDouble("cropB", 1.0).toFloat().coerceIn(0f, 1f),
                        cropStraightenAngle = lj.optDouble("cropAng", 0.0).toFloat(),
                        cropFlipH = lj.optBoolean("cropFH", false),
                        cropFlipV = lj.optBoolean("cropFV", false),
                        gradientCrop = jsonToGradCrop(lj.optJSONObject("gCrop")),
                        realisticShadow = jsonToRealisticShadow(lj.optJSONObject("rSh"))
                    )
                )
            }
            "drawing" -> layers.add(
                DrawingLayer(
                    id = id, name = name, x = x, y = y, width = w, height = h,
                    rotation = rot, rotX = rotX, rotY = rotY, opacity = op, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode,
                    sourceWidth = lj.optDouble("srcW", w.toDouble()).toFloat(),
                    sourceHeight = lj.optDouble("srcH", h.toDouble()).toFloat(),
                    strokes = jsonToStrokes(lj.optJSONArray("strokes")),
                    shadow = parseShadowFromJson(lj, Color.argb(120, 0, 0, 0))
                )
            )
        }
    }

    val gj = obj.optJSONObject("grid")
    val gridState = if (gj != null) {
        val defaultG = GridState()
        val hgArr = gj.optJSONArray("hg")
        val vgArr = gj.optJSONArray("vg")
        GridState(
            enabled = gj.optBoolean("en", defaultG.enabled),
            snap = gj.optBoolean("sn", defaultG.snap),
            artboardSnap = gj.optBoolean("abSn", defaultG.artboardSnap),
            showGuides = gj.optBoolean("sg", defaultG.showGuides),
            showPixelGrid = gj.optBoolean("spg", defaultG.showPixelGrid),
            size = gj.optInt("sz", defaultG.size).coerceIn(8, 400),
            opacity = gj.optInt("op", defaultG.opacity).coerceIn(5, 100),
            color = gj.optInt("col", defaultG.color),
            snapStrength = gj.optInt("str", defaultG.snapStrength).coerceIn(0, 100),
            magneticField = gj.optInt("fld", defaultG.magneticField).coerceIn(2, 60),
            rows = gj.optInt("rows", defaultG.rows),
            cols = gj.optInt("cols", defaultG.cols),
            hGuides = if (hgArr != null) List(hgArr.length()) { k -> hgArr.optDouble(k, 0.5).toFloat() } else defaultG.hGuides,
            vGuides = if (vgArr != null) List(vgArr.length()) { k -> vgArr.optDouble(k, 0.5).toFloat() } else defaultG.vGuides
        )
    } else GridState()

    val advJ = obj.optJSONObject("advSize")
    val advSettings = if (advJ != null) {
        AdvanceSizeSettings(
            width = advJ.optInt("w", obj.optInt("width", 1280)).coerceIn(1, 8192),
            height = advJ.optInt("h", obj.optInt("height", 1280)).coerceIn(1, 8192),
            dpi = advJ.optDouble("dpi", obj.optDouble("dpi", 72.0)).toFloat().coerceIn(1f, 99999f),
            resample = advJ.optBoolean("res", true),
            methodCode = advJ.optString("met", "auto").ifBlank { "auto" },
            reduceNoisePct = advJ.optInt("nr", 15).coerceIn(0, 100),
            fitKey = advJ.optString("fit", "custom").ifBlank { "custom" }
        )
    } else null

    return ProjectState(
        id = obj.optString("id", "proj"),
        name = obj.optString("name", "Project"),
        width = obj.optInt("width", 1280),
        height = obj.optInt("height", 1280),
        dpi = obj.optDouble("dpi", 72.0).toFloat().coerceIn(1f, 99999f),
        background = bg,
        effects = fx,
        grid = gridState,
        layers = layers,
        updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
        advanceSize = advSettings,
        artboards = parsedArtboards,
        activeArtboardId = parsedActiveAbId,
        layerGroups = parsedGroups,
        colorMode = obj.optString("colMode", "RGB").ifBlank { "RGB" }
    )
}
