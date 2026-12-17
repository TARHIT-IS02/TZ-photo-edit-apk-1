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

internal fun ToolPanelHost.buildPositionToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val l = getTargetLayers().firstOrNull() ?: sel ?: return true
    var step = 7
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = null
    ) { left ->
        addPixelLabSlider(left, "move by", 1, 200, step, { "${it}px" }) { step = it }
        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(8), 0, dp(2))
        }
        fun addPosBox(iconRes: Int, onClick: () -> Unit) {
            val card = createBoxyGridIconCard(
                iconRes = iconRes,
                active = false,
                forceDarkCardWhiteIcon = true,
                iconSizeDp = 26,
                onClick = onClick
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                    setMargins(dp(4), dp(2), dp(4), dp(2))
                }
            }
            btnRow.addView(card)
        }
        addPosBox(R.drawable.ic_chevron_left) {
            updateTargetLayersLive { it.copyBase(x = it.x - step) }
        }
        addPosBox(R.drawable.ic_chevron_right) {
            updateTargetLayersLive { it.copyBase(x = it.x + step) }
        }
        addPosBox(R.drawable.ic_chevron_up) {
            updateTargetLayersLive { it.copyBase(y = it.y - step) }
        }
        addPosBox(R.drawable.ic_chevron_down) {
            updateTargetLayersLive { it.copyBase(y = it.y + step) }
        }
        left.addView(btnRow)
    }
    return true
}

internal fun ToolPanelHost.buildRelPositionToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    if (getTargetLayers().isEmpty() && sel == null) return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = null
    ) { left ->
        fun align(target: LayerTransformMath.AlignTarget) {
            val ab = getProject().activeArtboard()
            updateTargetLayersLive { cur ->
                val (nx, ny) = LayerTransformMath.alignLayerToCanvasBounds(
                    curX = cur.x - ab.x,
                    curY = cur.y - ab.y,
                    width = cur.width,
                    height = cur.height,
                    rotationDeg = cur.rotation,
                    canvasWidth = ab.width,
                    canvasHeight = ab.height,
                    target = target
                )
                cur.copyBase(x = ab.x + nx, y = ab.y + ny)
            }
        }

        fun addRelBox(row: LinearLayout, iconRes: Int, target: LayerTransformMath.AlignTarget) {
            val card = createBoxyGridIconCard(
                iconRes = iconRes,
                active = false,
                forceDarkCardWhiteIcon = true,
                iconSizeDp = 26
            ) {
                align(target)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(4), dp(3), dp(4), dp(3))
                }
            }
            row.addView(card)
        }

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        addRelBox(row1, R.drawable.ic_align_edge_left, LayerTransformMath.AlignTarget.LEFT)
        addRelBox(row1, R.drawable.ic_align_center_h, LayerTransformMath.AlignTarget.CENTER_H)
        addRelBox(row1, R.drawable.ic_align_edge_right, LayerTransformMath.AlignTarget.RIGHT)

        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        addRelBox(row2, R.drawable.ic_align_edge_top, LayerTransformMath.AlignTarget.TOP)
        addRelBox(row2, R.drawable.ic_align_center_v, LayerTransformMath.AlignTarget.CENTER_V)
        addRelBox(row2, R.drawable.ic_align_edge_bottom, LayerTransformMath.AlignTarget.BOTTOM)

        left.addView(row1)
        left.addView(row2)
    }
    return true
}

internal fun ToolPanelHost.buildRelSizeToolUi(body: LinearLayout, sel: CanvasLayer?, proj: ProjectState): Boolean {
    val l = getTargetLayers().firstOrNull() ?: sel ?: return true
    val ab = proj.activeArtboard()
    val maxPct = 1000
    var maintainRatio = true
    var lockedAspect = (l.width / l.height.coerceAtLeast(0.01f)).coerceAtLeast(0.0001f)
    var wPct = ((l.width / ab.width.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, maxPct)
    var hPct = ((l.height / ab.height.coerceAtLeast(1)) * 100f).roundToInt().coerceIn(1, maxPct)
    var syncing = false

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val snapMap = snapshotBeforeEdit?.layers?.associateBy { it.id }.orEmpty()
            updateTargetLayersLive { cur ->
                val orig = snapMap[cur.id] ?: cur
                if (cur is TextLayer && orig is TextLayer) {
                    cur.copy(fontSize = orig.fontSize, width = orig.width, height = orig.height)
                } else {
                    cur.copyBase(width = orig.width, height = orig.height)
                }
            }
            refreshActiveTool()
        }
    ) { left ->
        lateinit var wSeek: SeekBar
        lateinit var hSeek: SeekBar
        lateinit var wValTv: TextView
        lateinit var hValTv: TextView

        fun applyResizeFromScale(newW: Float, newH: Float) {
            val refBefore = getTargetLayers().firstOrNull() ?: l
            val scaleX = newW / refBefore.width.coerceAtLeast(0.01f)
            val scaleY = newH / refBefore.height.coerceAtLeast(0.01f)
            val isMulti = getTargetLayers().size >= 2
            updateTargetLayersLive { cur ->
                val targetW = if (isMulti && cur.id != refBefore.id) (cur.width * scaleX).coerceAtLeast(0.5f) else newW.coerceAtLeast(0.5f)
                val targetH = if (isMulti && cur.id != refBefore.id) (cur.height * scaleY).coerceAtLeast(0.5f) else newH.coerceAtLeast(0.5f)
                if (cur is TextLayer) {
                    val hScale = targetH / cur.height.coerceAtLeast(0.01f)
                    val probe = cur.copy(
                        fontSize = (cur.fontSize * hScale).coerceAtLeast(0.5f),
                        width = targetW,
                        height = targetH
                    )
                    if (maintainRatio && cur.curve == 0) {
                        val (_, measuredH) = PixelLabRenderer.measureWrappedTextBounds(probe, targetW, context)
                        probe.copy(height = measuredH)
                    } else {
                        probe
                    }
                } else {
                    cur.copyBase(width = targetW, height = targetH)
                }
            }
        }

        val d = isDark()
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isSoundEffectsEnabled = false
            setPadding(0, dp(2), 0, dp(6))
        }
        headerRow.addView(TextView(context).apply {
            text = "Maintain Ratio : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        })
        val swRatio = SwitchMaterial(context).apply {
            isChecked = maintainRatio
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                maintainRatio = checked
                if (checked) {
                    (getTargetLayers().firstOrNull() ?: getSelectedLayer())?.let { cur ->
                        lockedAspect = (cur.width / cur.height.coerceAtLeast(0.01f)).coerceAtLeast(0.0001f)
                    }
                }
            }
        }
        headerRow.addView(swRatio)
        left.addView(headerRow)

        fun applyFromWidthPct(targetW: Int) {
            val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: return
            val curAb = getProject().activeArtboard()
            val res = LayerTransformMath.resizeFromWidthPct(
                widthPct = targetW,
                curHeightPx = cur.height,
                canvasWidth = curAb.width,
                canvasHeight = curAb.height,
                maintainRatio = maintainRatio,
                lockedAspect = lockedAspect,
                maxPct = maxPct
            )
            wPct = res.widthPct
            hPct = res.heightPct
            syncing = true
            wSeek.progress = wPct - 1
            wValTv.text = "${wPct}%"
            if (maintainRatio) {
                hSeek.progress = hPct - 1
                hValTv.text = "${hPct}%"
            }
            syncing = false
            applyResizeFromScale(res.widthPx, res.heightPx)
        }

        fun applyFromHeightPct(targetH: Int) {
            val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: return
            val curAb = getProject().activeArtboard()
            val res = LayerTransformMath.resizeFromHeightPct(
                heightPct = targetH,
                curWidthPx = cur.width,
                canvasWidth = curAb.width,
                canvasHeight = curAb.height,
                maintainRatio = maintainRatio,
                lockedAspect = lockedAspect,
                maxPct = maxPct
            )
            wPct = res.widthPct
            hPct = res.heightPct
            syncing = true
            hSeek.progress = hPct - 1
            hValTv.text = "${hPct}%"
            if (maintainRatio) {
                wSeek.progress = wPct - 1
                wValTv.text = "${wPct}%"
            }
            syncing = false
            applyResizeFromScale(res.widthPx, res.heightPx)
        }

        fun buildCompactPctRow(
            label: String,
            initPct: Int,
            onStep: (Int) -> Unit,
            onBind: (SeekBar, TextView) -> Unit
        ) {
            val block = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(2), 0, dp(4))
            }
            val lblRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), 0, dp(2), dp(2))
            }
            lblRow.addView(TextView(context).apply {
                text = "$label : "
                textSize = 12.5f
                setTextColor(ThemeManager.textSecondary(d))
            })
            val tvVal = TextView(context).apply {
                text = "${initPct}%"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accentBlue())
            }
            lblRow.addView(tvVal)
            block.addView(lblRow)

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val seek = SeekBar(context).apply {
                max = maxPct - 1
                progress = (initPct - 1).coerceIn(0, maxPct - 1)
                minimumHeight = 0
                ThemeManager.applySeekBarTheme(this, d)
                layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser && !syncing) {
                            onStep(p + 1)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {
                        sb?.parent?.requestDisallowInterceptTouchEvent(true)
                        RenderCacheManager.setInteractiveDrag(true)
                    }
                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        sb?.parent?.requestDisallowInterceptTouchEvent(false)
                        RenderCacheManager.setInteractiveDrag(false)
                    }
                })
            }
            val btnMinus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_minus)
                setColorFilter(ThemeManager.textPrimary(d))
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener {
                    val next = (seek.progress + 1 - 1).coerceIn(1, maxPct)
                    onStep(next)
                }
            }
            val btnPlus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_plus_simple)
                setColorFilter(ThemeManager.textPrimary(d))
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener {
                    val next = (seek.progress + 1 + 1).coerceIn(1, maxPct)
                    onStep(next)
                }
            }
            row.addView(btnMinus)
            row.addView(seek)
            row.addView(btnPlus)
            block.addView(row)
            left.addView(block)
            onBind(seek, tvVal)
        }

        buildCompactPctRow("width", wPct, ::applyFromWidthPct) { s, tv ->
            wSeek = s
            wValTv = tv
        }
        buildCompactPctRow("height", hPct, ::applyFromHeightPct) { s, tv ->
            hSeek = s
            hValTv = tv
        }
    }
    return true
}

internal fun ToolPanelHost.buildOpacityToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val l = getTargetLayers().firstOrNull() ?: sel ?: return true
    val onResetOpacity = {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(opacity = 100, fillOpacity = 100, stroke = cur.stroke.copy(opacity = 100))
                is ShapeLayer -> cur.copy(opacity = 100, fillOpacity = 100, stroke = cur.stroke.copy(opacity = 100))
                else -> cur.copyBase(opacity = 100)
            }
        }
        refreshActiveTool()
    }
    when (l) {
        is TextLayer, is ShapeLayer -> {
            val initOpacity = l.opacity.coerceIn(0, 100)
            val initFillOp = when (l) {
                is TextLayer -> l.fillOpacity.coerceIn(0, 100)
                is ShapeLayer -> l.fillOpacity.coerceIn(0, 100)
                else -> 100
            }
            val initStrokeOp = when (l) {
                is TextLayer -> l.stroke.opacity.coerceIn(0, 100)
                is ShapeLayer -> l.stroke.opacity.coerceIn(0, 100)
                else -> 100
            }
            buildPopupShell(body, centerVertically = false, onReset = onResetOpacity) { left ->
                addPixelLabSlider(left, "opacity", 0, 100, initOpacity, { "$it%" }) { v ->
                    updateTargetLayersLive { cur -> cur.copyBase(opacity = v) }
                }
                addPixelLabSlider(left, "fill opacity", 0, 100, initFillOp, { "$it%" }) { v ->
                    updateTargetLayersLive { cur ->
                        when (cur) {
                            is TextLayer -> cur.copy(fillOpacity = v)
                            is ShapeLayer -> cur.copy(fillOpacity = v)
                            else -> cur
                        }
                    }
                }
                addPixelLabSlider(left, "stroke opacity", 0, 100, initStrokeOp, { "$it%" }) { v ->
                    updateTargetLayersLive { cur ->
                        when (cur) {
                            is TextLayer -> cur.copy(stroke = cur.stroke.copy(opacity = v))
                            is ShapeLayer -> cur.copy(stroke = cur.stroke.copy(opacity = v))
                            else -> cur
                        }
                    }
                }
            }
        }
        else -> {
            buildPopupShell(body, onReset = onResetOpacity) { left ->
                addPixelLabSlider(left, "opacity", 0, 100, l.opacity.coerceIn(0, 100), { "$it%" }) { v ->
                    updateTargetLayersLive { it.copyBase(opacity = v) }
                }
            }
        }
    }
    return true
}
