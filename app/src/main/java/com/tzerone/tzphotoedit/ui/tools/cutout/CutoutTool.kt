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

internal fun ToolPanelHost.buildCutoutToolUi(body: LinearLayout) {
    val d = isDark()
    val accent = ThemeManager.accentPrimary(d)
    val menuCard = getCutoutMenuCard()
    val menuScroll = getCutoutMenuScroll()

    body.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            cutoutOpSyncHook = null
        }
    })

    fun buildVerticalCutoutSlider(
        title: String,
        min: Int,
        max: Int,
        current: Int,
        defaultVal: Int,
        formatValue: (Int) -> String,
        onLiveChange: (Int) -> Unit,
        onStopTracking: (() -> Unit)? = null
    ): LinearLayout {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        wrap.addView(TextView(context).apply {
            text = title
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(0, 0, 0, dp(2))
        })
        val tvVal = TextView(context).apply {
            text = formatValue(current.coerceIn(min, max))
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accent)
            setPadding(0, 0, 0, dp(4))
        }
        wrap.addView(tvVal)

        val range = (max - min).coerceAtLeast(1)
        var valueState = current.coerceIn(min, max)
        val trackBgColor = ThemeManager.seekTrackColor(d)
        val coalescer = RenderCacheManager.VsyncCoalescer<Int> { emitted ->
            onLiveChange(emitted)
        }
        wrap.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                coalescer.cancel()
            }
        })

        val trackView = object : View(context) {
            private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = trackBgColor
                style = Paint.Style.FILL
            }
            private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                style = Paint.Style.FILL
            }
            private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            private val thumbBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = accent
                style = Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cx = width * 0.5f
                val padV = dp(8).toFloat()
                val topY = padV
                val botY = (height - padV).coerceAtLeast(topY + 1f)
                val barHalf = dp(3).toFloat()
                canvas.drawRoundRect(cx - barHalf, topY, cx + barHalf, botY, barHalf, barHalf, trackPaint)

                val frac = ((valueState - min).toFloat() / range.toFloat()).coerceIn(0f, 1f)
                val thumbY = botY - frac * (botY - topY)
                canvas.drawRoundRect(cx - barHalf, thumbY, cx + barHalf, botY, barHalf, barHalf, activePaint)

                val r = dp(7).toFloat()
                canvas.drawCircle(cx, thumbY, r, thumbPaint)
                canvas.drawCircle(cx, thumbY, r, thumbBorderPaint)
            }

            override fun performClick(): Boolean {
                super.performClick()
                return true
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                val padV = dp(8).toFloat()
                val topY = padV
                val botY = (height - padV).coerceAtLeast(topY + 1f)
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        RenderCacheManager.setInteractiveDrag(true)
                        val frac = ((botY - event.y) / (botY - topY)).coerceIn(0f, 1f)
                        val next = (min + (frac * range).roundToInt()).coerceIn(min, max)
                        if (next != valueState) {
                            valueState = next
                            tvVal.text = formatValue(next)
                            invalidate()
                            coalescer.post(next)
                        }
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        val frac = ((botY - event.y) / (botY - topY)).coerceIn(0f, 1f)
                        val next = (min + (frac * range).roundToInt()).coerceIn(min, max)
                        if (next != valueState) {
                            valueState = next
                            tvVal.text = formatValue(next)
                            invalidate()
                            coalescer.post(next)
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        parent?.requestDisallowInterceptTouchEvent(false)
                        coalescer.flush()
                        RenderCacheManager.setInteractiveDrag(false)
                        if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                        onStopTracking?.invoke()
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(112)).apply {
                setMargins(0, dp(3), 0, dp(3))
            }
        }

        fun applyStepped(nextRaw: Int) {
            coalescer.cancel()
            val next = nextRaw.coerceIn(min, max)
            valueState = next
            tvVal.text = formatValue(next)
            trackView.invalidate()
            onLiveChange(next)
            onStopTracking?.invoke()
        }

        val btnPlus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_plus_simple)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(7), dp(7), dp(7), dp(7))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { applyStepped(valueState + 1) }
        }
        val btnMinus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_minus)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(7), dp(7), dp(7), dp(7))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { applyStepped(valueState - 1) }
        }
        val btnResetVal = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(5) }
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener {
                applyStepped(defaultVal)
            }
        }

        wrap.addView(btnPlus)
        wrap.addView(trackView)
        wrap.addView(btnMinus)
        wrap.addView(btnResetVal)
        return wrap
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetCutout()
            syncCutoutHudVisuals()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))

        // Keep legacy left-side floating parameter popup permanently hidden;
        // all tool & refine sliders live cleanly inside the vertically scrollable inline panel below.
        menuCard?.removeAllViews()
        menuScroll?.visibility = View.GONE

        val inlineControlsWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(6), dp(2), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun addSectionTitle(parent: LinearLayout, title: String) {
            parent.addView(TextView(context).apply {
                text = title
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                setPadding(dp(2), dp(6), dp(2), dp(2))
            })
        }

        fun renderInlineControls() {
            menuCard?.removeAllViews()
            menuScroll?.visibility = View.GONE
            inlineControlsWrap.removeAllViews()
            val curMode = canvasStage.cutoutMode

            when (curMode) {
                CutoutEngine.CutoutMode.QUICK_SELECT,
                CutoutEngine.CutoutMode.BRUSH_ERASE,
                CutoutEngine.CutoutMode.BRUSH_RESTORE -> {
                    addSectionTitle(inlineControlsWrap, "${curMode.label} Controls")
                    addPixelLabSlider(
                        parent = inlineControlsWrap,
                        label = "Brush Size",
                        min = 8,
                        max = 150,
                        current = canvasStage.cutoutBrushRadius.roundToInt().coerceIn(8, 150),
                        formatValue = { "${it}px" },
                        onStopTracking = { scheduleHideBrushPreview() }
                    ) { v ->
                        canvasStage.cutoutBrushRadius = v.toFloat()
                        cancelHideBrushPreview()
                        canvasStage.showBrushCenterPreview(v * 2f, "$v px")
                        scheduleHideBrushPreview()
                    }
                    addPixelLabSlider(
                        parent = inlineControlsWrap,
                        label = "Hardness",
                        min = 10,
                        max = 100,
                        current = canvasStage.cutoutBrushHardness.coerceIn(10, 100),
                        formatValue = { "$it%" },
                        onStopTracking = { scheduleHideBrushPreview() }
                    ) { v ->
                        canvasStage.cutoutBrushHardness = v.coerceIn(10, 100)
                        cancelHideBrushPreview()
                        canvasStage.showBrushCenterPreview(canvasStage.cutoutBrushRadius * 2f, "Hardness $v%")
                        scheduleHideBrushPreview()
                    }
                }
                CutoutEngine.CutoutMode.COLOR_RANGE -> {
                    addSectionTitle(inlineControlsWrap, "Color Range (Live Preview)")
                    inlineControlsWrap.addView(TextView(context).apply {
                        text = "Tap on image to sample a color • Drag tolerance to preview live"
                        textSize = 10.5f
                        setTextColor(ThemeManager.textSecondary(d))
                        setPadding(dp(2), dp(0), dp(2), dp(4))
                    })
                    addPixelLabSlider(
                        parent = inlineControlsWrap,
                        label = "Color Tolerance",
                        min = 5,
                        max = 120,
                        current = canvasStage.cutoutTolerance.coerceIn(5, 120),
                        formatValue = { "$it" }
                    ) { v ->
                        canvasStage.updateColorRangeToleranceLive(v)
                    }
                }
                CutoutEngine.CutoutMode.AUTO_SELECT -> {
                    val label = if (curMode == CutoutEngine.CutoutMode.AUTO_SELECT) "Auto Sensitivity" else "Wand Tolerance"
                    addSectionTitle(inlineControlsWrap, "${curMode.label} Controls")
                    addPixelLabSlider(
                        parent = inlineControlsWrap,
                        label = label,
                        min = 5,
                        max = 120,
                        current = canvasStage.cutoutTolerance.coerceIn(5, 120),
                        formatValue = { "$it" }
                    ) { v ->
                        canvasStage.cutoutTolerance = v
                    }
                }
                else -> Unit
            }

            val isDirectRefineMode = curMode == CutoutEngine.CutoutMode.LASSO ||
                curMode == CutoutEngine.CutoutMode.POLYGON ||
                curMode == CutoutEngine.CutoutMode.RECT ||
                curMode == CutoutEngine.CutoutMode.ELLIPSE
            if (isDirectRefineMode || cutoutSubPanel == "modify" || canvasStage.hasCutoutSelection()) {
                addSectionTitle(inlineControlsWrap, "Refine Selection")
                addPixelLabSlider(
                    parent = inlineControlsWrap,
                    label = "Feather",
                    min = 0,
                    max = 80,
                    current = canvasStage.cutoutFeather.coerceIn(0, 80),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(featherPx = v)
                }
                addPixelLabSlider(
                    parent = inlineControlsWrap,
                    label = "Expand",
                    min = -40,
                    max = 40,
                    current = canvasStage.cutoutExpand.coerceIn(-40, 40),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(expandPx = v)
                }
                addPixelLabSlider(
                    parent = inlineControlsWrap,
                    label = "Smooth",
                    min = 0,
                    max = 40,
                    current = canvasStage.cutoutSmooth.coerceIn(0, 40),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(smoothPx = v)
                }
                addPixelLabSlider(
                    parent = inlineControlsWrap,
                    label = "Contrast",
                    min = 0,
                    max = 100,
                    current = canvasStage.cutoutContrast.coerceIn(0, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(contrastPct = v)
                }
            }
            cutoutOpSyncHook?.invoke()
            refreshPanelScroll(inlineControlsWrap)
        }

        fun renderSideMenu() = renderInlineControls()

        // Top row in bottom panel: "Mode" label + 5 distinct square-ish boxy selection mode buttons
        val modeBarScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        val modeBarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(2))
        }
        modeBarRow.addView(TextView(context).apply {
            text = "Mode"
            textSize = 10.5f
            gravity = Gravity.CENTER_VERTICAL
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(2)
                marginEnd = dp(10)
            }
        })

        val opTiles = mutableListOf<Pair<CutoutEngine.SelectionOp, LinearLayout>>()
        fun syncOpTiles() {
            for ((opVal, tileBox) in opTiles) {
                val active = canvasStage.cutoutOp == opVal
                val iconView = tileBox.getChildAt(0) as? ImageView
                val labelView = tileBox.getChildAt(1) as? TextView
                val fill = if (d) {
                    Color.parseColor("#262628")
                } else {
                    if (active) ThemeManager.accentSoftBg(false) else ThemeManager.cardElevatedBg(false)
                }
                val strokeColor = if (d) {
                    if (active) accent else Color.parseColor("#37363B")
                } else {
                    if (active) accent else ThemeManager.borderColor(false)
                }
                val fg = if (d) {
                    if (active) Color.WHITE else Color.parseColor("#F2F2F4")
                } else {
                    if (active) accent else ThemeManager.textPrimary(false)
                }
                iconView?.setColorFilter(fg)
                labelView?.setTextColor(fg)
                tileBox.background = GradientDrawable().apply {
                    setColor(fill)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), strokeColor)
                }
            }
        }
        cutoutOpSyncHook = { syncOpTiles() }

        val ops = listOf(
            Triple(CutoutEngine.SelectionOp.NEW, R.drawable.ic_sel_new, "New"),
            Triple(CutoutEngine.SelectionOp.ADD, R.drawable.ic_sel_add, "Add"),
            Triple(CutoutEngine.SelectionOp.SUB, R.drawable.ic_sel_sub, "Subtract"),
            Triple(CutoutEngine.SelectionOp.INT, R.drawable.ic_sel_int, "Intersect"),
            Triple(CutoutEngine.SelectionOp.EXC, R.drawable.ic_boolean_exclude, "Exclude")
        )
        ops.forEachIndexed { idx, (op, iconRes, label) ->
            val tile = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), dp(6))
                layoutParams = LinearLayout.LayoutParams(dp(52), dp(50)).apply {
                    if (idx < ops.lastIndex) marginEnd = dp(7)
                }
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                        bottomMargin = dp(4)
                    }
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 9.5f
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    includeFontPadding = false
                })
                setOnClickListener {
                    if (canvasStage.cutoutOp == op) return@setOnClickListener
                    canvasStage.cutoutOp = op
                    syncOpTiles()
                    syncCutoutHudVisuals()
                }
            }
            opTiles.add(op to tile)
            modeBarRow.addView(tile)
        }
        syncOpTiles()
        modeBarScroll.addView(modeBarRow)
        leftCol.addView(modeBarScroll)
        bindScrollMemory("cutout_op_bar", modeBarScroll)

        fun attachHorizontalScrollDisambiguation(hsv: HorizontalScrollView) {
            var downX = 0f
            var downY = 0f
            hsv.setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.x
                        downY = ev.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = kotlin.math.abs(ev.x - downX)
                        val dy = kotlin.math.abs(ev.y - downY)
                        if (dx > dy && dx > dp(6)) {
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        } else if (dy > dx && dy > dp(6)) {
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }
        attachHorizontalScrollDisambiguation(modeBarScroll)

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        attachHorizontalScrollDisambiguation(hs)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val modeTiles = mutableListOf<Pair<CutoutEngine.CutoutMode, LinearLayout>>()
        lateinit var tileOp: LinearLayout
        lateinit var tileRefine: LinearLayout
        lateinit var tileOverlay: LinearLayout

        fun syncTiles() {
            val curMode = canvasStage.cutoutMode
            for ((m, tile) in modeTiles) {
                styleStripTile(tile, curMode == m)
            }
            styleStripTile(tileOp, cutoutSubPanel == "op")
            styleStripTile(tileRefine, cutoutSubPanel == "modify")
            val vis = canvasStage.cutoutOverlayVisible
            (tileOverlay.getChildAt(1) as? TextView)?.text = if (vis) "Hide Selection" else "Show Selection"
            styleStripTile(tileOverlay, vis)
        }

        fun selectMode(m: CutoutEngine.CutoutMode) {
            val targetSubPanel = when (m) {
                CutoutEngine.CutoutMode.QUICK_SELECT,
                CutoutEngine.CutoutMode.BRUSH_ERASE,
                CutoutEngine.CutoutMode.BRUSH_RESTORE,
                CutoutEngine.CutoutMode.COLOR_RANGE,
                CutoutEngine.CutoutMode.AUTO_SELECT -> "param"
                else -> "op"
            }
            if (canvasStage.cutoutMode == m && cutoutSubPanel == targetSubPanel) {
                return
            }
            if (m != CutoutEngine.CutoutMode.POLYGON) {
                canvasStage.clearPolygonPoints()
            }
            canvasStage.cutoutMode = m
            cutoutSubPanel = targetSubPanel
            syncCutoutHudVisuals()
            syncTiles()
            renderSideMenu()
        }

        val modeSpecs = listOf(
            Triple(CutoutEngine.CutoutMode.LASSO, R.drawable.ic_lasso, "Lasso"),
            Triple(CutoutEngine.CutoutMode.POLYGON, R.drawable.ic_polygon_lasso, "Polygon"),
            Triple(CutoutEngine.CutoutMode.RECT, R.drawable.ic_marquee_rect, "Rectangle"),
            Triple(CutoutEngine.CutoutMode.ELLIPSE, R.drawable.ic_marquee_ellipse, "Ellipse"),
            Triple(CutoutEngine.CutoutMode.QUICK_SELECT, R.drawable.ic_quick_brush, "Quick Select"),
            Triple(CutoutEngine.CutoutMode.AUTO_SELECT, R.drawable.ic_auto_select, "Auto Select"),
            Triple(CutoutEngine.CutoutMode.BRUSH_ERASE, R.drawable.ic_eraser, "Erase"),
            Triple(CutoutEngine.CutoutMode.BRUSH_RESTORE, R.drawable.ic_draw, "Restore"),
            Triple(CutoutEngine.CutoutMode.COLOR_RANGE, R.drawable.ic_eyedropper, "Color Range")
        )
        for ((mode, iconRes, label) in modeSpecs) {
            val tile = buildStripTile(iconRes, label, canvasStage.cutoutMode == mode) {
                selectMode(mode)
            }
            modeTiles.add(mode to tile)
            row.addView(tile)
        }

        tileOp = buildStripTile(R.drawable.ic_add, "Op", false) {
            if (cutoutSubPanel == "op") return@buildStripTile
            cutoutSubPanel = "op"
            syncTiles()
            renderSideMenu()
        }
        tileRefine = buildStripTile(R.drawable.ic_effects, "Refine", false) {
            cutoutSubPanel = if (cutoutSubPanel == "modify") "op" else "modify"
            syncTiles()
            renderSideMenu()
        }
        tileOverlay = buildStripTile(
            R.drawable.ic_eye,
            if (canvasStage.cutoutOverlayVisible) "Hide Selection" else "Show Selection",
            canvasStage.cutoutOverlayVisible
        ) {
            canvasStage.cutoutOverlayVisible = !canvasStage.cutoutOverlayVisible
            syncTiles()
        }

        row.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                marginStart = dp(4)
                marginEnd = dp(8)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        row.addView(tileOp)
        row.addView(tileRefine)
        row.addView(tileOverlay)

        hs.addView(row)
        leftCol.addView(hs)
        leftCol.addView(inlineControlsWrap)
        bindScrollMemory("cutout_strip", hs)
        syncTiles()
        renderSideMenu()
    }
}
