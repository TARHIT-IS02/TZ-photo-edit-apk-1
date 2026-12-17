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

internal fun ToolPanelHost.buildRetouchToolUi(body: LinearLayout) {
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetRetouch()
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

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            if (lastTopSlotKey == retouchControlMode) return
            lastTopSlotKey = retouchControlMode
            topSlot.removeAllViews()
            when (retouchControlMode) {
                "strength" -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Strength",
                            min = 5,
                            max = 100,
                            current = canvasStage.retouchStrength,
                            defaultVal = 55,
                            formatValue = { "$it%" },
                            onLiveChange = { v ->
                                canvasStage.retouchStrength = v
                                cancelHideBrushPreview()
                                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Strength $v%")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
                "opacity" -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Opacity",
                            min = 1,
                            max = 100,
                            current = canvasStage.retouchOpacity.coerceIn(1, 100),
                            defaultVal = 100,
                            formatValue = { "$it%" },
                            onLiveChange = { v ->
                                canvasStage.retouchOpacity = v
                                cancelHideBrushPreview()
                                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Opacity $v%")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
                else -> {
                    topSlot.addView(
                        buildCompactSliderBar(
                            label = "Brush Size",
                            min = 8,
                            max = 180,
                            current = canvasStage.retouchSize.roundToInt(),
                            defaultVal = 60,
                            formatValue = { "$it px" },
                            onLiveChange = { v ->
                                canvasStage.retouchSize = v.toFloat()
                                canvasStage.showBrushCenterPreview(v.toFloat(), "$v px")
                                scheduleHideBrushPreview()
                            },
                            onStopTracking = { scheduleHideBrushPreview() }
                        )
                    )
                }
            }
        }

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val modeTiles = mutableListOf<Pair<RetouchEngine.RetouchMode, LinearLayout>>()
        lateinit var tileSize: LinearLayout
        lateinit var tileStrength: LinearLayout
        lateinit var tileOpacity: LinearLayout
        lateinit var tileOverlay: LinearLayout

        fun syncTiles() {
            val cur = canvasStage.retouchMode
            for ((m, tile) in modeTiles) {
                styleStripTile(tile, cur == m)
            }
            styleStripTile(tileSize, retouchControlMode == "size")
            styleStripTile(tileStrength, retouchControlMode == "strength")
            styleStripTile(tileOpacity, retouchControlMode == "opacity")
            val vis = canvasStage.retouchOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis)
        }

        val modes = listOf(
            Triple(RetouchEngine.RetouchMode.HEAL, R.drawable.ic_retouch, "Heal"),
            Triple(RetouchEngine.RetouchMode.DODGE, R.drawable.ic_brightness, "Dodge"),
            Triple(RetouchEngine.RetouchMode.BURN, R.drawable.ic_contrast, "Burn"),
            Triple(RetouchEngine.RetouchMode.BLUR, R.drawable.ic_noise, "Blur"),
            Triple(RetouchEngine.RetouchMode.MOSAIC, R.drawable.ic_grid, "Mosaic")
        )
        for ((mode, iconRes, label) in modes) {
            val tile = buildStripTile(iconRes, label, canvasStage.retouchMode == mode) {
                if (canvasStage.retouchMode == mode) return@buildStripTile
                canvasStage.retouchMode = mode
                syncTiles()
            }
            modeTiles.add(mode to tile)
            row.addView(tile)
        }

        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        tileSize = buildStripTile(R.drawable.ic_size, "Size", retouchControlMode == "size") {
            if (retouchControlMode == "size") {
                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "${canvasStage.retouchSize.roundToInt()} px")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            retouchControlMode = "size"
            canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "${canvasStage.retouchSize.roundToInt()} px")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileStrength = buildStripTile(R.drawable.ic_opacity, "Strength", retouchControlMode == "strength") {
            if (retouchControlMode == "strength") {
                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Strength ${canvasStage.retouchStrength}%")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            retouchControlMode = "strength"
            canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Strength ${canvasStage.retouchStrength}%")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileOpacity = buildStripTile(R.drawable.ic_retouch_opacity, "Opacity", retouchControlMode == "opacity") {
            if (retouchControlMode == "opacity") {
                canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Opacity ${canvasStage.retouchOpacity}%")
                scheduleHideBrushPreview()
                return@buildStripTile
            }
            retouchControlMode = "opacity"
            canvasStage.showBrushCenterPreview(canvasStage.retouchSize, "Opacity ${canvasStage.retouchOpacity}%")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.retouchOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.retouchOverlayVisible
        ) {
            canvasStage.retouchOverlayVisible = !canvasStage.retouchOverlayVisible
            syncTiles()
        }
        row.addView(tileSize)
        row.addView(tileStrength)
        row.addView(tileOpacity)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("retouch_strip", hs)
        syncTiles()
        renderTopSlot()
    }
}
