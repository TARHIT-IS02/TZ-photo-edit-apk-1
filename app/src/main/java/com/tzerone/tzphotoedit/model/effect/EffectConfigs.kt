package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

enum class StudioTab { THEMES, TEXT, IMAGE, SHAPES, BG, EFFECTS }

enum class GradientDirection { LINEAR_V, LINEAR_H, LINEAR_DIAG, RADIAL }

enum class FillType { COLOR, GRADIENT }

enum class BoundedShapeLabel(val label: String) {
    RECT("Rectangle"),
    OVAL("Circle / Oval"),
    TRI1("Triangle"),
    TRI2("Right Triangle"),
    DIAMOND("Diamond"),
    PENT("Pentagon"),
    HEX("Hexagon"),
    OCT("Octagon"),
    STAR("Star"),
    HEART("Heart"),
    LIGHTNING("Lightning"),
    DROP("Droplet"),
    ARC("Half Arc"),
    ARROW("Arrow"),
    DARROW("Double Arrow"),
    VARROW("Vertical Arrow"),
    BUBBLE1("Speech Bubble"),
    BUBBLE2("Round Bubble"),
    BUBBLE3("Thought Bubble"),
    EXIT("Ribbon / Tag"),
    POST("Signpost"),
    CPOST("Curved Sign"),
    LINE("Line"),
    CUSTOM_PATH("Custom Shape")
}

data class SerializedVectorPath(
    val fillEvenOdd: Boolean = false,
    val commands: String = ""
)

enum class ArrowHeadStyle { NONE, TRIANGLE, STEALTH, CIRCLE, DIAMOND }

enum class BackgroundType { TRANSPARENT, COLOR, GRADIENT, IMAGE }

data class GradientStop(val offset: Float, val color: Int)

data class GradientFill(
    val type: GradientDirection = GradientDirection.LINEAR_V,
    val angle: Float = 180f,
    val stops: List<GradientStop> = listOf(
        GradientStop(0f, Color.parseColor("#99DAFF")),
        GradientStop(1f, Color.parseColor("#008080"))
    ),
    val startX: Float? = null,
    val startY: Float? = null,
    val endX: Float? = null,
    val endY: Float? = null
)

enum class BlurMode(val label: String) {
    NORMAL("Normal Blur"),
    GAUSSIAN("Gaussian Blur"),
    BOX("Box Blur"),
    LENS("Lens Blur"),
    RADIAL("Radial Blur"),
    ZOOM("Zoom Blur")
}

data class BlurConfig(
    val enabled: Boolean = false,
    val mode: BlurMode = BlurMode.NORMAL,
    val radius: Int = 12,
    val intensity: Int = 100,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f
)

enum class ThreeDShadowPreset(val label: String) {
    ATTACHED("Attached"),
    EXTRUDED_PROJECTION("3D Shape"),
    FLOOR_LINE("Floor Line")
}

data class ThreeDShadowConfig(
    val enabled: Boolean = false,
    val opacity: Int = 55,
    val expand: Int = 20,
    val blur: Float = 24f,
    val hardness: Int = 38,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
    val isGradient: Boolean = false,
    val color: Int = Color.argb(210, 20, 24, 33),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_V,
        angle = 180f,
        stops = listOf(
            GradientStop(0f, Color.argb(210, 15, 23, 42)),
            GradientStop(1f, Color.argb(40, 15, 23, 42))
        )
    ),
    val preset: ThreeDShadowPreset = ThreeDShadowPreset.ATTACHED,
    val stretch: Int = 100,
    val colorAuto: Boolean = true,
    val floorScale: Int = 100,
    val floorRotation: Float = 0f,
    val shadowAngle: Float = 236f
)

data class AdvanceSizeSettings(
    val width: Int = 1280,
    val height: Int = 1280,
    val dpi: Float = 72f,
    val resample: Boolean = true,
    val methodCode: String = "auto",
    val reduceNoisePct: Int = 15,
    val fitKey: String = "custom"
)

data class ShadowConfig(
    val enabled: Boolean = false,
    val color: Int = Color.BLACK,
    val blur: Float = 12f,
    val offsetX: Float = 0f,
    val offsetY: Float = 6f,
    val outerGlow: Boolean = false,
    val opacity: Int = 60,
    val isGradient: Boolean = false,
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_H,
        angle = 90f,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#FF512F")),
            GradientStop(1f, Color.parseColor("#DD2476"))
        )
    ),
    val spread: Int = 0
)

data class StrokeConfig(
    val enabled: Boolean = false,
    val color: Int = Color.BLACK,
    val width: Float = 6f,
    val opacity: Int = 100,
    val fillType: FillType = FillType.COLOR,
    val gradient: GradientFill = GradientFill(),
    val blurRadius: Float = 0f,
    val joinStyle: Int = 0, // 0=Round, 1=Bevel, 2=Miter
    val capStyle: Int = -1, // -1=inherit from joinStyle for legacy compatibility; 0=Butt, 1=Round, 2=Square
    val miterLimit: Float = 4f,
    val dashPattern: List<Float> = emptyList(),
    val dashPhase: Float = 0f
) {
    fun resolvedCapStyle(): Int = when {
        capStyle in 0..2 -> capStyle
        joinStyle == 1 -> 0
        joinStyle == 2 -> 2
        else -> 1
    }
}

data class EmbossConfig(
    val enabled: Boolean = false,
    val lightAngle: Int = 45,
    val intensity: Int = 55,
    val ambient: Int = 40,
    val hardness: Int = 55,
    val bevel: Int = 22,
    val simulateLighting: Boolean = true
)

enum class ThreeDViewMode(val label: String) {
    PERSPECTIVE("Perspective"),
    OBLIQUE("Oblique")
}

data class ThreeDConfig(
    val enabled: Boolean = false,
    val viewMode: ThreeDViewMode = ThreeDViewMode.PERSPECTIVE,
    val depth: Int = 14,
    val darken: Int = 45,
    val angle: Int = 135,
    val colorAuto: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#1E293B"),
    val gradient: GradientFill = GradientFill(),
    val simulateLighting: Boolean = false,
    val lightAngle: Int = 45,
    val lightIntensity: Int = 60
)

data class TextBackgroundConfig(
    val enabled: Boolean = false,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#0079FF"),
    val gradient: GradientFill = GradientFill(),
    val padLeft: Float = 24f,
    val padRight: Float = 24f,
    val padTop: Float = 12f,
    val padBottom: Float = 12f,
    val radius: Float = 14f,
    val size: Int = 100
)

data class ReflectionConfig(
    val enabled: Boolean = false,
    val offset: Float = 0f,
    val opacity: Int = 55,
    val stretch: Int = 100,
    val gradient: Int = 75,
    val gradientReverse: Boolean = false
)

enum class LayerBlendMode(val label: String) {
    NORMAL("Normal"),
    DARKEN("Darken"),
    MULTIPLY("Multiply"),
    COLOR_BURN("Color Burn"),
    LIGHTEN("Lighten"),
    SCREEN("Screen"),
    COLOR_DODGE("Color Dodge"),
    ADD("Add"),
    OVERLAY("Overlay"),
    SOFT_LIGHT("Soft Light"),
    HARD_LIGHT("Hard Light"),
    DIFFERENCE("Difference"),
    EXCLUSION("Exclusion"),
    HUE("Hue"),
    SATURATION("Saturation"),
    COLOR("Color"),
    LUMINOSITY("Luminosity")
}

enum class ShiningStyle(val label: String) {
    SWEEP("Gloss Sweep"),
    DUAL_BEAM("Dual Beam"),
    TOP_EDGE_GLEAM("Top Gleam"),
    BOTTOM_EDGE_GLEAM("Bottom Gleam"),
    EDGE_DUAL_STREAK("Chrome Edge"),
    ANAMORPHIC_FLARE("Lens Streak"),
    STARBURST("Star Glint"),
    SATIN_SHEEN("Satin Sheen")
}

data class ShiningConfig(
    val enabled: Boolean = false,
    val style: ShiningStyle = ShiningStyle.SWEEP,
    val colorAuto: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_H,
        angle = 45f,
        stops = listOf(
            GradientStop(0f, Color.WHITE),
            GradientStop(0.5f, Color.parseColor("#A5F3FC")),
            GradientStop(1f, Color.parseColor("#FDE68A"))
        )
    ),
    val angle: Int = 38,
    val intensity: Int = 78,
    val width: Int = 34,
    val softness: Int = 52,
    val position: Int = 50,
    val specularBoost: Int = 58,
    val opacity: Int = 92
)

enum class GlowMode(val label: String) {
    OUTER("Outer"),
    INNER("Inner"),
    BOTH("Both")
}

data class GlowConfig(
    val enabled: Boolean = false,
    val mode: GlowMode = GlowMode.OUTER,
    val colorAuto: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#38BDF8"),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_H,
        angle = 45f,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#38BDF8")),
            GradientStop(0.5f, Color.parseColor("#A855F7")),
            GradientStop(1f, Color.parseColor("#EC4899"))
        )
    ),
    val radius: Float = 26f,
    val spread: Int = 25,
    val intensity: Int = 82,
    val opacity: Int = 90
)

data class RelightConfig(
    val enabled: Boolean = false,
    val keyColor: Int = Color.parseColor("#FFB347"),
    val keyAngle: Int = 35,
    val keyIntensity: Int = 78,
    val fillColor: Int = Color.parseColor("#38BDF8"),
    val fillAngle: Int = 215,
    val fillIntensity: Int = 58,
    val ambientColor: Int = Color.parseColor("#1E1B4B"),
    val ambientStrength: Int = 26,
    val falloff: Int = 52,
    val colorMatch: Int = 62,
    val opacity: Int = 88
)

data class RimLightConfig(
    val enabled: Boolean = false,
    val colorAuto: Boolean = true,
    val fillType: FillType = FillType.COLOR,
    val color: Int = Color.parseColor("#67E8F9"),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.LINEAR_V,
        angle = 135f,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#67E8F9")),
            GradientStop(1f, Color.parseColor("#F472B6"))
        )
    ),
    val angle: Int = 315,
    val width: Int = 28,
    val softness: Int = 36,
    val coverage: Int = 68,
    val intensity: Int = 88,
    val outerHalo: Int = 35,
    val opacity: Int = 95
)

data class ColorGradingConfig(
    val enabled: Boolean = false,
    val shadowHue: Int = 210,
    val shadowSat: Int = 0,
    val shadowLum: Int = 0,
    val midtoneHue: Int = 35,
    val midtoneSat: Int = 0,
    val midtoneLum: Int = 0,
    val highlightHue: Int = 42,
    val highlightSat: Int = 0,
    val highlightLum: Int = 0,
    val balance: Int = 0,
    val blending: Int = 50,
    val temperature: Int = 0,
    val tint: Int = 0,
    val vibrance: Int = 0,
    val fade: Int = 0
) {
    fun hasEffectiveAdjustments(): Boolean =
        enabled && (
            shadowSat != 0 || shadowLum != 0 ||
                midtoneSat != 0 || midtoneLum != 0 ||
                highlightSat != 0 || highlightLum != 0 ||
                temperature != 0 || tint != 0 ||
                vibrance != 0 || fade != 0
            )
}

data class DrawPoint(val x: Float, val y: Float)

data class LayerPaddingConfig(
    val enabled: Boolean = false,
    val locked: Boolean = true,
    val top: Float = 0f,
    val bottom: Float = 0f,
    val left: Float = 0f,
    val right: Float = 0f
) {
    fun hasPadding(): Boolean = enabled && (top > 0.5f || bottom > 0.5f || left > 0.5f || right > 0.5f)
}

enum class MaskOverlayShape(val label: String) {
    RECTANGLE("Rectangle"),
    SQUARE("Square"),
    CIRCLE("Circle"),
    OVAL("Oval"),
    TRIANGLE("Triangle"),
    DIAMOND("Diamond"),
    HEXAGON("Hexagon"),
    STAR("Star"),
    HEART("Heart")
}

data class ShapeMaskConfig(
    val enabled: Boolean = false,
    val shape: MaskOverlayShape = MaskOverlayShape.RECTANGLE,
    val centerX: Float = 0.5f,
    val centerY: Float = 0.5f,
    val widthRatio: Float = 0.72f,
    val heightRatio: Float = 0.72f,
    val cornerRadius: Int = 0,
    val invert: Boolean = false
) {
    fun supportsCornerRadius(): Boolean =
        shape == MaskOverlayShape.RECTANGLE || shape == MaskOverlayShape.SQUARE
}

enum class GradCropMode(val label: String) {
    LINEAR("Linear"),
    MIRRORED("Mirrored"),
    RADIAL("Radial"),
    EDGES("Edges")
}

enum class GradCropCurve(val label: String) {
    LINEAR("Linear"),
    EASE_IN("Ease-In"),
    EASE_OUT("Ease-Out"),
    SMOOTH("Smooth"),
    CUSTOM("Custom")
}

enum class GradCropDirection(val label: String, val angleDeg: Float) {
    TOP("Top", 270f),
    BOTTOM("Bottom", 90f),
    LEFT("Left", 180f),
    RIGHT("Right", 0f),
    TOP_LEFT("Top Left", 225f),
    TOP_RIGHT("Top Right", 315f),
    BOTTOM_LEFT("Bottom Left", 135f),
    BOTTOM_RIGHT("Bottom Right", 45f)
}

enum class GradCropPreset(val label: String) {
    FADE_TOP("Fade Top"),
    FADE_BOTTOM("Fade Bottom"),
    FADE_LEFT("Fade Left"),
    FADE_RIGHT("Fade Right"),
    FADE_BOTH_SIDES("Fade Both Sides"),
    SOFT_VIGNETTE("Soft Vignette"),
    DIAGONAL_FADE("Diagonal Fade")
}

data class GradientCropConfig(
    val enabled: Boolean = false,
    val mode: GradCropMode = GradCropMode.LINEAR,
    val angleDeg: Float = 90f, // 0=Left->Right? Standard screen angle: 0=Right, 90=Bottom, 180=Left, 270=Top
    val inverted: Boolean = false,
    val startPos: Int = 55, // 0..100 (% along fade axis where fade begins)
    val endPos: Int = 100, // 0..100 (% along fade axis where fade ends)
    val feather: Int = 45, // 0..100 transition length %
    val curve: GradCropCurve = GradCropCurve.SMOOTH,
    val bezierX1: Float = 0.42f,
    val bezierY1: Float = 0.0f,
    val bezierX2: Float = 0.58f,
    val bezierY2: Float = 1.0f,
    val startOpacity: Int = 100, // 0..100
    val endOpacity: Int = 0, // 0..100
    val hardness: Int = 0, // 0..100
    val dither: Boolean = true,
    val radialCenterX: Float = 0.5f,
    val radialCenterY: Float = 0.5f,
    val radialInnerRadius: Int = 40, // 0..100
    val radialOuterRadius: Int = 95, // 5..150
    val radialEllipseRatio: Int = 100, // 25..200 (%)
    val radialRotationDeg: Float = 0f,
    val edgeTop: Int = 0, // 0..100
    val edgeBottom: Int = 35, // 0..100
    val edgeLeft: Int = 0, // 0..100
    val edgeRight: Int = 0, // 0..100
    val strength: Int = 100 // 0..100
)

enum class RealisticShadowMode(val label: String) {
    AUTO("Auto"),
    MANUAL("Manual")
}

enum class RealisticShadowPreset(val label: String) {
    SOFT("Soft"),
    HARD("Hard"),
    FLOATING("Floating"),
    CONTACT("Contact"),
    LONG_CAST("Long Cast"),
    STUDIO("Studio"),
    CUSTOM("Custom")
}

enum class RealisticShadowBlendMode(val label: String) {
    MULTIPLY("Multiply"),
    NORMAL("Normal"),
    DARKEN("Darken"),
    SOFT_LIGHT("Soft Light"),
    OVERLAY("Overlay")
}

data class RealisticShadowConfig(
    val enabled: Boolean = false,
    val mode: RealisticShadowMode = RealisticShadowMode.AUTO,
    val preset: RealisticShadowPreset = RealisticShadowPreset.STUDIO,
    val intensity: Int = 78, // 0..100
    val softness: Int = 46, // 0..100
    val angleDeg: Int = 135, // 0..360 light-to-shadow direction
    val spread: Int = 22, // 0..100
    val elevation: Int = 18, // 0..100 distance / elevation
    val contactStrength: Int = 82, // 0..100
    val ambientStrength: Int = 48, // 0..100
    val perspective: Int = 58, // 0..100 ground-plane tilt / flatten
    val groundOffset: Int = 0, // -50..50 (% of height)
    val autoTint: Boolean = true,
    val color: Int = Color.parseColor("#111827"),
    val blendMode: RealisticShadowBlendMode = RealisticShadowBlendMode.MULTIPLY,
    val variationSeed: Int = 1,
    val analysisEpoch: Int = 0
)

data class BezierAnchor(
    val x: Float,
    val y: Float,
    val ctrlInX: Float = x,
    val ctrlInY: Float = y,
    val ctrlOutX: Float = x,
    val ctrlOutY: Float = y
)

data class DrawingStroke(
    val points: List<DrawPoint>,
    val color: Int,
    val width: Float,
    val blur: Float = 0f,
    val dashed: Boolean = false,
    val neon: Boolean = false,
    val fill: Boolean = false,
    val eraser: Boolean = false,
    val presetId: String = "legacy",
    val hardness: Int = 100,
    val opacity: Int = 100,
    val flow: Int = 100,
    val seed: Int = 1
)

