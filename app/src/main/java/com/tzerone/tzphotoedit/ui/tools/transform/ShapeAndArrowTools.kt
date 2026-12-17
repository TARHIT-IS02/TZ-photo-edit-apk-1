package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RadiusToolMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.ArrowHeadStyle
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal var shapePlaceAtViewportFocus: Boolean = false

internal fun ToolPanelHost.buildPickShapeToolUi(body: LinearLayout, sel: CanvasLayer?, proj: ProjectState): Boolean {
    fun resolveSpawnCenter(ab: com.tzerone.tzphotoedit.model.ArtboardState): Pair<Float, Float> {
        if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
            return canvasStage.viewToProject(
                canvasStage.width * 0.5f,
                canvasStage.height * 0.5f
            )
        }
        return (ab.x + ab.width / 2f) to (ab.y + ab.height / 2f)
    }

    val initialShape = sel as? ShapeLayer ?: run {
        val ab = proj.activeArtboard()
        val side = (min(ab.width, ab.height) * 0.36f).coerceIn(160f, 440f)
        val (spawnX, spawnY) = resolveSpawnCenter(ab)
        ShapeLayer(
            id = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "Square",
            x = spawnX,
            y = spawnY,
            width = side,
            height = side,
            shapeLabel = BoundedShapeLabel.RECT
        ).also { addLayer(it) }
    }
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val orig = snapshotBeforeEdit?.layers?.firstOrNull { it.id == initialShape.id } as? ShapeLayer
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                val base = orig ?: initialShape
                updateSelectedLayerLive(
                    cur.copy(
                        shapeLabel = base.shapeLabel,
                        name = base.name,
                        width = base.width,
                        height = base.height,
                        cornerRadius = if (orig != null) orig.cornerRadius else 0,
                        cornerRadii = orig?.cornerRadii,
                        colorEnabled = if (orig != null) orig.colorEnabled else false,
                        fillType = orig?.fillType ?: FillType.COLOR,
                        color = orig?.color ?: Color.WHITE,
                        gradient = orig?.gradient ?: GradientFill(),
                        fillOpacity = orig?.fillOpacity ?: 100,
                        stroke = orig?.stroke ?: com.tzerone.tzphotoedit.model.StrokeConfig(enabled = false),
                        customVectorPath = orig?.customVectorPath ?: cur.customVectorPath
                    )
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        lateinit var radiusSlider: SliderControl
        lateinit var previewIconView: View

        // 1. Centered Shape Selector Preview Card + Viewport Focus Toggle
        val selectorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(2), 0, dp(6))
        }
        val selectorCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(54))
            background = GradientDrawable().apply {
                setColor(if (d) ThemeManager.cardElevatedBg(true) else Color.parseColor("#2B3445"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (d) ThemeManager.borderColor(true) else Color.parseColor("#3E4A5E"))
            }
            isClickable = true
            isFocusable = true
        }

        val btnFocus = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(54)).apply {
                marginStart = dp(10)
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val focusIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { bottomMargin = dp(2) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_focus_target)
        }
        val focusLabel = TextView(context).apply {
            text = "Focus"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            includeFontPadding = false
        }
        btnFocus.addView(focusIcon)
        btnFocus.addView(focusLabel)

        fun refreshFocusBtn() {
            val active = shapePlaceAtViewportFocus
            val bgCol = when {
                d && active -> Color.parseColor("#3A3A40")
                d -> Color.parseColor("#262628")
                active -> Color.parseColor("#DCECE9")
                else -> ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active && d -> Color.parseColor("#8A8A94")
                active -> Color.parseColor("#5FA399")
                d -> Color.parseColor("#37363B")
                else -> ThemeManager.borderColor(false)
            }
            val fgCol = if (d) Color.WHITE else ThemeManager.textPrimary(false)
            btnFocus.background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), strokeCol)
            }
            focusIcon.setColorFilter(fgCol)
            focusLabel.setTextColor(fgCol)
        }
        refreshFocusBtn()
        btnFocus.setOnClickListener {
            shapePlaceAtViewportFocus = !shapePlaceAtViewportFocus
            refreshFocusBtn()
            if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
                val (vx, vy) = canvasStage.viewToProject(
                    canvasStage.width * 0.5f,
                    canvasStage.height * 0.5f
                )
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(cur.copy(x = vx, y = vy))
                }
            }
        }

        previewIconView = object : View(context) {
            private val customPreviewPath = Path()
            private val customPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cur = getSelectedLayer() as? ShapeLayer ?: initialShape
                val cvp = cur.customVectorPath
                if (cur.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
                    val pad = min(width, height) * 0.16f
                    val availW = (width - pad * 2f).coerceAtLeast(4f)
                    val availH = (height - pad * 2f).coerceAtLeast(4f)
                    val ratio = (cur.width / cur.height.coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                    val drawW = min(availW, availH * ratio)
                    val drawH = (drawW / ratio).coerceAtMost(availH)
                    ShapePathBuilder.buildCustomPathInto(customPreviewPath, cvp.commands, cvp.fillEvenOdd, drawW, drawH)
                    canvas.save()
                    canvas.translate(width * 0.5f, height * 0.5f)
                    customPreviewPaint.style = if (cur.colorEnabled) Paint.Style.FILL else Paint.Style.STROKE
                    customPreviewPaint.strokeWidth = 2.5f
                    canvas.drawPath(customPreviewPath, customPreviewPaint)
                    canvas.restore()
                    return
                }
                val activeChoiceId = AdvanceDialogs.resolveActiveChoiceId(
                    cur.shapeLabel,
                    cur.width,
                    cur.height,
                    cur.cornerRadius
                )
                AdvanceDialogs.drawVectorShapeIcon(
                    canvas = canvas,
                    availW = width.toFloat(),
                    availH = height.toFloat(),
                    choiceId = activeChoiceId,
                    shapeLabel = cur.shapeLabel,
                    width = cur.width,
                    height = cur.height,
                    cornerRadiusPct = cur.cornerRadius,
                    fillColor = Color.WHITE
                )
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }

        val chevronDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.argb(65, 255, 255, 255))
        }
        val chevronView = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            private val tri = Path()
            override fun onDraw(canvas: Canvas) {
                val cx = width * 0.5f
                val cy = height * 0.5f
                val r = dp(4).toFloat()
                tri.reset()
                tri.moveTo(cx - r, cy - r * 0.45f)
                tri.lineTo(cx + r, cy - r * 0.45f)
                tri.lineTo(cx, cy + r * 0.65f)
                tri.close()
                canvas.drawPath(tri, p)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), LinearLayout.LayoutParams.MATCH_PARENT)
        }

        selectorCard.addView(previewIconView)
        selectorCard.addView(chevronDivider)
        selectorCard.addView(chevronView)
        selectorCard.setOnClickListener {
            val cur = getSelectedLayer() as? ShapeLayer ?: return@setOnClickListener
            AdvanceDialogs.showShapePickerDialog(
                context = context,
                currentLabel = cur.shapeLabel,
                currentWidth = cur.width,
                currentHeight = cur.height,
                currentCornerRadius = cur.cornerRadius
            ) { choice ->
                val latest = getSelectedLayer() as? ShapeLayer ?: return@showShapePickerDialog
                val baseSpan = max(latest.width, latest.height).coerceIn(160f, min(proj.width, proj.height).toFloat().coerceAtLeast(160f))
                val newW: Float
                val newH: Float
                when {
                    choice.id == "line" -> {
                        newW = max(baseSpan, 280f)
                        newH = (newW * 0.08f).coerceIn(14f, 44f)
                    }
                    choice.isSquareVariant -> {
                        val side = if (kotlin.math.abs(latest.width - latest.height) <= max(4f, baseSpan * 0.04f)) latest.width else baseSpan
                        newW = side
                        newH = side
                    }
                    else -> {
                        newW = baseSpan.coerceAtLeast(0.5f)
                        newH = (newW * choice.heightRatioToWidth).coerceAtLeast(0.5f)
                    }
                }
                val nextRadius = choice.defaultCornerRadius
                val (targetX, targetY) = if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
                    canvasStage.viewToProject(canvasStage.width * 0.5f, canvasStage.height * 0.5f)
                } else {
                    latest.x to latest.y
                }
                updateSelectedLayerLive(
                    latest.copy(
                        shapeLabel = choice.shapeLabel,
                        name = choice.label,
                        x = targetX,
                        y = targetY,
                        width = newW,
                        height = newH,
                        cornerRadius = nextRadius,
                        cornerRadii = null
                    )
                )
                radiusSlider.setValue(nextRadius)
                previewIconView.invalidate()
            }
        }
        selectorRow.addView(selectorCard)
        selectorRow.addView(btnFocus)
        left.addView(selectorRow)

        // 2. Radius slider (0..100%)
        radiusSlider = addPixelLabSlider(
            left,
            "radius",
            0,
            100,
            initialShape.cornerRadius.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(cornerRadius = v, cornerRadii = null))
                previewIconView.invalidate()
            }
        }

        // 3. Fill Section: opacity + fill color / gradient
        left.addView(TextView(context).apply {
            text = "Fill"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            setPadding(dp(2), dp(6), dp(2), dp(2))
        })

        addPixelLabSlider(
            left,
            "opacity",
            0,
            100,
            initialShape.fillOpacity.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(fillOpacity = v))
            }
        }

        left.addView(TextView(context).apply {
            text = "fill color :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        })

        addUnifiedColorSection(
            parent = left,
            sectionKey = "shape_inline_fill",
            showEnableToggle = false,
            title = null,
            supportsGradient = true,
            initialGradientMode = (initialShape.effectiveFillType() == FillType.GRADIENT),
            allowImportExport = false,
            currentColor = { (getSelectedLayer() as? ShapeLayer)?.effectiveFillColor() ?: Color.WHITE },
            currentGradient = { (getSelectedLayer() as? ShapeLayer)?.gradient ?: GradientFill() },
            onPickColor = { c ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.COLOR, color = c, textureUri = null))
                }
            },
            onPickGradient = { g ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g, textureUri = null))
                }
            }
        )

        // 4. Stroke Section: stroke width + opacity + stroke color/gradient + 3 join buttons + blur radius
        left.addView(TextView(context).apply {
            text = "Stroke"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            setPadding(dp(2), dp(8), dp(2), dp(2))
        })

        val initStrokeW = if (initialShape.stroke.enabled) initialShape.stroke.width.roundToInt().coerceIn(0, 150) else 0
        addPixelLabSlider(
            left,
            "stroke width",
            0,
            150,
            initStrokeW,
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(
                    cur.copy(stroke = cur.stroke.copy(enabled = v > 0, width = v.toFloat()))
                )
            }
        }

        addPixelLabSlider(
            left,
            "opacity",
            0,
            100,
            initialShape.stroke.opacity.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(opacity = v)))
            }
        }

        left.addView(TextView(context).apply {
            text = "stroke color :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        })

        addUnifiedColorSection(
            parent = left,
            sectionKey = "shape_inline_stroke",
            showEnableToggle = false,
            title = null,
            supportsGradient = true,
            initialGradientMode = (initialShape.stroke.fillType == FillType.GRADIENT),
            allowImportExport = false,
            currentColor = { (getSelectedLayer() as? ShapeLayer)?.stroke?.color ?: Color.BLACK },
            currentGradient = { (getSelectedLayer() as? ShapeLayer)?.stroke?.gradient ?: GradientFill() },
            onPickColor = { c ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(
                        cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = cur.stroke.width > 0f,
                                fillType = FillType.COLOR,
                                color = c
                            )
                        )
                    )
                }
            },
            onPickGradient = { g ->
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    updateSelectedLayerLive(
                        cur.copy(
                            stroke = cur.stroke.copy(
                                enabled = cur.stroke.width > 0f,
                                fillType = FillType.GRADIENT,
                                gradient = g
                            )
                        )
                    )
                }
            }
        )

        // 3 Stroke Join Style Buttons (Round / Bevel / Miter)
        val joinRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(6), 0, dp(4))
        }
        val joinButtons = mutableListOf<View>()
        fun syncJoinButtons() {
            val curJoin = ((getSelectedLayer() as? ShapeLayer)?.stroke?.joinStyle ?: 0).coerceIn(0, 2)
            val activeFill = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
            val offFill = ThemeManager.cardBg(d)
            val offStroke = ThemeManager.borderColor(d)
            for (idx in joinButtons.indices) {
                val active = idx == curJoin
                val v = joinButtons[idx]
                v.background = GradientDrawable().apply {
                    setColor(if (active) activeFill else offFill)
                    cornerRadius = dp(4).toFloat()
                    setStroke(dp(1), if (active) activeFill else offStroke)
                }
                v.tag = active
                v.invalidate()
            }
        }
        for (joinIdx in 0..2) {
            val btn = object : View(context) {
                private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = dp(4).toFloat()
                }
                private val cornerPath = Path()
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    val active = (tag as? Boolean) == true
                    strokeP.color = if (active) Color.WHITE else ThemeManager.textPrimary(d)
                    val l = width * 0.28f
                    val r = width * 0.72f
                    val t = height * 0.28f
                    val b = height * 0.78f
                    when (joinIdx) {
                        0 -> {
                            // Round Join arch
                            strokeP.strokeCap = Paint.Cap.ROUND
                            strokeP.strokeJoin = Paint.Join.ROUND
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t + height * 0.14f)
                            cornerPath.quadTo(l, t, l + width * 0.14f, t)
                            cornerPath.lineTo(r - width * 0.14f, t)
                            cornerPath.quadTo(r, t, r, t + height * 0.14f)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                        1 -> {
                            // Bevel Join chamfered bars
                            strokeP.strokeCap = Paint.Cap.BUTT
                            strokeP.strokeJoin = Paint.Join.BEVEL
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t + height * 0.16f)
                            cornerPath.lineTo(l + width * 0.16f, t)
                            cornerPath.lineTo(r - width * 0.16f, t)
                            cornerPath.lineTo(r, t + height * 0.16f)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                        else -> {
                            // Miter Join square corner
                            strokeP.strokeCap = Paint.Cap.SQUARE
                            strokeP.strokeJoin = Paint.Join.MITER
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t)
                            cornerPath.lineTo(r, t)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(34)).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(joinStyle = joinIdx)))
                        syncJoinButtons()
                    }
                }
            }
            joinButtons.add(btn)
            joinRow.addView(btn)
        }
        syncJoinButtons()
        left.addView(joinRow)

        // Stroke Cap Style Buttons (Butt / Round / Square)
        left.addView(TextView(context).apply {
            text = "stroke cap :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(4), dp(2), dp(2))
        })
        val capRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val capLabels = listOf("Butt", "Round", "Square")
        val capButtons = mutableListOf<TextView>()
        fun syncCapButtons() {
            val curCap = ((getSelectedLayer() as? ShapeLayer)?.stroke?.resolvedCapStyle() ?: 1).coerceIn(0, 2)
            val activeFill = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
            val offFill = ThemeManager.cardBg(d)
            val offStroke = ThemeManager.borderColor(d)
            for (idx in capButtons.indices) {
                val active = idx == curCap
                val tv = capButtons[idx]
                tv.background = GradientDrawable().apply {
                    setColor(if (active) activeFill else offFill)
                    cornerRadius = dp(4).toFloat()
                    setStroke(dp(1), if (active) activeFill else offStroke)
                }
                tv.setTextColor(if (active) Color.WHITE else ThemeManager.textPrimary(d))
            }
        }
        for (capIdx in capLabels.indices) {
            val btn = TextView(context).apply {
                text = capLabels[capIdx]
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(capStyle = capIdx)))
                        syncCapButtons()
                    }
                }
            }
            capButtons.add(btn)
            capRow.addView(btn)
        }
        syncCapButtons()
        left.addView(capRow)

        addPixelLabSlider(
            left,
            "miter limit",
            1,
            20,
            initialShape.stroke.miterLimit.roundToInt().coerceIn(1, 20),
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(miterLimit = v.toFloat())))
            }
        }

        // Dash Pattern presets
        left.addView(TextView(context).apply {
            text = "dash pattern :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(4), dp(2), dp(2))
        })
        val dashRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(2), 0, dp(4))
        }
        val dashPresets = listOf(
            "Solid" to emptyList(),
            "Dash" to listOf(18f, 10f),
            "Dot" to listOf(4f, 10f),
            "Dash-Dot" to listOf(18f, 8f, 4f, 8f)
        )
        val dashButtons = mutableListOf<TextView>()
        fun syncDashButtons() {
            val curDash = (getSelectedLayer() as? ShapeLayer)?.stroke?.dashPattern.orEmpty()
            val curIdx = when {
                curDash.isEmpty() -> 0
                curDash.size >= 4 -> 3
                curDash.firstOrNull()?.let { it <= 6f } == true -> 2
                else -> 1
            }
            val activeFill = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
            val offFill = ThemeManager.cardBg(d)
            val offStroke = ThemeManager.borderColor(d)
            for (idx in dashButtons.indices) {
                val active = idx == curIdx
                val tv = dashButtons[idx]
                tv.background = GradientDrawable().apply {
                    setColor(if (active) activeFill else offFill)
                    cornerRadius = dp(4).toFloat()
                    setStroke(dp(1), if (active) activeFill else offStroke)
                }
                tv.setTextColor(if (active) Color.WHITE else ThemeManager.textPrimary(d))
            }
        }
        for ((label, pat) in dashPresets) {
            val btn = TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        val sw = cur.stroke.width.coerceAtLeast(2f)
                        val scaled = if (pat.isEmpty()) emptyList() else pat.map { (it / 6f) * sw }
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(enabled = cur.stroke.width > 0f, dashPattern = scaled)))
                        syncDashButtons()
                    }
                }
            }
            dashButtons.add(btn)
            dashRow.addView(btn)
        }
        syncDashButtons()
        left.addView(dashRow)

        // Blur Radius slider (0..60)
        addPixelLabSlider(
            left,
            "blur radius",
            0,
            60,
            initialShape.stroke.blurRadius.roundToInt().coerceIn(0, 60),
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(blurRadius = v.toFloat())))
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildArrowEditToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val al = sel as? ArrowLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            (getSelectedLayer() as? ArrowLayer)?.let { cur ->
                val strokeW = if (cur.stroke.enabled) cur.stroke.width else 0f
                val h = ShapePathBuilder.computeArrowBoundsHeight(
                    18f, 48f, ArrowHeadStyle.NONE, ArrowHeadStyle.TRIANGLE, strokeW
                )
                updateSelectedLayerLive(
                    cur.copy(
                        startStyle = ArrowHeadStyle.NONE,
                        endStyle = ArrowHeadStyle.TRIANGLE,
                        headSize = 48f,
                        stemWidth = 18f,
                        height = h
                    )
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        fun addSelectableArrowStyleRow(
            labelPrefix: String,
            getCurStyle: (ArrowLayer) -> ArrowHeadStyle,
            onSelect: (ArrowLayer, ArrowHeadStyle) -> ArrowLayer
        ) {
            val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            bindScrollMemory("pills_arrow_${labelPrefix.lowercase()}", hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            val pills = mutableListOf<Pair<ArrowHeadStyle, TextView>>()
            fun syncPills() {
                val curStyle = (getSelectedLayer() as? ArrowLayer)?.let(getCurStyle)
                for ((st, tv) in pills) {
                    val active = (st == curStyle)
                    tv.setTextColor(ThemeManager.pillTextColor(isDark(), active))
                    tv.background = cardPillDrawable(active)
                }
            }
            for (style in ArrowHeadStyle.entries) {
                val tv = TextView(context).apply {
                    text = "$labelPrefix: ${style.name}"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                    setOnClickListener {
                        (getSelectedLayer() as? ArrowLayer)?.let { cur ->
                            updateSelectedLayerLive(onSelect(cur, style))
                            syncPills()
                        }
                    }
                }
                pills.add(style to tv)
                row.addView(tv)
            }
            syncPills()
            hs.addView(row)
            left.addView(hs)
        }

        fun applyArrowGeometryUpdate(updated: ArrowLayer) {
            val strokeW = if (updated.stroke.enabled) updated.stroke.width else 0f
            val fittedH = ShapePathBuilder.computeArrowBoundsHeight(
                updated.stemWidth,
                updated.headSize,
                updated.startStyle,
                updated.endStyle,
                strokeW
            )
            updateSelectedLayerLive(updated.copy(height = fittedH))
        }

        addSelectableArrowStyleRow("End", { it.endStyle }) { cur, st ->
            val next = cur.copy(endStyle = st)
            val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
            next.copy(
                height = ShapePathBuilder.computeArrowBoundsHeight(
                    next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                )
            )
        }
        addSelectableArrowStyleRow("Start", { it.startStyle }) { cur, st ->
            val next = cur.copy(startStyle = st)
            val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
            next.copy(
                height = ShapePathBuilder.computeArrowBoundsHeight(
                    next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                )
            )
        }
        addPixelLabSlider(left, "stem width", 4, 150, al.stemWidth.toInt().coerceIn(4, 150), { "${it}px" }) { v ->
            (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(stemWidth = v.toFloat())) }
        }
        addPixelLabSlider(left, "head size", 12, 250, al.headSize.toInt().coerceIn(12, 250), { "${it}px" }) { v ->
            (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(headSize = v.toFloat())) }
        }
    }
    return true
}
