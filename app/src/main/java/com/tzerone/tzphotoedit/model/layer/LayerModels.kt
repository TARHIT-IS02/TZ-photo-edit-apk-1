package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

enum class LayerContainerKind {
    FOLDER,
    GROUP
}

data class LayerGroup(
    val id: String,
    val name: String,
    val parentGroupId: String? = null,
    val expanded: Boolean = true,
    val hidden: Boolean = false,
    val locked: Boolean = false,
    val kind: LayerContainerKind = LayerContainerKind.FOLDER
)

sealed class CanvasLayer {
    abstract val id: String
    abstract val name: String
    abstract val x: Float
    abstract val y: Float
    abstract val width: Float
    abstract val height: Float
    abstract val rotation: Float
    abstract val rotX: Float
    abstract val rotY: Float
    abstract val opacity: Int
    abstract val locked: Boolean
    abstract val hidden: Boolean
    abstract val groupId: String?
    abstract val linkGroupId: String?
    abstract val blendMode: LayerBlendMode

    abstract fun copyBase(
        id: String = this.id,
        name: String = this.name,
        x: Float = this.x,
        y: Float = this.y,
        width: Float = this.width,
        height: Float = this.height,
        rotation: Float = this.rotation,
        rotX: Float = this.rotX,
        rotY: Float = this.rotY,
        opacity: Int = this.opacity,
        locked: Boolean = this.locked,
        hidden: Boolean = this.hidden,
        groupId: String? = this.groupId,
        linkGroupId: String? = this.linkGroupId,
        blendMode: LayerBlendMode = this.blendMode
    ): CanvasLayer
}

data class TextLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 480f,
    override val height: Float = 140f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val text: String = "New Text",
    val fontName: String = "Sans Regular",
    val fontSize: Float = 96f,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strikethrough: Boolean = false,
    val align: Int = 1, // 0=left, 1=center, 2=right
    val letterSpacing: Float = 0f,
    val lineSpacing: Float = 1.15f,
    val curve: Int = 0, // -100..100
    val paddingLeft: Float = 12f,
    val paddingRight: Float = 12f,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = false,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val textureUri: String? = null,
    val fillOpacity: Int = 100,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(enabled = false),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val emboss: EmbossConfig = EmbossConfig(),
    val background: TextBackgroundConfig = TextBackgroundConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val reflection: ReflectionConfig = ReflectionConfig(),
    val shining: ShiningConfig = ShiningConfig(),
    val glow: GlowConfig = GlowConfig(),
    val relight: RelightConfig = RelightConfig(),
    val rimLight: RimLightConfig = RimLightConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val shapeMask: ShapeMaskConfig = ShapeMaskConfig(),
    val boxPadding: LayerPaddingConfig = LayerPaddingConfig(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    ),
    val gradientCrop: GradientCropConfig = GradientCropConfig(),
    val realisticShadow: RealisticShadowConfig = RealisticShadowConfig()
) : CanvasLayer() {
    fun effectiveFillColor(): Int = if (colorEnabled) color else Color.WHITE

    fun effectiveFillType(): FillType = if (colorEnabled) fillType else FillType.COLOR

    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

data class ShapeLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 320f,
    override val height: Float = 320f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val shapeLabel: BoundedShapeLabel = BoundedShapeLabel.RECT,
    val cornerRadius: Int = 0,
    val cornerRadii: List<Float>? = null,
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = false,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val textureUri: String? = null,
    val fillOpacity: Int = 100,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val emboss: EmbossConfig = EmbossConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val shining: ShiningConfig = ShiningConfig(),
    val glow: GlowConfig = GlowConfig(),
    val relight: RelightConfig = RelightConfig(),
    val rimLight: RimLightConfig = RimLightConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val shapeMask: ShapeMaskConfig = ShapeMaskConfig(),
    val boxPadding: LayerPaddingConfig = LayerPaddingConfig(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    ),
    val customVectorPath: SerializedVectorPath? = null,
    val gradientCrop: GradientCropConfig = GradientCropConfig(),
    val realisticShadow: RealisticShadowConfig = RealisticShadowConfig()
) : CanvasLayer() {
    fun effectiveFillColor(): Int = if (colorEnabled) color else 0xFFFFFFFF.toInt()

    fun effectiveFillType(): FillType = if (colorEnabled) fillType else FillType.COLOR

    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

data class BezierLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 640f,
    override val height: Float = 640f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val anchors: List<BezierAnchor> = emptyList(),
    val closed: Boolean = false,
    val fillEnabled: Boolean = false,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val stroke: StrokeConfig = StrokeConfig(enabled = true, color = Color.BLACK, width = 8f),
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

data class ArrowLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float = 520f,
    override val height: Float = 64f,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val startStyle: ArrowHeadStyle = ArrowHeadStyle.NONE,
    val endStyle: ArrowHeadStyle = ArrowHeadStyle.TRIANGLE,
    val headSize: Float = 48f,
    val stemWidth: Float = 18f,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

data class DrawingLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float,
    override val height: Float,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val sourceWidth: Float,
    val sourceHeight: Float,
    val strokes: List<DrawingStroke>,
    val shadow: ShadowConfig = ShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

data class ImageLayer(
    override val id: String,
    override val name: String,
    override val x: Float,
    override val y: Float,
    override val width: Float,
    override val height: Float,
    override val rotation: Float = 0f,
    override val rotX: Float = 0f,
    override val rotY: Float = 0f,
    override val opacity: Int = 100,
    override val locked: Boolean = false,
    override val hidden: Boolean = false,
    override val groupId: String? = null,
    override val linkGroupId: String? = null,
    override val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val uriString: String = "",
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val circularCrop: Boolean = false,
    val cornerRadii: List<Float> = listOf(0f, 0f, 0f, 0f),
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val colorOverlayEnabled: Boolean = false,
    val colorOverlayFillType: FillType = FillType.COLOR,
    val colorOverlay: Int = Color.RED,
    val colorOverlayGradient: GradientFill = GradientFill(),
    val removeColorEnabled: Boolean = false,
    val removeColorTarget: Int = Color.WHITE,
    val removeColorTolerance: Int = 25,
    val removeColorSmoothEdges: Int = 0,
    val removeColorAdditional: List<Int> = emptyList(),
    val brightness: Int = 0,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val hue: Int = 0,
    val details: Int = 0,
    val grain: Int = 0,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false, color = Color.BLACK, blur = 8f, offsetX = 3f, offsetY = 3f),
    val blur: BlurConfig = BlurConfig(),
    val emboss: EmbossConfig = EmbossConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val reflection: ReflectionConfig = ReflectionConfig(),
    val shining: ShiningConfig = ShiningConfig(),
    val glow: GlowConfig = GlowConfig(),
    val relight: RelightConfig = RelightConfig(),
    val rimLight: RimLightConfig = RimLightConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val eraserStrokes: List<DrawingStroke> = emptyList(),
    val maskEnabled: Boolean = false,
    val maskInvert: Boolean = false,
    val maskPoints: List<DrawPoint> = emptyList(),
    val shapeMask: ShapeMaskConfig = ShapeMaskConfig(),
    val boxPadding: LayerPaddingConfig = LayerPaddingConfig(),
    val perspectiveEnabled: Boolean = false,
    val perspectivePoints: List<DrawPoint> = listOf(
        DrawPoint(0f, 0f), DrawPoint(1f, 0f), DrawPoint(1f, 1f), DrawPoint(0f, 1f)
    ),
    val cropOriginalUri: String? = null,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val cropStraightenAngle: Float = 0f,
    val cropFlipH: Boolean = false,
    val cropFlipV: Boolean = false,
    val gradientCrop: GradientCropConfig = GradientCropConfig(),
    val realisticShadow: RealisticShadowConfig = RealisticShadowConfig()
) : CanvasLayer() {
    override fun copyBase(
        id: String, name: String, x: Float, y: Float, width: Float, height: Float,
        rotation: Float, rotX: Float, rotY: Float, opacity: Int, locked: Boolean, hidden: Boolean, groupId: String?, linkGroupId: String?, blendMode: LayerBlendMode
    ) = copy(id = id, name = name, x = x, y = y, width = width, height = height,
        rotation = rotation, rotX = rotX, rotY = rotY, opacity = opacity, locked = locked, hidden = hidden, groupId = groupId, linkGroupId = linkGroupId, blendMode = blendMode)
}

