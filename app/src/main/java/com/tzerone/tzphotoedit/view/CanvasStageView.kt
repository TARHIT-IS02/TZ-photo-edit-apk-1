package com.tzerone.tzphotoedit.view

import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CropBounds
import com.tzerone.tzphotoedit.engine.CropHandle
import com.tzerone.tzphotoedit.engine.CropZoomMath
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.render.PerfTrace
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

class CanvasStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class BrushConfig(
        var color: Int = Color.parseColor("#FF3B30"),
        var width: Float = 30f,
        var blur: Float = 0f,
        var dashed: Boolean = false,
        var neon: Boolean = false,
        var fill: Boolean = false,
        var eraser: Boolean = false,
        var presetId: String = "hard",
        var hardness: Int = 70,
        var opacity: Int = 100,
        var flow: Int = 100
    )

    enum class StageToolMode {
        NORMAL,
        DRAW,
        PERSPECTIVE,
        MASK,
        SHAPE_MASK,
        BEZIER,
        BITMAP_ERASER,
        EYEDROPPER,
        CROP,
        WARP,
        CUTOUT,
        RETOUCH,
        SHADOW_OFFSET,
        SHAPE_BUILDER,
        SHAPER,
        SELECT_ARTBOARD,
        GRAD_CROP,
        REALISTIC_SHADOW
    }

    enum class ShadowDragTarget {
        NONE,
        DROP_SHADOW,
        INNER_SHADOW
    }

    data class WarpCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    data class CutoutCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    enum class CropTarget {
        IMAGE_LAYER,
        CANVAS
    }

    var suppressNextAutoFit: Boolean = false

    var project: ProjectState = ProjectState(id = "init")
        set(value) {
            val projectIdChanged = field.id != value.id
            val countChanged = field.effectiveArtboards().size != value.effectiveArtboards().size
            val activeChanged = field.activeArtboardId != value.activeArtboardId
            val dimsChanged = field.width != value.width || field.height != value.height
            field = value
            if (projectIdChanged || countChanged || dimsChanged) {
                clearDragBoundsCache()
                activeSmartGuides = emptyList()
                activeSmartSpacingGuides = emptyList()
            }
            if (toolMode == StageToolMode.EYEDROPPER) {
                eyedropperBitmapDirty = true
                if (!eyedropperDragging) {
                    prewarmEyedropperBitmapAsync()
                }
            }
            val allowAutoFit = autoFit && !suppressNextAutoFit &&
                activePointers.isEmpty() &&
                dragMode != DragMode.MOVE_ARTBOARD &&
                dragMode != DragMode.RESIZE_ARTBOARD
            suppressNextAutoFit = false
            val shouldFitForChange = projectIdChanged || countChanged || (dimsChanged && !activeChanged && toolMode != StageToolMode.SELECT_ARTBOARD)
            if (shouldFitForChange && allowAutoFit && width > 0 && height > 0) {
                fitToScreen()
            } else {
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var grid: GridState = GridState()
        set(value) {
            field = value
            notifyViewportOrGridChanged()
            invalidate()
        }

    var advancedGridTool: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                }
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var isDarkTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                workspaceDotsPaintCache = null
                invalidate()
            }
        }

    var gridEditMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                selectedGuideIndex = -1
            } else if (selectedGuideIndex < 0) {
                if (grid.hGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = true
                    selectedGuideIndex = 0
                } else if (grid.vGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = false
                    selectedGuideIndex = 0
                }
            }
            invalidate()
        }
    var selectedGuideIsHorizontal: Boolean = true
    var selectedGuideIndex: Int = -1
    var onGridChanged: ((GridState) -> Unit)? = null
    var onGuideSelected: ((Boolean, Int, Float) -> Unit)? = null

    var selectedLayerId: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var selectedLayerIds: Set<String> = emptySet()
        set(value) {
            field = value
            invalidate()
        }

    var dragToSelectEnabled: Boolean = true
    var rotationSnapEnabled: Boolean = true
    var lockLayerSelectionOnCanvas: Boolean = false

    internal var lastTouchProjX: Float = 0f
    internal var lastTouchProjY: Float = 0f
    internal var lastTouchViewX: Float = 0f
    internal var lastTouchViewY: Float = 0f
    internal var moveAnchorProjX: Float = 0f
    internal var moveAnchorProjY: Float = 0f
    internal var pendingContextMenuRunnable: Runnable? = null
    internal var doubleTapConsumedGesture: Boolean = false
    internal var pendingMultiTapSingleId: String? = null
    internal var activeArtboardContainedIds: Set<String>? = null

    internal fun moveTouchSlopPx(): Float {
        return max(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dpPx(8f))
    }

    internal fun cancelPendingContextMenu() {
        pendingContextMenuRunnable?.let { removeCallbacks(it) }
        pendingContextMenuRunnable = null
    }

    internal fun scheduleContextMenuHold() {
        cancelPendingContextMenu()
        if (toolMode == StageToolMode.NORMAL && !zoomModeEnabled) {
            val ctxRunnable = Runnable {
                pendingContextMenuRunnable = null
                val movedDist = hypot(lastTouchViewX - touchStartViewX, lastTouchViewY - touchStartViewY)
                if (toolMode != StageToolMode.NORMAL || zoomModeEnabled) return@Runnable
                if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return@Runnable
                if (dragSlopPassed || movedDist >= dpPx(4f) || dragMode != DragMode.MOVE) return@Runnable
                if (activeSelectionHandle != LayerTransformMath.StageHandleHit.NONE) return@Runnable
                val (px, py) = viewToProject(touchStartViewX, touchStartViewY)
                val hit = hitTestLayer(px, py) ?: return@Runnable
                val gMap = project.groupMap()
                if (project.isLayerEffectivelyHidden(hit, gMap)) return@Runnable
                val isCurrentSel = (selectedLayerIds.size >= 2 && hit.id in selectedLayerIds) ||
                    (selectedLayerIds.size <= 1 && hit.id == selectedLayerId)
                if (lockLayerSelectionOnCanvas && !isCurrentSel) return@Runnable
                cancelSingleFingerInteractions()
                if (!lockLayerSelectionOnCanvas && !(selectedLayerIds.size >= 2 && hit.id in selectedLayerIds)) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                }
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                invalidate()
                onLayerLongPressContextMenu?.invoke(touchStartViewX, touchStartViewY)
            }
            pendingContextMenuRunnable = ctxRunnable
            postDelayed(ctxRunnable, 400L)
        }
    }

    var activeTextToolEditing: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var zoomModeEnabled: Boolean = false
        set(value) {
            field = value
            notifyZoomChanged()
            invalidate()
        }

    var artboardTransformUnlocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var activeEnteredGroupId: String? = null
    var onEnteredGroupChanged: ((String?) -> Unit)? = null
    var onLayerLongPressContextMenu: ((Float, Float) -> Unit)? = null

    var toolMode: StageToolMode = StageToolMode.NORMAL
        set(value) {
            val prev = field
            field = value
            if (prev != value &&
                value != StageToolMode.DRAW &&
                value != StageToolMode.BITMAP_ERASER &&
                value != StageToolMode.WARP &&
                value != StageToolMode.CUTOUT &&
                value != StageToolMode.RETOUCH
            ) {
                brushIndicatorPt = null
                brushPinLabel = null
            }
            if (value != StageToolMode.DRAW) {
                activeDrawPoints.clear()
                drawLastPt = null
            }
            if (value != StageToolMode.BITMAP_ERASER) {
                activeEraserPoints.clear()
                eraserLastLayerPt = null
                eraserStrokeAdded = false
            }
            if (value == StageToolMode.EYEDROPPER && prev != StageToolMode.EYEDROPPER) {
                prewarmEyedropperBitmapAsync()
            } else if (value != StageToolMode.EYEDROPPER) {
                eyedropperSnapshotGen++
                eyedropperX = Float.NaN
                eyedropperY = Float.NaN
                eyedropperDragging = false
                eyedropperBitmapDirty = false
                eyedropperBitmap?.recycle()
                eyedropperBitmap = null
            }
            if (value != StageToolMode.CROP) {
                activeCropHandle = CropHandle.NONE
            }
            if (value != StageToolMode.WARP) {
                warpActiveVertex = -1
                warpLastBmpPt = null
            }
            if (value != StageToolMode.CUTOUT) {
                cutoutPolyPts.clear()
                cutoutDragStartBmp = null
                cutoutDragCurBmp = null
                cutoutLastBrushBmp = null
                colorRangeLoupeActive = false
            }
            if (value != StageToolMode.RETOUCH) {
                retouchLastBmpPt = null
            }
            if (value != StageToolMode.SHADOW_OFFSET) {
                shadowDragging = false
            }
            if (value != StageToolMode.SHAPE_BUILDER) {
                shapeBuilderSession?.highlightedCellIds?.clear()
                shapeBuilderSession?.dragTrailPoints?.clear()
            }
            if (value != StageToolMode.SHAPER) {
                shaperStrokePoints.clear()
            }
            if (value != StageToolMode.SELECT_ARTBOARD) {
                activeArtboardDragId = null
                artboardTransformUnlocked = false
            } else if (prev != value) {
                artboardTransformUnlocked = false
            }
            if (value != StageToolMode.BEZIER) {
                activeVertexIndex = -1
                activeShapeSubpathIdx = 0
                activeBezierPart = 0
            }
            invalidate()
        }

    var bezierActionMode: Int = 0 // 0 = Add Point, 1 = Edit/Drag Point, 2 = Move Shape
    internal val shaperStrokePoints: MutableList<PointF> = ArrayList()
    var shaperActiveFillColor: Int = Color.WHITE
    var onShaperStrokeFinished: ((List<PointF>) -> Unit)? = null
    var bezierStraightLineMode: Boolean = false
    var bezierSymmetricHandles: Boolean = false
    var onShapeNodeSelectionChanged: ((Int, Int) -> Unit)? = null
    var onShapeMaskChanged: ((com.tzerone.tzphotoedit.model.ShapeMaskConfig) -> Unit)? = null
    internal var shapeMaskDragPart: Int = 0 // 0=none, 1=TL, 2=TR, 3=BR, 4=BL, 5=move
    internal var shapeMaskStartNormX: Float = 0f
    internal var shapeMaskStartNormY: Float = 0f
    internal var shapeMaskOrigCfg: com.tzerone.tzphotoedit.model.ShapeMaskConfig? = null
    internal var shapeMaskSnapshotSent: Boolean = false
    val imageEraserConfig = BrushConfig(
        color = Color.WHITE,
        width = 30f,
        eraser = true,
        presetId = "hard",
        hardness = 70,
        opacity = 100,
        flow = 100
    )
    var bitmapEraserWidth: Float
        get() = imageEraserConfig.width
        set(value) {
            imageEraserConfig.width = value
        }

    var warpMode: WarpEngine.WarpMode = WarpEngine.WarpMode.BRUSH
    var warpSize: Float = 160f
    var warpStrength: Int = 50
    var warpOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    internal var warpTargetLayerId: String? = null
    internal var warpSession: WarpEngine.WarpSession? = null
    internal val warpJobGen = AtomicInteger(0)
    internal var warpActiveVertex: Int = -1
    internal var warpLastBmpPt: PointF? = null
    internal var warpHasChanges: Boolean = false

    var cutoutMode: CutoutEngine.CutoutMode = CutoutEngine.CutoutMode.LASSO
    var cutoutOp: CutoutEngine.SelectionOp = CutoutEngine.SelectionOp.NEW
    var cutoutTolerance: Int = 36
    var cutoutBrushRadius: Float = 36f
    var cutoutBrushHardness: Int = 80
    var cutoutLiveBgRemoval: Boolean = false
    @Volatile
    var isAutoBgRunning: Boolean = false
        internal set
    var cutoutFeather: Int = 0
    var cutoutExpand: Int = 0
    var cutoutSmooth: Int = 0
    var cutoutContrast: Int = 0
    var cutoutOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var onCutoutStateChanged: ((Boolean, Boolean) -> Unit)? = null
    var onCutoutSessionReady: (() -> Unit)? = null
    var onPolygonPointsChanged: ((Int) -> Unit)? = null
    var cutoutHighContrastAnts: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    internal var cutoutTargetLayerId: String? = null
    internal var cutoutSession: CutoutEngine.CutoutSession? = null
    internal val cutoutPolyPts = mutableListOf<PointF>()
    internal var cutoutDragStartBmp: PointF? = null
    internal var cutoutDragCurBmp: PointF? = null
    internal var cutoutLastBrushBmp: PointF? = null
    internal var colorRangeLoupeActive: Boolean = false
    internal var colorRangeTouchViewX: Float = 0f
    internal var colorRangeTouchViewY: Float = 0f
    internal var colorRangeSampleBmpX: Int = 0
    internal var colorRangeSampleBmpY: Int = 0
    internal var colorRangeSampledColor: Int = Color.TRANSPARENT
    internal var lastColorRangeX: Int = -1
    internal var lastColorRangeY: Int = -1
    internal var lastColorRangeOp: CutoutEngine.SelectionOp = CutoutEngine.SelectionOp.NEW
    internal var lastColorRangeBaseMask: ByteArray? = null
    internal var cutoutAntsPhase: Float = 0f
    internal val cutoutJobGen = AtomicInteger(0)
    internal val cutoutUndoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    internal val cutoutRedoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    internal var cutoutAntsRunning = false
    internal val cutoutAntsRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow ||
                toolMode != StageToolMode.CUTOUT ||
                (cutoutSession?.hasMask != true && cutoutPolyPts.isEmpty() && cutoutDragStartBmp == null)
            ) {
                cutoutAntsRunning = false
                return
            }
            cutoutAntsPhase = (cutoutAntsPhase + 1.25f) % 28f
            invalidate()
            postDelayed(this, 45L)
        }
    }

    var retouchMode: RetouchEngine.RetouchMode = RetouchEngine.RetouchMode.DODGE
    var retouchSize: Float = 60f
    var retouchStrength: Int = 55
    var retouchOpacity: Int = 100
    var retouchOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    internal var retouchTargetLayerId: String? = null
    internal var retouchSession: RetouchEngine.RetouchSession? = null
    internal val retouchJobGen = AtomicInteger(0)
    internal var retouchLastBmpPt: PointF? = null
    internal var retouchDirtyBounds: RectF? = null

    val brushConfig = BrushConfig()
    internal val pendingStrokes = mutableListOf<DrawingStroke>()
    internal val activeDrawPoints = mutableListOf<DrawPoint>()
    internal val activeEraserPoints = mutableListOf<DrawPoint>()
    internal var liveDrawBitmap: Bitmap? = null
    internal var liveDrawScale: Float = 1f
    internal var liveDrawOriginX: Float = 0f
    internal var liveDrawOriginY: Float = 0f
    internal var liveDrawWorldW: Float = 1280f
    internal var liveDrawWorldH: Float = 1280f
    internal var liveDrawStampCounter: Int = 1
    internal var currentStrokeSeed: Int = 1
    internal var currentEraserSeed: Int = 1
    internal var eraserLastLayerPt: DrawPoint? = null
    internal var drawLastPt: DrawPoint? = null
    internal var brushIndicatorPt: DrawPoint? = null
    internal var brushPinLabel: String? = null

    internal var activeSmartGuides: List<LayerTransformMath.SmartGuideLine> = emptyList()
    internal var activeSmartSpacingGuides: List<LayerTransformMath.SmartSpacingGuide> = emptyList()
    internal var sizeSnapMatchedW: Boolean = false
    internal var sizeSnapMatchedH: Boolean = false
    internal var sizeSnapRefWBounds: LayerTransformMath.LayerBounds? = null
    internal var sizeSnapRefHBounds: LayerTransformMath.LayerBounds? = null

    internal var activePerspectiveIndex = -1
    internal var activeShapeSubpathIdx = 0
    internal var activeVertexIndex = -1
    internal var activeBezierPart = 0 // 0 = anchor, 1 = ctrlIn, 2 = ctrlOut, 3 = moveShape
    internal var bezierMoveStartProjX = 0f
    internal var bezierMoveStartProjY = 0f
    internal var bezierMoveOrigX = 0f
    internal var bezierMoveOrigY = 0f
    internal var bezierSnapshotSent = false
    internal var bezierClosingCandidate = false
    internal var bezierTouchDownViewX = 0f
    internal var bezierTouchDownViewY = 0f
    internal var eyedropperX = Float.NaN
    internal var eyedropperY = Float.NaN
    internal var eyedropperColor = Color.WHITE
    internal var eyedropperDragging = false
    internal var eyedropperBitmapDirty = false
    internal var eyedropperBitmap: Bitmap? = null
    internal var eyedropperSnapshotGen = 0
    internal var eyedropperWorldX = 0f
    internal var eyedropperWorldY = 0f
    internal var eyedropperWorldW = 1f
    internal var eyedropperWorldH = 1f

    internal var dragBoundsCacheLayerId: String? = null
    internal var dragBoundsCacheArtboardId: String? = null
    internal var dragBoundsCacheSnapLayers = false
    internal var dragBoundsCacheSnapArtboards = false
    internal var dragBoundsCacheExcludeActiveAb = false
    internal var dragBoundsCacheWorld: List<LayerTransformMath.LayerBounds>? = null
    internal var dragBoundsCacheRel: List<LayerTransformMath.LayerBounds>? = null

    internal fun clearDragBoundsCache() {
        dragBoundsCacheLayerId = null
        dragBoundsCacheArtboardId = null
        dragBoundsCacheWorld = null
        dragBoundsCacheRel = null
    }

    internal var cachedCropPreviewProj: ProjectState? = null
    internal var cachedCropPreviewTarget: CropTarget? = null
    internal var cachedCropPreviewSelectedId: String? = null
    internal var cachedCropPreviewAngle: Float = Float.NaN
    internal var cachedCropFullAb: ArtboardState? = null
    internal var cachedCropCanvasMetrics: FloatArray? = null
    internal var cachedCropRenderBase: ProjectState? = null
    internal var cachedCropBgOnlyProj: ProjectState? = null
    internal var cachedCropLayersProj: ProjectState? = null
    internal var cachedCropPrevAngle: Float = 0f

    internal fun clearCropPreviewCache() {
        cachedCropPreviewProj = null
        cachedCropPreviewTarget = null
        cachedCropPreviewSelectedId = null
        cachedCropPreviewAngle = Float.NaN
        cachedCropFullAb = null
        cachedCropCanvasMetrics = null
        cachedCropRenderBase = null
        cachedCropBgOnlyProj = null
        cachedCropLayersProj = null
        cachedCropPrevAngle = 0f
    }

    var shadowDragTarget: ShadowDragTarget = ShadowDragTarget.NONE
    var onShadowOffsetChanged: ((Float, Float) -> Unit)? = null
    internal var shadowDragging = false
    internal var shadowOrigOffsetX = 0f
    internal var shadowOrigOffsetY = 0f

    var onGradCropChanged: ((com.tzerone.tzphotoedit.model.GradientCropConfig) -> Unit)? = null
    internal var gradCropActiveHandle = 0 // 0=none, 1=start, 2=end
    internal var gradCropOrigHandles: com.tzerone.tzphotoedit.engine.GradCropHandles? = null
    internal var gradCropSnapshotSent = false
    internal var gradCropLastSnappedDeg: Float? = null

    var onRealisticShadowLightChanged: ((Int, Int) -> Unit)? = null
    internal var realisticLightDragging = false
    internal var realisticLightSnapshotSent = false

    var onLayerSelected: ((String?) -> Unit)? = null
    var onMultiLayerSelected: ((Set<String>) -> Unit)? = null
    var onMultiLayersMoved: ((Map<String, Pair<Float, Float>>) -> Unit)? = null
    var onMultiLayersTransformed: ((List<CanvasLayer>) -> Unit)? = null
    var onArtboardSelected: ((String) -> Unit)? = null
    var onArtboardMoved: ((String, Float, Float, Set<String>?) -> Unit)? = null
    var onArtboardBoundsChanged: ((String, Float, Float, Int, Int) -> Unit)? = null
    var onShapeBuilderStateChanged: (() -> Unit)? = null
    var onBeforeTransform: (() -> Unit)? = null
    var onLayerTransform: ((CanvasLayer) -> Unit)? = null
    var onTransformEnd: (() -> Unit)? = null
    var onDoubleTapText: ((TextLayer) -> Unit)? = null
    var onDrawStrokeCountChanged: ((Int) -> Unit)? = null
    var onEyedropperColor: ((Int) -> Unit)? = null
    var onEyedropperCommit: ((Int) -> Unit)? = null
    var onEyedropperSampled: ((Float, Float, Int) -> Unit)? = null
    var onEyedropperStyleSampled: ((EyedropperStateLogic.SampledStyle) -> Unit)? = null
    var onEyedropperStyleCommit: ((EyedropperStateLogic.SampledStyle) -> Unit)? = null
    var onZoomChanged: ((Int, Boolean) -> Unit)? = null
    var onViewportOrGridChanged: (() -> Unit)? = null
    var onActiveSnapGuidesChanged: ((Float?, Float?) -> Unit)? = null
    var onDrawingActiveChanged: ((Boolean) -> Unit)? = null

    internal var shapeBuilderSession: VectorBooleanEngine.ShapeBuilderSession? = null
    internal var sbLastProjX: Float = 0f
    internal var sbLastProjY: Float = 0f
    internal var marqueeRect: RectF? = null
    internal var multiMoveOrigins: Map<String, Pair<Float, Float>> = emptyMap()
    internal var multiTransformOrigins: List<MultiSelectAndArtboardMath.LayerOriginSnapshot> = emptyList()
    internal var multiGroupCx: Float = 0f
    internal var multiGroupCy: Float = 0f
    internal var multiGroupOrigCx: Float = 0f
    internal var multiGroupOrigCy: Float = 0f
    internal var multiGroupOrigW: Float = 0f
    internal var multiGroupOrigH: Float = 0f
    internal var multiGroupActiveW: Float = 0f
    internal var multiGroupActiveH: Float = 0f
    internal var multiGroupPreviewRot: Float = 0f
    internal var multiRotateSnappedDeg: Float? = null
    internal var singleRotateSnappedDeg: Float? = null
    internal var lastRotateSnapDeg: Float? = null
    internal var multiOriginRotations: List<Float> = emptyList()
    internal var multiScaleAnchorX: Float = 0f
    internal var multiScaleAnchorY: Float = 0f
    internal var multiScaleEdgeMode: Int = 0 // 0 = uniform corner, 1 = horiz edge, 2 = vert edge
    internal var multiPadOrigins: Map<String, com.tzerone.tzphotoedit.model.LayerPaddingConfig?> = emptyMap()
    internal var activeArtboardDragId: String? = null
    internal var activeArtboardCorner: MultiSelectAndArtboardMath.ArtboardResizeCorner? = null
    internal var origArtboardX: Float = 0f
    internal var origArtboardY: Float = 0f
    internal var origArtboardW: Int = 0
    internal var origArtboardH: Int = 0
    internal var artboardDragFrozen: Boolean = false
    internal var artboardDragStageLeft: Float = 0f
    internal var artboardDragStageTop: Float = 0f
    internal var artboardDragBaseScale: Float = 1f

    var zoom: Float = 1f
        internal set
    var panX: Float = 0f
        internal set
    var panY: Float = 0f
        internal set
    var autoFit: Boolean = true
        internal set

    var cropTarget: CropTarget = CropTarget.CANVAS
        internal set
    var cropRect: RectF = RectF(0f, 0f, 1280f, 1280f)
        internal set
    var cropAspectRatio: Float? = null
        internal set
    var cropManualMode: Boolean = true
        internal set
    var straightenAngle: Float = 0f
        internal set

    internal var activeCropHandle = CropHandle.NONE
    internal var cropDragStartX = 0f
    internal var cropDragStartY = 0f
    internal var cropRectStart = CropBounds(0f, 0f, 1280f, 1280f)
    internal var hasManualCropSelection = false
    internal var cropDraggingNewRect = false
    internal val artboardTitleHitRects = ArrayList<Pair<String, RectF>>(8)
    internal var pendingTitleArtboardId: String? = null
    internal var pendingTitleDownX = 0f
    internal var pendingTitleDownY = 0f

    internal val activePointers = LinkedHashMap<Int, Pair<Float, Float>>()
    internal var gestureActive = false
    internal var gestureWaitingAllUp = false
    internal var gesturePid0 = -1
    internal var gesturePid1 = -1
    internal var gestureInitialDist = 1f
    internal var gestureInitialZoom = 1f
    internal var gestureInitialPanX = 0f
    internal var gestureInitialPanY = 0f
    internal var gestureStartMidX = 0f
    internal var gestureStartMidY = 0f
    internal var gestureAnchorImgX = 0f
    internal var gestureAnchorImgY = 0f
    internal var gesturePrevDist = 1f
    internal var gesturePrevMidX = 0f
    internal var gesturePrevMidY = 0f
    internal var lastNotifiedZoomPct: Int = -1
    internal var lastNotifiedZoomVisible: Boolean? = null

    internal var baseScale = 1f
    internal var stageLeft = 0f
    internal var stageTop = 0f

    internal enum class DragMode {
        NONE, MOVE, RESIZE_CORNER, RESIZE_LEFT, RESIZE_RIGHT, RESIZE_TOP, RESIZE_BOTTOM, ROTATE,
        PAN, MOVE_GUIDE, MARQUEE, MOVE_ARTBOARD, RESIZE_ARTBOARD,
        MULTI_RESIZE_CORNER, MULTI_ROTATE
    }

    internal var dragMode = DragMode.NONE
    internal var activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    internal var emptyTapPending = false
    internal var dragSnapshotSent = false
    internal var dragSlopPassed = false
    internal var touchStartViewX = 0f
    internal var touchStartViewY = 0f
    internal var touchStartProjX = 0f
    internal var touchStartProjY = 0f
    internal var lastTouchX = 0f
    internal var lastTouchY = 0f
    internal var cutoutPendingTap = false
    internal var cutoutTapStartViewX = 0f
    internal var cutoutTapStartViewY = 0f
    internal var cutoutBrushMoved = false
    internal var retouchStartViewX = 0f
    internal var retouchStartViewY = 0f
    internal var retouchMoved = false
    internal var origLayerX = 0f
    internal var origLayerY = 0f
    internal var origLayerW = 0f
    internal var origLayerH = 0f
    internal var origRot = 0f
    internal var origFontSize = 0f
    internal var origAspect = 1f
    internal var origLocalX = 1f
    internal var origLocalY = 1f
    internal var origTouchAngleDeg = 0f
    internal var origHandleEdgeOffsetX = 0f
    internal var origHandleEdgeOffsetY = 0f
    internal var origPadConfig: com.tzerone.tzphotoedit.model.LayerPaddingConfig? = null
    internal var origBoxL = 0f
    internal var origBoxT = 0f
    internal var origBoxR = 0f
    internal var origBoxB = 0f
    internal var origTextPadL = 12f
    internal var origTextPadR = 12f
    internal val tempPath = Path()
    internal val tempStageRect = RectF()
    internal val tempStageRadii8 = FloatArray(8)
    internal val tempOverrideBitmaps = HashMap<String, Bitmap>(2)
    internal val tempOverrideSizes = HashMap<String, Pair<Float, Float>>(2)
    internal val tempOverrideRotations = HashMap<String, Float>(2)
    internal val tempEffHiddenIds = HashSet<String>(16)
    internal val tempHitQuadXY = FloatArray(8)
    internal val tempSelectableLayers = ArrayList<CanvasLayer>(32)
    internal val tempTitleHitRectsForMath = ArrayList<Pair<String, MultiSelectAndArtboardMath.BoundsRect>>(8)
    internal var lastEraserUpdateMs: Long = 0L
    internal var eraserStrokeAdded = false
    internal val overlayRenderer = StageOverlayRenderer()
    internal val asyncFrameListener: () -> Unit = { postInvalidateOnAnimation() }

    internal val checkerPaint: Paint by lazy {
        val tile = 32
        val half = tile / 2
        val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val light = Paint().apply { color = Color.parseColor("#FFFFFF") }
        val dark = Paint().apply { color = Color.parseColor("#D9D9D9") }
        c.drawRect(0f, 0f, half.toFloat(), half.toFloat(), light)
        c.drawRect(half.toFloat(), 0f, tile.toFloat(), half.toFloat(), dark)
        c.drawRect(0f, half.toFloat(), half.toFloat(), tile.toFloat(), dark)
        c.drawRect(half.toFloat(), half.toFloat(), tile.toFloat(), tile.toFloat(), light)
        Paint().apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    internal var workspaceDotsPaintCache: Paint? = null
    internal fun getWorkspaceDotsPaint(): Paint = getWorkspaceDotsPaintImpl()
    internal val loupeDrawer: PixelLoupeDrawer by lazy {
        PixelLoupeDrawer(resources.displayMetrics.density)
    }
    internal val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.parseColor("#B4B4B4")
    }

    internal val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            cancelPendingContextMenu()
            if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return false
            if (zoomModeEnabled) {
                doubleTapConsumedGesture = true
                cancelSingleFingerInteractions()
                resetZoomToFit()
                return true
            }
            if (toolMode != StageToolMode.NORMAL || lockLayerSelectionOnCanvas) return false
            val (px, py) = viewToProject(e.x, e.y)
            val hit = hitTestLayer(px, py) ?: return false
            doubleTapConsumedGesture = true
            cancelSingleFingerInteractions()
            val gMap = project.groupMap()
            if (hit.groupId != null && hit.groupId in gMap) {
                val targetGroupId = hit.groupId
                if (activeEnteredGroupId != targetGroupId) {
                    activeEnteredGroupId = targetGroupId
                    selectedLayerIds = emptySet()
                    onEnteredGroupChanged?.invoke(targetGroupId)
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                    return true
                }
            }
            if (hit is TextLayer && !project.isLayerEffectivelyLocked(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                }
                onDoubleTapText?.invoke(hit)
                return true
            }
            if (!project.isLayerEffectivelyHidden(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                }
            }
            return true
        }
    })

    init {
        gestureDetector.setIsLongpressEnabled(false)
    }

    internal fun dpPx(dpVal: Float): Float = dpPxImpl(dpVal)
    internal fun uiDensityScale(): Float = uiDensityScaleImpl()
    override fun onAttachedToWindow() { super.onAttachedToWindow(); onAttachedToWindowImpl() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); onDetachedFromWindowImpl() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); onWindowVisibilityChangedImpl(visibility) }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); onSizeChangedImpl(w, h, oldw, oldh) }
    fun getViewportMetrics(): FloatArray = getViewportMetricsImpl()
    fun computeSelectionViewBoundsRect(): RectF? = computeSelectionViewBoundsRectImpl()
    internal fun notifyViewportOrGridChanged() = notifyViewportOrGridChangedImpl()
    internal fun notifyZoomChanged() = notifyZoomChangedImpl()
    internal fun computeFitScale(vw: Float, vh: Float): Float = computeFitScaleImpl(vw, vh)
    internal fun computePanWorkspaceExtent(): Pair<Float, Float> = computePanWorkspaceExtentImpl()
    internal fun clampPan() = clampPanImpl()
    fun fitToScreen() = fitToScreenImpl()
    fun zoomAt(viewX: Float, viewY: Float, targetZoom: Float) = zoomAtImpl(viewX, viewY, targetZoom)
    fun zoomIn() = zoomInImpl()
    fun zoomOut() = zoomOutImpl()
    fun zoomTo100() = zoomTo100Impl()
    fun resetZoomToFit() = resetZoomToFitImpl()
    fun resetZoom() = resetZoomImpl()
    fun resetViewportAndTransientState(fitToCanvas: Boolean = true) = resetViewportAndTransientStateImpl(fitToCanvas)
    internal fun getImageCropOriginFrame(sel: ImageLayer): FloatArray = getImageCropOriginFrameImpl(sel)
    internal fun getCanvasCropOriginMetrics(ab: ArtboardState): FloatArray = getCanvasCropOriginMetricsImpl(ab)
    fun getCropImageDimensions(): Pair<Float, Float> = getCropImageDimensionsImpl()
    fun initCrop(target: CropTarget) = initCropImpl(target)
    fun enableManualCropMode() = enableManualCropModeImpl()
    fun setCropAspectRatio(ratio: Float?) = setCropAspectRatioImpl(ratio)
    fun setStraightenAngle(deg: Float) = setStraightenAngleImpl(deg)
    fun resetCrop() = resetCropImpl()
    fun clearCropState() = clearCropStateImpl()
    internal fun ensureLiveDrawBitmap(ptX: Float = Float.NaN, ptY: Float = Float.NaN): Bitmap? = ensureLiveDrawBitmapImpl(ptX, ptY)
    internal fun rebuildLiveDrawBitmap() = rebuildLiveDrawBitmapImpl()
    fun undoPendingStroke() = undoPendingStrokeImpl()
    fun clearPendingDrawing() = clearPendingDrawingImpl()
    fun finishDrawingLayer(): DrawingLayer? = finishDrawingLayerImpl()
    fun hasWarpSession(): Boolean = hasWarpSessionImpl()
    fun initWarp(layer: ImageLayer): Boolean = initWarpImpl(layer)
    fun initWarpAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initWarpAsyncImpl(layer, onComplete)
    fun switchWarpMode(mode: WarpEngine.WarpMode) = switchWarpModeImpl(mode)
    fun switchWarpModeAsync(mode: WarpEngine.WarpMode, onComplete: (() -> Unit)? = null) = switchWarpModeAsyncImpl(mode, onComplete)
    fun showBrushCenterPreview(diameterPx: Float, label: String? = "${diameterPx.roundToInt()} px") = showBrushCenterPreviewImpl(diameterPx, label)
    fun hideBrushCenterPreview() = hideBrushCenterPreviewImpl()
    fun resetWarp() = resetWarpImpl()
    fun resetWarpAsync(onComplete: (() -> Unit)? = null) = resetWarpAsyncImpl(onComplete)
    fun commitWarp(): WarpCommitResult? = commitWarpImpl()
    fun commitWarpAsync(onComplete: (WarpCommitResult?) -> Unit) = commitWarpAsyncImpl(onComplete)
    fun clearWarpState() = clearWarpStateImpl()
    internal fun syncCutoutAntsLoop() = syncCutoutAntsLoopImpl()
    internal fun trimCutoutStack(stack: ArrayDeque<CutoutEngine.CutoutUndoSnapshot>) = trimCutoutStackImpl(stack)
    internal fun pushCutoutUndoSnapshot() = pushCutoutUndoSnapshotImpl()
    fun canUndoCutout(): Boolean = canUndoCutoutImpl()
    fun canRedoCutout(): Boolean = canRedoCutoutImpl()
    fun undoCutoutStep(): Boolean = undoCutoutStepImpl()
    fun redoCutoutStep(): Boolean = redoCutoutStepImpl()
    fun hasCutoutSession(): Boolean = hasCutoutSessionImpl()
    fun initCutout(layer: ImageLayer): Boolean = initCutoutImpl(layer)
    fun initCutoutAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initCutoutAsyncImpl(layer, onComplete)
    fun hasCutoutSelection(): Boolean = hasCutoutSelectionImpl()
    fun hasCutoutImageChanges(): Boolean = hasCutoutImageChangesImpl()
    fun cutoutPolyPointCount(): Int = cutoutPolyPointCountImpl()
    internal fun applyPendingCutoutModifiers(sess: CutoutEngine.CutoutSession) = applyPendingCutoutModifiersImpl(sess)
    fun closePolygonCutoutSelection(pushUndo: Boolean = true): Boolean = closePolygonCutoutSelectionImpl(pushUndo)
    internal fun ensurePendingPolygonClosedIfReady(): Boolean = ensurePendingPolygonClosedIfReadyImpl()
    fun clearPolygonPoints() = clearPolygonPointsImpl()
    fun setCutoutRubylithOverlay(enabled: Boolean) = setCutoutRubylithOverlayImpl(enabled)
    fun runAutoBgRemoval(
        applyTransparentNow: Boolean = true,
        onStart: (() -> Unit)? = null,) = runAutoBgRemovalImpl(applyTransparentNow, onStart)
    fun invertCutoutSelection() = invertCutoutSelectionImpl()
    fun clearCutoutSelection() = clearCutoutSelectionImpl()
    fun hasColorRangeSample(): Boolean = hasColorRangeSampleImpl()
    fun updateColorRangeToleranceLive(newTolerance: Int) = updateColorRangeToleranceLiveImpl(newTolerance)
    fun updateCutoutModifiers(
        featherPx: Int = cutoutFeather,
        expandPx: Int = cutoutExpand,
        smoothPx: Int = cutoutSmooth,
        contrastPct: Int = cutoutContrast
    ) = updateCutoutModifiersImpl(featherPx, expandPx, smoothPx, contrastPct)
    fun keepInsideCutout(): Boolean = keepInsideCutoutImpl()
    fun eraseInsideCutout(): Boolean = eraseInsideCutoutImpl()
    fun extractCutoutAsNewImageLayer(offsetPx: Float = 24f): ImageLayer? = extractCutoutAsNewImageLayerImpl(offsetPx)
    fun cutToNewImageLayer(): ImageLayer? = cutToNewImageLayerImpl()
    fun resetCutout() = resetCutoutImpl()
    fun commitCutout(): CutoutCommitResult? = commitCutoutImpl()
    fun commitCutoutAsync(onComplete: (CutoutCommitResult?) -> Unit) = commitCutoutAsyncImpl(onComplete)
    fun clearCutoutState() = clearCutoutStateImpl()
    internal fun computeEyedropperWorldBounds(projSnap: ProjectState = project): FloatArray = computeEyedropperWorldBoundsImpl(projSnap)
    fun getEyedropperCoords(): Pair<Float, Float> = getEyedropperCoordsImpl()
    fun setEyedropperPositionAndSample(px: Float, py: Float, notifyCallbacks: Boolean = true): Int = setEyedropperPositionAndSampleImpl(px, py, notifyCallbacks)
    internal fun extractGradientAtPoint(px: Float, py: Float): GradientFill? = extractGradientAtPointImpl(px, py)
    internal fun prewarmEyedropperBitmapAsync() = prewarmEyedropperBitmapAsyncImpl()
    internal fun ensureEyedropperBitmap() = ensureEyedropperBitmapImpl()
    fun addGuide(horizontal: Boolean): GridState = addGuideImpl(horizontal)
    fun deleteSelectedGuide(): GridState? = deleteSelectedGuideImpl()
    fun removeGuide(horizontal: Boolean): GridState? = removeGuideImpl(horizontal)
    fun clearAxisGuides(horizontal: Boolean): GridState = clearAxisGuidesImpl(horizontal)
    fun getSelectedGuidePosition(): Float? = getSelectedGuidePositionImpl()
    fun setSelectedGuidePosition(normPos: Float): GridState? = setSelectedGuidePositionImpl(normPos)
    fun applyGuideCount(hCount: Int, vCount: Int): GridState = applyGuideCountImpl(hCount, vCount)
    fun hasRetouchSession(): Boolean = hasRetouchSessionImpl()
    fun initRetouch(layer: ImageLayer): Boolean = initRetouchImpl(layer)
    fun initRetouchAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initRetouchAsyncImpl(layer, onComplete)
    fun resetRetouch() = resetRetouchImpl()
    fun commitRetouch(): String? = commitRetouchImpl()
    fun commitRetouchAsync(onComplete: (String?) -> Unit) = commitRetouchAsyncImpl(onComplete)
    fun clearRetouchState() = clearRetouchStateImpl()
    internal fun reconcilePanAfterArtboardDrag() = reconcilePanAfterArtboardDragImpl()
    internal fun updateStageMetrics() = updateStageMetricsImpl()
    fun initShapeBuilder(layers: List<CanvasLayer>): Boolean = initShapeBuilderImpl(layers)
    fun getShapeBuilderSession(): VectorBooleanEngine.ShapeBuilderSession? = getShapeBuilderSessionImpl()
    fun setShapeBuilderMode(mode: ShapeBuilderMode) = setShapeBuilderModeImpl(mode)
    fun getShapeBuilderMode(): ShapeBuilderMode = getShapeBuilderModeImpl()
    fun setShapeBuilderCutStraight(enabled: Boolean) = setShapeBuilderCutStraightImpl(enabled)
    fun isShapeBuilderCutStraight(): Boolean = isShapeBuilderCutStraightImpl()
    fun setShapeBuilderColor(color: Int) = setShapeBuilderColorImpl(color)
    fun getShapeBuilderColor(): Int = getShapeBuilderColorImpl()
    fun canUndoShapeBuilder(): Boolean = canUndoShapeBuilderImpl()
    fun undoShapeBuilder(): Boolean = undoShapeBuilderImpl()
    fun commitShapeBuilder(): Pair<ProjectState, Set<String>>? = commitShapeBuilderImpl()
    fun clearShapeBuilderState() = clearShapeBuilderStateImpl()
    internal fun viewToProject(vx: Float, vy: Float): Pair<Float, Float> = viewToProjectImpl(vx, vy)
    internal fun projectToLayerNormalized(layer: CanvasLayer, px: Float, py: Float): DrawPoint = projectToLayerNormalizedImpl(layer, px, py)
    override fun onDraw(canvas: Canvas) { super.onDraw(canvas); onDrawImpl(canvas) }
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    internal fun cancelSingleFingerInteractions(preserveInteractiveDrag: Boolean = false) = cancelSingleFingerInteractionsImpl(preserveInteractiveDrag)
    override fun onTouchEvent(event: MotionEvent): Boolean = onTouchEventImpl(event)
    internal fun handleShapeBuilderTouch(event: MotionEvent, px: Float, py: Float) = handleShapeBuilderTouchImpl(event, px, py)
    internal fun handleSelectArtboardTouch(event: MotionEvent, px: Float, py: Float) = handleSelectArtboardTouchImpl(event, px, py)
    internal fun handleShadowOffsetTouch(event: MotionEvent, px: Float, py: Float) = handleShadowOffsetTouchImpl(event, px, py)
    internal fun handleCropTouch(event: MotionEvent, px: Float, py: Float) = handleCropTouchImpl(event, px, py)
    internal fun handleFreehandDraw(event: MotionEvent, px: Float, py: Float) = handleFreehandDrawImpl(event, px, py)
    internal fun handleWarpTouch(event: MotionEvent, px: Float, py: Float) = handleWarpTouchImpl(event, px, py)
    internal fun canvasToCutoutBmp(layer: ImageLayer, sess: CutoutEngine.CutoutSession, px: Float, py: Float): PointF = canvasToCutoutBmpImpl(layer, sess, px, py)
    internal fun maybeSnapProjectPoint(px: Float, py: Float): Pair<Float, Float> = maybeSnapProjectPointImpl(px, py)
    internal fun handleCutoutTouch(event: MotionEvent, px: Float, py: Float) = handleCutoutTouchImpl(event, px, py)
    internal fun handleRetouchTouch(event: MotionEvent, px: Float, py: Float) = handleRetouchTouchImpl(event, px, py)
    internal fun handlePerspectiveTouch(event: MotionEvent, px: Float, py: Float) = handlePerspectiveTouchImpl(event, px, py)
    internal fun handleMaskTouch(event: MotionEvent, px: Float, py: Float) = handleMaskTouchImpl(event, px, py)
    internal fun handleShapeMaskTouch(event: MotionEvent, px: Float, py: Float) = handleShapeMaskTouchImpl(event, px, py)
    internal fun handleGradCropTouch(event: MotionEvent, px: Float, py: Float) = handleGradCropTouchImpl(event, px, py)
    internal fun handleRealisticShadowTouch(event: MotionEvent, px: Float, py: Float) = handleRealisticShadowTouchImpl(event, px, py)
    internal fun handleBezierTouch(event: MotionEvent, px: Float, py: Float) = handleBezierTouchImpl(event, px, py)
    internal fun handleBitmapEraserTouch(event: MotionEvent, px: Float, py: Float) = handleBitmapEraserTouchImpl(event, px, py)
    internal fun expandRetouchDirtyBounds(
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        radius: Float,
        bmpW: Float,
        bmpH: Float
    ) = expandRetouchDirtyBoundsImpl(x0, y0, x1, y1, radius, bmpW, bmpH)
    internal fun collectOtherLayerBounds(excludeLayerId: String): List<LayerTransformMath.LayerBounds> = collectOtherLayerBoundsImpl(excludeLayerId)
    internal fun getCachedOtherBoundsWorld(
        excludeLayerId: String,
        ab: ArtboardState,
        snapLayers: Boolean,
        snapArtboards: Boolean,
        excludeActiveArtboard: Boolean
    ): List<LayerTransformMath.LayerBounds> = getCachedOtherBoundsWorldImpl(excludeLayerId, ab, snapLayers, snapArtboards, excludeActiveArtboard)
    internal fun getCachedOtherBoundsRelative(
        excludeLayerId: String,
        ab: ArtboardState,
        snapLayers: Boolean,
        snapArtboards: Boolean,
        excludeActiveArtboard: Boolean
    ): List<LayerTransformMath.LayerBounds> = getCachedOtherBoundsRelativeImpl(excludeLayerId, ab, snapLayers, snapArtboards, excludeActiveArtboard)
    internal fun snapLocalEdge(
        layerId: String,
        rawLocalEdge: Float,
        isLocalXEdge: Boolean,
        isPositiveSide: Boolean
    ): Float = snapLocalEdgeImpl(layerId, rawLocalEdge, isLocalXEdge, isPositiveSide)
    internal fun projectToOriginLocal(px: Float, py: Float): Pair<Float, Float> = projectToOriginLocalImpl(px, py)
    internal fun originLocalShiftToCanvas(cxLocal: Float, cyLocal: Float): Pair<Float, Float> = originLocalShiftToCanvasImpl(cxLocal, cyLocal)
    internal fun projectToLayerLocal(layer: CanvasLayer, px: Float, py: Float): Pair<Float, Float> = projectToLayerLocalImpl(layer, px, py)
    internal fun hitTestMultiTransformHandle(px: Float, py: Float): LayerTransformMath.StageHandleHit = hitTestMultiTransformHandleImpl(px, py)
    internal fun resolveHandleHitEnum(layer: CanvasLayer, px: Float, py: Float): LayerTransformMath.StageHandleHit = resolveHandleHitEnumImpl(layer, px, py)
    internal fun handleHitToDragMode(hit: LayerTransformMath.StageHandleHit): DragMode = handleHitToDragModeImpl(hit)
    internal fun isPointNearLayer(l: CanvasLayer, px: Float, py: Float, pad: Float): Boolean = isPointNearLayerImpl(l, px, py, pad)
    internal fun hitTestLayer(px: Float, py: Float, preferIds: Set<String> = emptySet()): CanvasLayer? = hitTestLayerImpl(px, py, preferIds)

    companion object {
        fun recomputeBezierBounds(layer: BezierLayer): BezierLayer {
            if (layer.anchors.isEmpty()) return layer
            var minLx = Float.MAX_VALUE
            var maxLx = -Float.MAX_VALUE
            var minLy = Float.MAX_VALUE
            var maxLy = -Float.MAX_VALUE
            for (a in layer.anchors) {
                val vx0 = (a.x - 0.5f) * layer.width
                val vy0 = (a.y - 0.5f) * layer.height
                minLx = min(minLx, vx0); maxLx = max(maxLx, vx0)
                minLy = min(minLy, vy0); maxLy = max(maxLy, vy0)

                val vx1 = (a.ctrlInX - 0.5f) * layer.width
                val vy1 = (a.ctrlInY - 0.5f) * layer.height
                minLx = min(minLx, vx1); maxLx = max(maxLx, vx1)
                minLy = min(minLy, vy1); maxLy = max(maxLy, vy1)

                val vx2 = (a.ctrlOutX - 0.5f) * layer.width
                val vy2 = (a.ctrlOutY - 0.5f) * layer.height
                minLx = min(minLx, vx2); maxLx = max(maxLx, vx2)
                minLy = min(minLy, vy2); maxLy = max(maxLy, vy2)
            }
            val pad = max(12f, layer.stroke.width * 0.75f)
            minLx -= pad
            maxLx += pad
            minLy -= pad
            maxLy += pad
            val newW = (maxLx - minLx).coerceAtLeast(0.5f)
            val newH = (maxLy - minLy).coerceAtLeast(0.5f)
            val cxLocal = (minLx + maxLx) * 0.5f
            val cyLocal = (minLy + maxLy) * 0.5f
            val rad = layer.rotation * PI / 180.0
            val newCenterX = layer.x + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
            val newCenterY = layer.y + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()

            fun mapX(nx: Float): Float {
                val vx = (nx - 0.5f) * layer.width
                return ((vx - minLx) / newW)
            }
            fun mapY(ny: Float): Float {
                val vy = (ny - 0.5f) * layer.height
                return ((vy - minLy) / newH)
            }

            val remapped = layer.anchors.map { a ->
                BezierAnchor(
                    x = mapX(a.x),
                    y = mapY(a.y),
                    ctrlInX = mapX(a.ctrlInX),
                    ctrlInY = mapY(a.ctrlInY),
                    ctrlOutX = mapX(a.ctrlOutX),
                    ctrlOutY = mapY(a.ctrlOutY)
                )
            }
            return layer.copy(
                x = newCenterX,
                y = newCenterY,
                width = newW,
                height = newH,
                anchors = remapped
            )
        }
    }
}
