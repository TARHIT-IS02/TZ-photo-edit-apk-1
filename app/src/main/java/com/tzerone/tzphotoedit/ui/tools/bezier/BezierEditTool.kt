package com.tzerone.tzphotoedit.ui.tools

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MaskOverlayShape
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShapeMaskConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ColorAndGradientDialogs
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildBezierEditToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val bl = sel as? BezierLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val orig = snapshotBeforeEdit?.layers?.firstOrNull { it.id == bl.id } as? BezierLayer
            if (orig != null) {
                val restored = if (orig.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(orig) else orig
                updateSelectedLayerLive(restored)
            } else {
                (getSelectedLayer() as? BezierLayer)?.let { cur ->
                    updateSelectedLayerLive(
                        cur.copy(
                            anchors = emptyList(),
                            closed = false,
                            fillEnabled = false,
                            stroke = cur.stroke.copy(width = 6f, opacity = 100)
                        )
                    )
                }
            }
            refreshActiveTool()
        }
    ) { left ->
        val modeHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        bindScrollMemory("pills_bezier_edit", modeHs)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        fun rebuildBezierPills() {
            modeRow.removeAllViews()
            val cur = getSelectedLayer() as? BezierLayer ?: return
            val mode = canvasStage.bezierActionMode
            val straight = canvasStage.bezierStraightLineMode

            modeRow.addView(
                createProBoxyCard(
                    iconRes = if (straight) R.drawable.ic_polygon_lasso else R.drawable.ic_curve,
                    label = if (straight) "Straight" else "Curve",
                    active = straight,
                    widthDp = 78,
                    heightDp = 68
                ) {
                    canvasStage.bezierStraightLineMode = !canvasStage.bezierStraightLineMode
                    canvasStage.bezierActionMode = 0
                    canvasStage.invalidate()
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_plus_simple,
                    label = "Add Point",
                    active = mode == 0,
                    widthDp = 78,
                    heightDp = 68
                ) {
                    canvasStage.bezierActionMode = 0
                    canvasStage.invalidate()
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_position,
                    label = "Drag Point",
                    active = mode == 1,
                    widthDp = 80,
                    heightDp = 68
                ) {
                    canvasStage.bezierActionMode = 1
                    canvasStage.invalidate()
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_hand,
                    label = "Move Shape",
                    active = mode == 2,
                    widthDp = 84,
                    heightDp = 68
                ) {
                    canvasStage.bezierActionMode = 2
                    canvasStage.invalidate()
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_boolean_unite,
                    label = if (cur.closed) "Closed" else "Close Path",
                    active = cur.closed,
                    widthDp = 80,
                    heightDp = 68
                ) {
                    val nextClosed = !cur.closed
                    val next = cur.copy(closed = nextClosed)
                    val bounded = if (next.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(next) else next
                    updateSelectedLayerLive(bounded)
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_color_fill,
                    label = if (cur.fillEnabled) "Fill On" else "Fill",
                    active = cur.fillEnabled,
                    widthDp = 72,
                    heightDp = 68
                ) {
                    updateSelectedLayerLive(cur.copy(fillEnabled = !cur.fillEnabled))
                    rebuildBezierPills()
                }
            )
            modeRow.addView(
                createProBoxyCard(
                    iconRes = R.drawable.ic_undo,
                    label = "Undo Point",
                    active = false,
                    widthDp = 80,
                    heightDp = 68
                ) {
                    if (cur.anchors.isNotEmpty()) {
                        val trimmed = cur.anchors.dropLast(1)
                        val next = cur.copy(
                            anchors = trimmed,
                            closed = if (trimmed.size < 3) false else cur.closed
                        )
                        val bounded = if (next.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(next) else next
                        updateSelectedLayerLive(bounded)
                        rebuildBezierPills()
                    }
                }
            )
        }
        rebuildBezierPills()
        modeHs.addView(modeRow)
        left.addView(modeHs)
        addPixelLabSlider(left, "stroke width", 1, 150, bl.stroke.width.toInt().coerceIn(1, 150), { "${it}px" }) { v ->
            (getSelectedLayer() as? BezierLayer)?.let {
                updateSelectedLayerLive(it.copy(stroke = it.stroke.copy(enabled = true, width = v.toFloat())))
            }
        }
        addPixelLabSlider(left, "stroke opacity", 0, 100, bl.stroke.opacity, { "$it%" }) { v ->
            (getSelectedLayer() as? BezierLayer)?.let {
                updateSelectedLayerLive(it.copy(stroke = it.stroke.copy(enabled = true, opacity = v)))
            }
        }
        addUnifiedColorSection(
            parent = left,
            sectionKey = "bezier_edit",
            showEnableToggle = false,
            title = "Bezier Color",
            supportsGradient = true,
            initialGradientMode = bl.fillType == FillType.GRADIENT,
            currentColor = { (getSelectedLayer() as? BezierLayer)?.color ?: bl.color },
            currentGradient = { (getSelectedLayer() as? BezierLayer)?.gradient ?: bl.gradient },
            onPickColor = { c ->
                (getSelectedLayer() as? BezierLayer)?.let {
                    updateSelectedLayerLive(it.copy(fillType = FillType.COLOR, color = c, stroke = it.stroke.copy(color = c)))
                }
            },
            onPickGradient = { g ->
                (getSelectedLayer() as? BezierLayer)?.let {
                    updateSelectedLayerLive(it.copy(fillEnabled = true, fillType = FillType.GRADIENT, gradient = g))
                }
            }
        )
    }
    return true
}

internal fun ToolPanelHost.buildShapeEditPointsToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val shape = sel as? ShapeLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val orig = snapshotBeforeEdit?.layers?.firstOrNull { it.id == shape.id } as? ShapeLayer
            if (orig != null) {
                updateSelectedLayerLive(orig)
            }
            canvasStage.activeVertexIndex = -1
            canvasStage.activeShapeSubpathIdx = 0
            canvasStage.invalidate()
            refreshActiveTool()
        }
    ) { left ->
        val modeHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        bindScrollMemory("pills_shape_edit_points", modeHs)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        lateinit var rebuildShapeNodePills: () -> Unit
        canvasStage.onShapeNodeSelectionChanged = { _, _ ->
            rebuildShapeNodePills()
        }
        rebuildShapeNodePills = {
            modeRow.removeAllViews()
            val cur = getSelectedLayer() as? ShapeLayer
            if (cur != null) {
                val subpaths = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.extractSubpaths(cur)
                val spIdx = canvasStage.activeShapeSubpathIdx.coerceIn(0, (subpaths.size - 1).coerceAtLeast(0))
                val activeSp = subpaths.getOrNull(spIdx)
                val nodeIdx = canvasStage.activeVertexIndex
                val activeNode = activeSp?.nodes?.getOrNull(nodeIdx)
                val mode = canvasStage.bezierActionMode
                val isSmooth = activeNode != null && (activeNode.hasIn() || activeNode.hasOut())

                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_position,
                        label = "Drag Point",
                        active = mode == 1,
                        widthDp = 82,
                        heightDp = 68
                    ) {
                        canvasStage.bezierActionMode = 1
                        canvasStage.invalidate()
                        rebuildShapeNodePills()
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_plus_simple,
                        label = "Add Point",
                        active = mode == 0,
                        widthDp = 80,
                        heightDp = 68
                    ) {
                        canvasStage.bezierActionMode = 0
                        canvasStage.invalidate()
                        rebuildShapeNodePills()
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_hand,
                        label = "Move Shape",
                        active = mode == 2,
                        widthDp = 84,
                        heightDp = 68
                    ) {
                        canvasStage.bezierActionMode = 2
                        canvasStage.invalidate()
                        rebuildShapeNodePills()
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_curve,
                        label = if (isSmooth) "To Corner" else "To Smooth",
                        active = isSmooth,
                        widthDp = 84,
                        heightDp = 68
                    ) {
                        if (activeSp != null && nodeIdx in activeSp.nodes.indices) {
                            val nextSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.toggleSmoothCorner(
                                subpaths, spIdx, nodeIdx
                            )
                            val updated = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                                cur, nextSps
                            )
                            updateSelectedLayerLive(updated)
                            canvasStage.invalidate()
                            rebuildShapeNodePills()
                        } else {
                            Toast.makeText(context, "Tap an anchor point first", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_boolean_unite,
                        label = if (activeSp?.closed == true) "Open Path" else "Close Path",
                        active = activeSp?.closed == true,
                        widthDp = 82,
                        heightDp = 68
                    ) {
                        if (activeSp != null) {
                            val nextSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.toggleSubpathClosed(subpaths, spIdx)
                            val updated = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                                cur, nextSps
                            )
                            updateSelectedLayerLive(updated)
                            canvasStage.invalidate()
                            rebuildShapeNodePills()
                        }
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_delete,
                        label = "Del Point",
                        active = false,
                        widthDp = 76,
                        heightDp = 68
                    ) {
                        if (activeSp != null && nodeIdx in activeSp.nodes.indices && (activeSp.nodes.size > 2 || subpaths.size > 1)) {
                            val nextSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.deleteNode(subpaths, spIdx, nodeIdx)
                            val updated = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                                cur, nextSps
                            )
                            canvasStage.activeVertexIndex = -1
                            updateSelectedLayerLive(updated)
                            canvasStage.invalidate()
                            rebuildShapeNodePills()
                        } else {
                            Toast.makeText(context, "Select an anchor point (min 2 points)", Toast.LENGTH_SHORT).show()
                        }
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_color_fill,
                        label = if (cur.fillOpacity > 0) "Fill On" else "Fill Off",
                        active = cur.fillOpacity > 0,
                        widthDp = 72,
                        heightDp = 68
                    ) {
                        val nextOp = if (cur.fillOpacity > 0) 0 else 100
                        updateSelectedLayerLive(cur.copy(fillOpacity = nextOp))
                        rebuildShapeNodePills()
                    }
                )
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_boolean_exclude,
                        label = if (cur.customVectorPath?.fillEvenOdd == true) "Even-Odd" else "Non-Zero",
                        active = cur.customVectorPath?.fillEvenOdd == true,
                        widthDp = 82,
                        heightDp = 68
                    ) {
                        val nextEo = !(cur.customVectorPath?.fillEvenOdd ?: false)
                        val updated = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                            cur, subpaths, fillEvenOdd = nextEo
                        )
                        updateSelectedLayerLive(updated)
                        rebuildShapeNodePills()
                    }
                )
            }
        }
        rebuildShapeNodePills()
        modeHs.addView(modeRow)
        left.addView(modeHs)

        addPixelLabSlider(
            left,
            "stroke width",
            0,
            150,
            if (shape.stroke.enabled) shape.stroke.width.roundToInt().coerceIn(0, 150) else 0,
            { "${it}px" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(enabled = v > 0, width = v.toFloat())))
            }
        }
        addUnifiedColorSection(
            parent = left,
            sectionKey = "shape_edit_points_fill",
            showEnableToggle = false,
            title = "Fill Color",
            supportsGradient = true,
            initialGradientMode = shape.effectiveFillType() == FillType.GRADIENT,
            currentColor = { (getSelectedLayer() as? ShapeLayer)?.effectiveFillColor() ?: shape.effectiveFillColor() },
            currentGradient = { (getSelectedLayer() as? ShapeLayer)?.gradient ?: shape.gradient },
            onPickColor = { c ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(
                        cur.copy(
                            colorEnabled = true,
                            fillType = FillType.COLOR,
                            color = c,
                            fillOpacity = if (cur.fillOpacity <= 0) 100 else cur.fillOpacity
                        )
                    )
                }
            },
            onPickGradient = { g ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(
                        cur.copy(
                            colorEnabled = true,
                            fillType = FillType.GRADIENT,
                            gradient = g,
                            fillOpacity = if (cur.fillOpacity <= 0) 100 else cur.fillOpacity
                        )
                    )
                }
            }
        )
    }
    return true
}
