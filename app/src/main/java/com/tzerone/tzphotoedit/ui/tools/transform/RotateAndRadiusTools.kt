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

internal fun ToolPanelHost.buildRotateToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val targets = getTargetLayers()
    val l = targets.firstOrNull() ?: sel ?: return true
    val isMulti = targets.size >= 2
    val origins = if (isMulti) {
        targets.map {
            MultiSelectAndArtboardMath.LayerOriginSnapshot(
                id = it.id,
                x = it.x,
                y = it.y,
                width = it.width,
                height = it.height,
                rotation = it.rotation,
                fontSize = (it as? TextLayer)?.fontSize ?: 0f
            )
        }
    } else emptyList()
    val pivot = if (isMulti) MultiSelectAndArtboardMath.computeLayersUnionBounds(targets) else null
    val originRotations = origins.map { it.rotation }
    val snapSingle = { v: Int ->
        if (AppSettingsStore.get(context).rotationSnapEnabled) {
            LayerTransformMath.snapRotationAngle45(v.toFloat()).angleDeg.roundToInt()
        } else v
    }
    val snapGroupDelta = { v: Int ->
        if (AppSettingsStore.get(context).rotationSnapEnabled) {
            val snapped = MultiSelectAndArtboardMath.snapGroupRotationDelta(
                rawDeltaDeg = v.toFloat(),
                originRotations = originRotations,
                snapEnabled = true
            ).deltaDeg.roundToInt()
            if (v < 0 && snapped == 180) -180 else snapped
        } else v
    }
    buildPopupShell(
        body = body,
        onReset = {
            if (isMulti) {
                val origMap = origins.associateBy { it.id }
                updateTargetLayersLive { cur ->
                    val o = origMap[cur.id]
                    if (o != null) cur.copyBase(x = o.x, y = o.y, rotation = 0f) else cur.copyBase(rotation = 0f)
                }
            } else {
                updateTargetLayersLive { it.copyBase(rotation = 0f) }
            }
            refreshActiveTool()
        }
    ) { left ->
        fun applyRotateAngle(deg: Int) {
            if (isMulti && pivot != null) {
                val poses = MultiSelectAndArtboardMath.computeGroupRotateTransform(
                    origins = origins,
                    pivotX = pivot.centerX,
                    pivotY = pivot.centerY,
                    deltaDeg = deg.toFloat()
                )
                val curProj = getProject()
                val nextLayers = curProj.layers.map { cur ->
                    val pose = poses[cur.id]
                    if (pose != null) cur.copyBase(x = pose.x, y = pose.y, rotation = pose.rotation) else cur
                }
                updateProjectLive(curProj.copy(layers = nextLayers))
            } else {
                updateTargetLayersLive { it.copyBase(rotation = deg.toFloat()) }
            }
        }

        val rotSliderCtrl = if (isMulti && pivot != null) {
            addPixelLabSlider(left, "angle", -180, 180, 0, { "${it}°" }, valueTransform = snapGroupDelta) { delta ->
                applyRotateAngle(delta)
            }
        } else {
            addPixelLabSlider(left, "angle", -180, 180, l.rotation.roundToInt(), { "${it}°" }, valueTransform = snapSingle) { v ->
                applyRotateAngle(v)
            }
        }

        val quickAngles = listOf(-180, -90, -45, 0, 45, 90, 180)
        val angleScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(4), 0, dp(2))
        }
        val angleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val d = isDark()
        var zeroBtn: TextView? = null
        val curDeg = if (isMulti) 0 else l.rotation.roundToInt()
        val angleButtons = LinkedHashMap<Int, TextView>(quickAngles.size)
        fun syncAnglePills(activeDeg: Int) {
            for ((ang, tv) in angleButtons) {
                val act = ang == activeDeg
                tv.background = cardPillDrawable(act)
                tv.setTextColor(ThemeManager.pillTextColor(d, act))
            }
        }
        for (ang in quickAngles) {
            val label = when {
                ang > 0 -> "+${ang}°"
                ang < 0 -> "−${-ang}°"
                else -> "0°"
            }
            val pill = TextView(context).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minWidth = dp(58)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(46)
                ).apply {
                    setMargins(dp(4), dp(3), dp(4), dp(3))
                }
                setOnClickListener {
                    rotSliderCtrl.setValue(ang)
                    applyRotateAngle(ang)
                    syncAnglePills(ang)
                }
            }
            if (ang == 0) zeroBtn = pill
            angleButtons[ang] = pill
            angleRow.addView(pill)
        }
        syncAnglePills(curDeg)
        angleScroll.addView(angleRow)
        left.addView(angleScroll)
        angleScroll.post {
            val zb = zeroBtn ?: return@post
            val targetX = (zb.left + zb.width / 2) - angleScroll.width / 2
            angleScroll.scrollTo(targetX.coerceAtLeast(0), 0)
        }
    }
    return true
}

internal fun ToolPanelHost.buildThreeDRotateToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val l = getTargetLayers().firstOrNull() ?: sel ?: return true
    val snapDeg = { v: Int ->
        if (AppSettingsStore.get(context).rotationSnapEnabled) {
            LayerTransformMath.snapAngleMagnetic(v.toFloat()).roundToInt()
        } else v
    }
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { it.copyBase(rotX = 0f, rotY = 0f, rotation = 0f) }
            refreshActiveTool()
        }
    ) { left ->
        addPixelLabSlider(left, "x axis", -360, 360, l.rotX.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
            updateTargetLayersLive { it.copyBase(rotX = v.toFloat()) }
        }
        addPixelLabSlider(left, "y axis", -360, 360, l.rotY.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
            updateTargetLayersLive { it.copyBase(rotY = v.toFloat()) }
        }
        addPixelLabSlider(left, "z axis", -360, 360, l.rotation.roundToInt(), { "${it}°" }, valueTransform = snapDeg) { v ->
            updateTargetLayersLive { it.copyBase(rotation = v.toFloat()) }
        }
    }
    return true
}

internal fun ToolPanelHost.openRadiusSheet(body: LinearLayout, isBackground: Boolean = false) {
    val proj = getProject()
    val activeAb = proj.activeArtboard()
    val targets = if (isBackground) emptyList() else getTargetLayers().filter {
        it is ImageLayer || (it is ShapeLayer && it.shapeLabel == BoundedShapeLabel.RECT)
    }
    val layer = if (isBackground) null else (targets.firstOrNull() ?: getSelectedLayer())
    val isImage = layer is ImageLayer
    val isRectShape = layer is ShapeLayer && layer.shapeLabel == BoundedShapeLabel.RECT
    if (!isBackground && !isImage && !isRectShape) return

    val maxR = if (isBackground || layer == null) {
        (min(activeAb.width, activeAb.height) / 2f).roundToInt().coerceAtLeast(1)
    } else {
        (min(layer.width, layer.height) / 2f).roundToInt().coerceAtLeast(1)
    }

    val rawEnabled = when {
        isBackground -> activeAb.background.cornerEnabled
        layer is ImageLayer -> layer.cornerEnabled
        layer is ShapeLayer -> layer.cornerEnabled
        else -> listOf(true, true, true, true)
    }
    val enabled = BooleanArray(4) { idx -> rawEnabled.getOrElse(idx) { true } }

    val radii = when {
        isBackground -> RadiusToolMath.effectiveInitialRadii(
            activeAb.background.cornerRadii,
            0,
            rawEnabled,
            maxR
        )
        layer is ImageLayer -> RadiusToolMath.effectiveInitialRadii(
            layer.cornerRadii,
            0,
            rawEnabled,
            maxR
        )
        layer is ShapeLayer -> RadiusToolMath.effectiveInitialRadii(
            layer.cornerRadii,
            layer.cornerRadius,
            rawEnabled,
            maxR
        )
        else -> FloatArray(4)
    }

    var locked = when {
        isBackground -> activeAb.background.cornerLocked
        layer is ImageLayer -> layer.cornerLocked
        layer is ShapeLayer -> layer.cornerLocked
        else -> true
    }
    var lastEditedCorner = 0

    fun applyRadiusChanges() {
        val radiiList = radii.toList()
        val enabledList = enabled.toList()
        if (isBackground) {
            val curProj = getProject()
            updateProjectLive(
                curProj.withActiveArtboardUpdated { ab ->
                    ab.copy(
                        background = ab.background.copy(
                            cornerRadii = radiiList,
                            cornerEnabled = enabledList,
                            cornerLocked = locked
                        )
                    )
                }
            )
            return
        }
        updateTargetLayersLive { cur ->
            when (cur) {
                is ImageLayer -> cur.copy(
                    cornerRadii = radiiList,
                    cornerEnabled = enabledList,
                    cornerLocked = locked
                )
                is ShapeLayer -> if (cur.shapeLabel == BoundedShapeLabel.RECT) {
                    cur.copy(
                        cornerRadius = 0,
                        cornerRadii = radiiList,
                        cornerEnabled = enabledList,
                        cornerLocked = locked
                    )
                } else cur
                else -> cur
            }
        }
    }

    val d = isDark()
    val lockAccentBlue = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")
    val seekBars = arrayOfNulls<SeekBar>(4)
    val valLabels = arrayOfNulls<TextView>(4)
    var updatingUi = false

    fun syncCornerRows() {
        updatingUi = true
        for (i in 0..3) {
            val r = radii[i].roundToInt().coerceIn(0, maxR)
            seekBars[i]?.progress = r
            valLabels[i]?.text = "$r"
        }
        updatingUi = false
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            RadiusToolMath.resetAll(radii, enabled)
            syncCornerRows()
            applyRadiusChanges()
        }
    ) { left ->
        left.clipChildren = false
        left.clipToPadding = false
        val lockHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            isClickable = true
            isSoundEffectsEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(32)
            )
        }

        val lockBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            contentDescription = "Lock All Corners"
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(28))
        }
        val lockIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        lockBtn.addView(lockIcon)

        fun refreshLockUi() {
            lockBtn.background = GradientDrawable().apply {
                if (locked) {
                    setColor(lockAccentBlue)
                } else {
                    setColor(ThemeManager.cardBg(d))
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
                cornerRadius = dp(999).toFloat()
            }
            lockIcon.setImageResource(if (locked) R.drawable.ic_lock else R.drawable.ic_unlock)
            lockIcon.setColorFilter(if (locked) Color.WHITE else ThemeManager.textPrimary(d))
        }
        refreshLockUi()

        lockBtn.setOnClickListener {
            locked = !locked
            if (locked) {
                RadiusToolMath.syncOnLockEnabled(radii, enabled, lastEditedCorner, maxR)
                syncCornerRows()
            }
            refreshLockUi()
            applyRadiusChanges()
        }
        lockHeaderRow.addView(lockBtn)
        pinHeaderRow(left, lockHeaderRow, horizontalPadDp = 12, topPadDp = 4)

        val specs = RadiusToolMath.CORNER_SPECS
        specs.forEachIndexed { idx, spec ->
            val cornerIdx = spec.cornerIndex
            val isLast = idx == specs.lastIndex
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
                isClickable = true
                isFocusable = false
                isSoundEffectsEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(52)
                ).apply {
                    if (!isLast) bottomMargin = dp(4)
                }
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }

            val icon = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                    marginEnd = dp(8)
                }
                setImageResource(R.drawable.ic_radius)
                setColorFilter(ThemeManager.textPrimary(d))
                scaleType = ImageView.ScaleType.FIT_CENTER
                scaleX = spec.iconScaleX
                scaleY = spec.iconScaleY
                contentDescription = "${spec.label} Corner Radius"
            }

            val tvVal = TextView(context).apply {
                text = "${radii[cornerIdx].roundToInt().coerceIn(0, maxR)}"
                textSize = 15f
                setTextColor(ThemeManager.textPrimary(d))
                gravity = Gravity.CENTER
                minWidth = dp(38)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(4) }
            }

            val sb = SeekBar(context).apply {
                max = maxR
                progress = radii[cornerIdx].roundToInt().coerceIn(0, maxR)
                minimumHeight = 0
                ThemeManager.applySeekBarTheme(this, d)
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                        if (!fromUser || updatingUi) return
                        lastEditedCorner = cornerIdx
                        RadiusToolMath.applyCornerChange(
                            radii = radii,
                            enabled = enabled,
                            cornerIndex = cornerIdx,
                            newValue = p.toFloat(),
                            locked = locked,
                            maxRadius = maxR
                        )
                        syncCornerRows()
                        applyRadiusChanges()
                    }
                    override fun onStartTrackingTouch(s: SeekBar?) {
                        s?.parent?.requestDisallowInterceptTouchEvent(true)
                        RenderCacheManager.setInteractiveDrag(true)
                    }
                    override fun onStopTrackingTouch(s: SeekBar?) {
                        s?.parent?.requestDisallowInterceptTouchEvent(false)
                        RenderCacheManager.setInteractiveDrag(false)
                    }
                })
            }

            fun stepCornerBy(delta: Int) {
                lastEditedCorner = cornerIdx
                val next = (radii[cornerIdx].roundToInt() + delta).coerceIn(0, maxR)
                RadiusToolMath.applyCornerChange(
                    radii = radii,
                    enabled = enabled,
                    cornerIndex = cornerIdx,
                    newValue = next.toFloat(),
                    locked = locked,
                    maxRadius = maxR
                )
                syncCornerRows()
                applyRadiusChanges()
            }

            val btnMinus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_minus)
                setColorFilter(ThemeManager.textPrimary(d))
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepCornerBy(-1) }
            }

            val btnPlus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_plus_simple)
                setColorFilter(ThemeManager.textPrimary(d))
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepCornerBy(1) }
            }

            seekBars[cornerIdx] = sb
            valLabels[cornerIdx] = tvVal

            row.addView(icon)
            row.addView(btnMinus)
            row.addView(sb)
            row.addView(btnPlus)
            row.addView(tvVal)
            left.addView(row)
        }
    }
}
