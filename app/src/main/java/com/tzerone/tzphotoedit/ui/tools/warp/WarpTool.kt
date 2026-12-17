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

internal fun ToolPanelHost.buildWarpToolUi(body: LinearLayout) {
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetWarpAsync()
            canvasStage.hideBrushCenterPreview()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))
        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        leftCol.addView(topSlot)

        leftCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        lateinit var tileBrushWarp: LinearLayout
        lateinit var tileSize: LinearLayout
        lateinit var tileStrength: LinearLayout
        lateinit var tilePaperWarp: LinearLayout
        lateinit var tileOverlay: LinearLayout

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            val isBrush = canvasStage.warpMode == WarpEngine.WarpMode.BRUSH
            val nextKey = if (isBrush) "brush:$warpControlMode" else "paper"
            if (lastTopSlotKey == nextKey) return
            lastTopSlotKey = nextKey
            topSlot.removeAllViews()
            if (isBrush) {
                if (warpControlMode == "strength") {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Strength",
                            min = 5,
                            max = 100,
                            current = canvasStage.warpStrength,
                            defaultVal = 50,
                            formatValue = { "$it%" },
                            onLiveChange = { v ->
                                canvasStage.warpStrength = v
                                cancelHideBrushPreview()
                                canvasStage.showBrushCenterPreview(canvasStage.warpSize, "Strength $v%")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                } else {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Size",
                            min = 10,
                            max = 400,
                            current = canvasStage.warpSize.roundToInt(),
                            defaultVal = 160,
                            formatValue = { "$it px" },
                            onLiveChange = { v ->
                                canvasStage.warpSize = v.toFloat()
                                canvasStage.showBrushCenterPreview(v.toFloat(), "$v px")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
            } else {
                topSlot.addView(TextView(context).apply {
                    text = "Paper Warp: drag 4×4 mesh handles directly on image"
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(d))
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
            }
        }

        fun syncTiles() {
            val isBrush = canvasStage.warpMode == WarpEngine.WarpMode.BRUSH
            styleStripTile(tileBrushWarp, isBrush, enabled = true)
            styleStripTile(tileSize, isBrush && warpControlMode == "size", enabled = isBrush)
            styleStripTile(tileStrength, isBrush && warpControlMode == "strength", enabled = isBrush)
            styleStripTile(tilePaperWarp, !isBrush, enabled = true)
            val vis = canvasStage.warpOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis, enabled = true)
        }

        tileBrushWarp = buildStripTile(R.drawable.ic_quick_brush, "Brush Warp", true) {
            if (canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) return@buildStripTile
            canvasStage.switchWarpModeAsync(WarpEngine.WarpMode.BRUSH) {
                if (!body.isAttachedToWindow) return@switchWarpModeAsync
                syncTiles()
                renderTopSlot()
            }
        }
        tileSize = buildStripTile(R.drawable.ic_size, "Size", true) {
            if (warpControlMode == "size" && canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) {
                canvasStage.showBrushCenterPreview(canvasStage.warpSize, "${canvasStage.warpSize.roundToInt()} px")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            warpControlMode = "size"
            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "${canvasStage.warpSize.roundToInt()} px")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileStrength = buildStripTile(R.drawable.ic_contrast, "Strength", false) {
            if (warpControlMode == "strength" && canvasStage.warpMode == WarpEngine.WarpMode.BRUSH) {
                canvasStage.showBrushCenterPreview(canvasStage.warpSize, "Strength ${canvasStage.warpStrength}%")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            warpControlMode = "strength"
            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "Strength ${canvasStage.warpStrength}%")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tilePaperWarp = buildStripTile(R.drawable.ic_grid, "Paper Warp", false) {
            if (canvasStage.warpMode == WarpEngine.WarpMode.PAPER) return@buildStripTile
            canvasStage.hideBrushCenterPreview()
            canvasStage.switchWarpModeAsync(WarpEngine.WarpMode.PAPER) {
                if (!body.isAttachedToWindow) return@switchWarpModeAsync
                syncTiles()
                renderTopSlot()
            }
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.warpOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.warpOverlayVisible
        ) {
            canvasStage.warpOverlayVisible = !canvasStage.warpOverlayVisible
            syncTiles()
        }

        row.addView(tileBrushWarp)
        row.addView(tileSize)
        row.addView(tileStrength)
        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })
        row.addView(tilePaperWarp)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("warp_strip", hs)
        syncTiles()
        renderTopSlot()
    }
}
