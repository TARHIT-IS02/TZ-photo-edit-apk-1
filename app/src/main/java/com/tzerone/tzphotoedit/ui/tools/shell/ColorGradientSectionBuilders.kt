package com.tzerone.tzphotoedit.ui.tools

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.WeakHashMap

internal fun ToolPanelHost.addUnifiedColorSection(
    parent: LinearLayout,
    sectionKey: String,
    showEnableToggle: Boolean,
    initialEnabled: Boolean = true,
    title: String? = null,
    supportsGradient: Boolean = false,
    initialGradientMode: Boolean = false,
    allowImportExport: Boolean = false,
    pinHeader: Boolean = false,
    defaultEnableColor: Int? = null,
    currentColor: () -> Int,
    currentGradient: (() -> GradientFill)? = null,
    onToggleEnabled: ((Boolean) -> Unit)? = null,
    onPickColor: (Int) -> Unit,
    onPickGradient: ((GradientFill) -> Unit)? = null,
    onProvideSwatchRefresher: ((() -> Unit) -> Unit)? = null
): LinearLayout {
    val d = isDark()
    val headerTint = ThemeManager.accentPrimary(d)
    var isEnabledState = if (showEnableToggle) initialEnabled else true
    var isGradientMode = supportsGradient && initialGradientMode

    val selectableBgAttr = TypedValue().also { tv ->
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
    }.resourceId

    fun makeHeaderTextAction(labelText: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = labelText
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.03f
            setTextColor(headerTint)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(5), dp(8), dp(5))
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setOnClickListener { onClick() }
        }
    }

    val contentBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        visibility = View.VISIBLE
        alpha = if (isEnabledState) 1f else 0.58f
    }

    lateinit var renderSwatchesRef: () -> Unit
    lateinit var swatchScrollRef: HorizontalScrollView
    var enableSwitchRef: SwitchMaterial? = null

    val topHeaderRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(36)
        ).apply { bottomMargin = dp(4) }
        setPadding(dp(2), 0, dp(2), 0)
    }

    val btnImport = if (allowImportExport) {
        makeHeaderTextAction("IMPORT") {
            val folderType = if (isGradientMode) {
                AppStorageManager.JsonFolderType.GRADIENTS
            } else {
                AppStorageManager.JsonFolderType.COLORS
            }
            val dlgTitle = if (isGradientMode) "Import Gradients JSON" else "Import Colors JSON"
            Dialogs.showImportJsonSourceDialog(context, dlgTitle, folderType) { raw ->
                runCatching {
                    val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                    when {
                        isGradientMode && imported.gradients.isNotEmpty() && onPickGradient != null -> {
                            onPickGradient(imported.gradients.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                        }
                        imported.colors.isNotEmpty() -> {
                            isGradientMode = false
                            onPickColor(imported.colors.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                        }
                        supportsGradient && imported.gradients.isNotEmpty() && onPickGradient != null -> {
                            isGradientMode = true
                            onPickGradient(imported.gradients.first())
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                            renderSwatchesRef()
                            swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                            Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                        }
                        else -> {
                            Toast.makeText(context, "No valid colors found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure {
                    Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                }
            }
        }
    } else null

    val centerSlot = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    if (showEnableToggle) {
        centerSlot.addView(TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        })
        val sw = SwitchMaterial(context).apply {
            isChecked = initialEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(28)
            )
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                isEnabledState = checked
                contentBox.visibility = View.VISIBLE
                contentBox.alpha = if (checked) 1f else 0.58f
                onToggleEnabled?.invoke(checked)
                if (checked && !isGradientMode && defaultEnableColor != null) {
                    onPickColor(defaultEnableColor)
                    renderSwatchesRef()
                }
                pinnedSlotMap[parent]?.scroll?.let { sc -> sc.post { sc.updateScrollability() } }
            }
        }
        enableSwitchRef = sw
        centerSlot.addView(sw)
    } else if (!title.isNullOrBlank()) {
        centerSlot.addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
        })
    }

    val btnExport = if (allowImportExport) {
        makeHeaderTextAction("EXPORT") {
            if (isGradientMode && currentGradient != null) {
                Dialogs.showExportGradientsSelectionDialog(
                    context = context,
                    activeGradient = currentGradient(),
                    isNested = false
                )
            } else {
                Dialogs.showExportColorsSelectionDialog(
                    context = context,
                    activeColor = currentColor(),
                    isNested = false
                )
            }
        }
    } else null

    if (allowImportExport || showEnableToggle || !title.isNullOrBlank()) {
        if (btnImport != null) topHeaderRow.addView(btnImport)
        topHeaderRow.addView(centerSlot)
        if (btnExport != null) topHeaderRow.addView(btnExport)
        if (pinHeader) {
            pinHeaderRow(parent, topHeaderRow)
        } else {
            parent.addView(topHeaderRow)
        }
    }

    val segAccent = ThemeManager.accentPrimary(d)
    val btnSegColor = TextView(context).apply {
        text = "Color"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(3) }
    }
    val btnSegGrad = TextView(context).apply {
        text = "Gradient"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(3) }
    }
    if (supportsGradient) {
        val segWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setPadding(0, dp(1), 0, dp(6))
            addView(btnSegColor)
            addView(btnSegGrad)
        }
        contentBox.addView(segWrap)
    }

    val outerStripRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) }
    }
    val stripFrame = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#242428") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
        setPadding(dp(5), dp(5), dp(5), dp(5))
    }
    val swatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }
    swatchScrollRef = swatchScroll
    val swatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    swatchScroll.addView(swatchRow)
    stripFrame.addView(swatchScroll)
    bindScrollMemory("unified_swatch_$sectionKey", swatchScroll)

    val plusBtn = TextView(context).apply {
        text = "+"
        textSize = 20f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(if (d) Color.WHITE else ThemeManager.accentPrimary(false))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginStart = dp(7)
        }
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#4A4A52") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
        setOnClickListener {
            if (isGradientMode && currentGradient != null && onPickGradient != null) {
                val prevGrad = currentGradient()
                Dialogs.showGradientMakerDialog(
                    context = context,
                    initial = prevGrad,
                    project = getProject(),
                    onLiveChange = { liveGrad -> onPickGradient(liveGrad) },
                    onCancel = { onPickGradient(prevGrad) },
                    onConfirm = { g ->
                        JsonPresetCodec.saveCustomGradient(context, g)
                        onPickGradient(g)
                        renderSwatchesRef()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            } else {
                val prevCol = currentColor()
                val prevEnabled = isEnabledState
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    initialEnabled = if (showEnableToggle) prevEnabled else true,
                    onDisable = if (showEnableToggle && onToggleEnabled != null) {
                        {
                            enableSwitchRef?.let { sw -> if (sw.isChecked) sw.isChecked = false else onToggleEnabled.invoke(false) }
                            renderSwatchesRef()
                        }
                    } else null,
                    onLiveChange = { liveCol -> onPickColor(liveCol) },
                    onCancel = {
                        onPickColor(prevCol)
                        if (showEnableToggle) {
                            enableSwitchRef?.let { sw -> if (sw.isChecked != prevEnabled) sw.isChecked = prevEnabled }
                        }
                    },
                    onConfirm = { picked ->
                        JsonPresetCodec.saveCustomColor(context, picked)
                        onPickColor(picked)
                        if (showEnableToggle) {
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                        }
                        renderSwatchesRef()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            }
        }
    }

    outerStripRow.addView(stripFrame)
    outerStripRow.addView(plusBtn)
    contentBox.addView(outerStripRow)

    fun createGradientDotView(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val strokeW = dp(1).toFloat()
                val inset = strokeW * 0.6f
                val corner = dp(9).toFloat()
                paint.shader = ShapePathBuilder.createShader(g, inset, inset, width - inset * 2f, height - inset * 2f)
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, paint)
                paint.shader = null
                strokePaint.strokeWidth = strokeW
                strokePaint.color = if (isSel) {
                    if (d) Color.WHITE else ThemeManager.textPrimary(false)
                } else {
                    ThemeManager.borderColor(d)
                }
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(dp(3), dp(1), dp(3), dp(1))
            }
            setOnClickListener { onTap() }
        }
    }

    var shadeBaseColor = currentColor()

    fun renderSwatches() {
        if (supportsGradient) {
            val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
            val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
            btnSegColor.background = GradientDrawable().apply {
                setColor(if (!isGradientMode) actFill else offFill)
                setStroke(dp(1), if (!isGradientMode) actStroke else offStroke)
                cornerRadius = dp(11).toFloat()
            }
            btnSegColor.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            btnSegGrad.background = GradientDrawable().apply {
                setColor(if (isGradientMode) actFill else offFill)
                setStroke(dp(1), if (isGradientMode) actStroke else offStroke)
                cornerRadius = dp(11).toFloat()
            }
            btnSegGrad.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
        }
        swatchRow.removeAllViews()
        if (!isGradientMode) {
            val activeCol = currentColor()
            val allColors = (JsonPresetCodec.loadCustomColors(context) + AppDefaults.defaultColors).distinct()
            for (c in allColors) {
                val isSel = activeCol == c
                val dot = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        setMargins(dp(3), dp(1), dp(3), dp(1))
                    }
                    background = GradientDrawable().apply {
                        cornerRadius = dp(9).toFloat()
                        setColor(c)
                        setStroke(
                            dp(1),
                            if (isSel) (if (d) Color.WHITE else ThemeManager.textPrimary(false))
                            else ThemeManager.borderColor(d)
                        )
                    }
                    setOnClickListener {
                        if (showEnableToggle && !isEnabledState) {
                            enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                        }
                        shadeBaseColor = c
                        onPickColor(c)
                        renderSwatchesRef()
                    }
                }
                swatchRow.addView(dot)
            }
        } else if (currentGradient != null && onPickGradient != null) {
            val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
            val activeGradKey = JsonPresetCodec.gradToWebJson(currentGradient()).toString()
            for (g in allGrads) {
                val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeGradKey
                val dot = createGradientDotView(g, isSel) {
                    if (showEnableToggle && !isEnabledState) {
                        enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
                    }
                    onPickGradient(g)
                    renderSwatchesRef()
                }
                swatchRow.addView(dot)
            }
        }
    }
    renderSwatchesRef = ::renderSwatches

    if (supportsGradient && currentGradient != null && onPickGradient != null) {
        btnSegColor.setOnClickListener {
            isGradientMode = false
            if (showEnableToggle && !isEnabledState) {
                enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
            }
            onPickColor(currentColor())
            renderSwatchesRef()
        }
        btnSegGrad.setOnClickListener {
            isGradientMode = true
            if (showEnableToggle && !isEnabledState) {
                enableSwitchRef?.let { sw -> if (!sw.isChecked) sw.isChecked = true }
            }
            onPickGradient(currentGradient())
            renderSwatchesRef()
        }
    }

    // Live boxy Shades · Tints · Tones variation panel (visible in solid color mode)
    var activeToneTab = 0 // 0 = Shades, 1 = Tints, 2 = Tones
    val toneCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4); bottomMargin = dp(4) }
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#242428") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
    }
    val toneTabRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }
    }
    val toneTabLabels = listOf("Shades", "Tints", "Tones")
    val toneTabViews = ArrayList<TextView>(3)
    val toneSwatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    val toneSwatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    toneSwatchScroll.addView(toneSwatchRow)

    fun blendRgb(base: Int, target: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (Color.red(base) + (Color.red(target) - Color.red(base)) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(base) + (Color.green(target) - Color.green(base)) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(base) + (Color.blue(target) - Color.blue(base)) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(base).coerceAtLeast(255), r, g, b)
    }

    fun refreshTonePanel() {
        toneCard.visibility = if (isGradientMode) View.GONE else View.VISIBLE
        if (isGradientMode) return
        val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
        val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
        val offFill = if (d) Color.parseColor("#2E2E34") else Color.parseColor("#F1F5F9")
        val offStroke = if (d) Color.parseColor("#3E3E44") else ThemeManager.borderColor(false)
        for (i in toneTabViews.indices) {
            val isAct = i == activeToneTab
            toneTabViews[i].background = GradientDrawable().apply {
                setColor(if (isAct) actFill else offFill)
                setStroke(dp(1), if (isAct) actStroke else offStroke)
                cornerRadius = dp(8).toFloat()
            }
            toneTabViews[i].setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
        }
        val baseColor = shadeBaseColor
        val steps = listOf(0.14f, 0.28f, 0.42f, 0.56f, 0.70f, 0.82f, 0.92f)
        val targetColor = when (activeToneTab) {
            0 -> Color.BLACK // Shades
            1 -> Color.WHITE // Tints
            else -> Color.rgb(128, 128, 128) // Tones
        }
        toneSwatchRow.removeAllViews()
        val activeCol = currentColor()
        for (ratio in steps) {
            val c = blendRgb(baseColor, targetColor, ratio)
            val isSel = c == activeCol
            val sw = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(30)).apply {
                    setMargins(dp(3), dp(1), dp(3), dp(1))
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(c)
                    setStroke(
                        dp(1),
                        if (isSel) (if (d) Color.WHITE else ThemeManager.textPrimary(false))
                        else ThemeManager.borderColor(d)
                    )
                }
                setOnClickListener {
                    if (showEnableToggle && !isEnabledState) {
                        enableSwitchRef?.let { s -> if (!s.isChecked) s.isChecked = true }
                    }
                    onPickColor(c)
                    renderSwatches()
                }
            }
            toneSwatchRow.addView(sw)
        }
    }

    for (i in toneTabLabels.indices) {
        val tv = TextView(context).apply {
            text = toneTabLabels[i]
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnClickListener {
                activeToneTab = i
                refreshTonePanel()
            }
        }
        toneTabViews.add(tv)
        toneTabRow.addView(tv)
    }
    toneCard.addView(toneTabRow)
    toneCard.addView(toneSwatchScroll)
    contentBox.addView(toneCard)

    val baseRenderSwatches = ::renderSwatches
    val wrappedRenderSwatches: () -> Unit = {
        baseRenderSwatches()
        refreshTonePanel()
    }
    renderSwatchesRef = wrappedRenderSwatches

    wrappedRenderSwatches()
    onProvideSwatchRefresher?.invoke(wrappedRenderSwatches)
    parent.addView(contentBox)
    return contentBox
}

internal fun ToolPanelHost.addAutoColorGradientSection(
    parent: LinearLayout,
    sectionKey: String,
    modeHeading: String,
    showEnableToggle: Boolean = false,
    initialEnabled: Boolean = true,
    onToggleEnabled: ((Boolean) -> Unit)? = null,
    isAutoMode: () -> Boolean,
    isGradientMode: () -> Boolean,
    currentColor: () -> Int,
    currentGradient: () -> GradientFill,
    onSelectAuto: () -> Unit,
    onSelectColorMode: () -> Unit,
    onSelectGradientMode: () -> Unit,
    onPickColor: (Int) -> Unit,
    onPickGradient: (GradientFill) -> Unit
): LinearLayout {
    val d = isDark()
    val segAccent = ThemeManager.accentPrimary(d)

    fun extractGradientAngle(g: GradientFill): Int {
        val sx = g.startX
        val sy = g.startY
        val ex = g.endX
        val ey = g.endY
        if (sx != null && sy != null && ex != null && ey != null) {
            val deg = (atan2((ey - sy).toDouble(), (ex - sx).toDouble()) * 180.0 / PI).toFloat()
            return (((deg % 360f) + 360f) % 360f).roundToInt() % 360
        }
        return when (g.type) {
            GradientDirection.LINEAR_H -> 0
            GradientDirection.LINEAR_V -> 90
            GradientDirection.LINEAR_DIAG -> (((g.angle % 360f) + 360f) % 360f).roundToInt() % 360
            GradientDirection.RADIAL -> (((g.angle % 360f) + 360f) % 360f).roundToInt() % 360
        }
    }

    fun withRotatedGradientAngle(g: GradientFill, angleDeg: Int): GradientFill {
        val norm = ((angleDeg % 360) + 360) % 360
        val rad = norm * PI.toFloat() / 180f
        val dx = cos(rad) * 0.5f
        val dy = sin(rad) * 0.5f
        return if (g.type == GradientDirection.RADIAL) {
            g.copy(angle = norm.toFloat(), startX = 0.5f, startY = 0.5f, endX = 0.5f + dx, endY = 0.5f + dy)
        } else {
            g.copy(
                type = GradientDirection.LINEAR_DIAG,
                angle = norm.toFloat(),
                startX = 0.5f - dx,
                startY = 0.5f - dy,
                endX = 0.5f + dx,
                endY = 0.5f + dy
            )
        }
    }

    val container = if (showEnableToggle) {
        addEnabledSection(parent, initialEnabled) { en ->
            onToggleEnabled?.invoke(en)
        }
    } else {
        parent
    }

    container.addView(TextView(context).apply {
        text = modeHeading
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textSecondary(d))
        gravity = Gravity.CENTER
        setPadding(0, dp(6), 0, dp(4))
    })

    val segWrap = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(0, dp(1), 0, dp(6))
    }
    fun makeSegBtn(label: String): TextView = TextView(context).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
    }
    val btnAuto = makeSegBtn("Auto")
    val btnColor = makeSegBtn("Color")
    val btnGrad = makeSegBtn("Gradient")
    segWrap.addView(btnAuto)
    segWrap.addView(btnColor)
    segWrap.addView(btnGrad)
    container.addView(segWrap)

    val colorBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (isAutoMode()) View.GONE else View.VISIBLE
    }
    container.addView(colorBox)

    val swatchOuterRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(4) }
    }
    val stripFrame = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#242428") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
        setPadding(dp(5), dp(5), dp(5), dp(5))
    }
    val swatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    val swatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    swatchScroll.addView(swatchRow)
    stripFrame.addView(swatchScroll)
    bindScrollMemory("unified_swatch_$sectionKey", swatchScroll)

    lateinit var gradAngleCtrl: SliderControl
    val gradAngleWrap = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun createGradDot(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            override fun onDraw(canvas: Canvas) {
                val strokeW = dp(1).toFloat()
                val inset = strokeW * 0.6f
                val corner = dp(9).toFloat()
                val w = (width - inset * 2f).coerceAtLeast(1f)
                val h = (height - inset * 2f).coerceAtLeast(1f)
                paint.shader = ShapePathBuilder.createShader(g, inset, inset, w, h)
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, paint)
                paint.shader = null
                strokePaint.strokeWidth = strokeW
                strokePaint.color = if (isSel) {
                    if (d) Color.WHITE else ThemeManager.textPrimary(false)
                } else {
                    ThemeManager.borderColor(d)
                }
                canvas.drawRoundRect(inset, inset, width - inset, height - inset, corner, corner, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                setMargins(dp(4), dp(2), dp(4), dp(2))
            }
            setOnClickListener { onTap() }
        }
    }

    lateinit var refreshUi: () -> Unit

    val plusBtn = TextView(context).apply {
        text = "+"
        textSize = 21f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(if (d) Color.WHITE else ThemeManager.accentPrimary(false))
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            marginStart = dp(7)
        }
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#4A4A52") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
        setOnClickListener {
            if (!isAutoMode() && isGradientMode()) {
                val prevGrad = currentGradient()
                Dialogs.showGradientMakerDialog(
                    context = context,
                    initial = prevGrad,
                    project = getProject(),
                    onLiveChange = { liveGrad ->
                        onPickGradient(liveGrad)
                        gradAngleCtrl.setValue(extractGradientAngle(liveGrad))
                    },
                    onCancel = {
                        onPickGradient(prevGrad)
                        gradAngleCtrl.setValue(extractGradientAngle(prevGrad))
                    },
                    onConfirm = { g ->
                        JsonPresetCodec.saveCustomGradient(context, g)
                        onPickGradient(g)
                        refreshUi()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            } else {
                val prevCol = currentColor()
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    onLiveChange = { liveCol -> onPickColor(liveCol) },
                    onCancel = { onPickColor(prevCol) },
                    onConfirm = { picked ->
                        JsonPresetCodec.saveCustomColor(context, picked)
                        onPickColor(picked)
                        refreshUi()
                        swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                    }
                )
            }
        }
    }

    swatchOuterRow.addView(stripFrame)
    swatchOuterRow.addView(plusBtn)
    // Live boxy Shades · Tints · Tones card for solid color mode
    var activeToneTab = 0
    var autoShadeBaseColor = currentColor()
    val toneCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4); bottomMargin = dp(4) }
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = GradientDrawable().apply {
            setColor(if (d) Color.parseColor("#242428") else ThemeManager.cardElevatedBg(false))
            setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            cornerRadius = dp(11).toFloat()
        }
    }
    val toneTabRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }
    }
    val toneTabLabels = listOf("Shades", "Tints", "Tones")
    val toneTabViews = ArrayList<TextView>(3)
    val toneSwatchScroll = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    val toneSwatchRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    toneSwatchScroll.addView(toneSwatchRow)

    fun blendRgb(base: Int, target: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val r = (Color.red(base) + (Color.red(target) - Color.red(base)) * t).roundToInt().coerceIn(0, 255)
        val g = (Color.green(base) + (Color.green(target) - Color.green(base)) * t).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(base) + (Color.blue(target) - Color.blue(base)) * t).roundToInt().coerceIn(0, 255)
        return Color.argb(Color.alpha(base).coerceAtLeast(255), r, g, b)
    }

    fun refreshTonePanel(isSolidMode: Boolean) {
        toneCard.visibility = if (isSolidMode) View.VISIBLE else View.GONE
        if (!isSolidMode) return
        val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
        val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
        val offFill = if (d) Color.parseColor("#2E2E34") else Color.parseColor("#F1F5F9")
        val offStroke = if (d) Color.parseColor("#3E3E44") else ThemeManager.borderColor(false)
        for (i in toneTabViews.indices) {
            val isAct = i == activeToneTab
            toneTabViews[i].background = GradientDrawable().apply {
                setColor(if (isAct) actFill else offFill)
                setStroke(dp(1), if (isAct) actStroke else offStroke)
                cornerRadius = dp(8).toFloat()
            }
            toneTabViews[i].setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
        }
        val baseColor = autoShadeBaseColor
        val activeCol = currentColor()
        val steps = listOf(0.14f, 0.28f, 0.42f, 0.56f, 0.70f, 0.82f, 0.92f)
        val targetColor = when (activeToneTab) {
            0 -> Color.BLACK
            1 -> Color.WHITE
            else -> Color.rgb(128, 128, 128)
        }
        toneSwatchRow.removeAllViews()
        for (ratio in steps) {
            val c = blendRgb(baseColor, targetColor, ratio)
            val isSel = c == activeCol
            toneSwatchRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(30)).apply {
                    setMargins(dp(3), dp(1), dp(3), dp(1))
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(c)
                    setStroke(
                        dp(1),
                        if (isSel) (if (d) Color.WHITE else ThemeManager.textPrimary(false))
                        else ThemeManager.borderColor(d)
                    )
                }
                setOnClickListener {
                    onPickColor(c)
                    refreshUi()
                }
            })
        }
    }

    for (i in toneTabLabels.indices) {
        val tv = TextView(context).apply {
            text = toneTabLabels[i]
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
            setOnClickListener {
                activeToneTab = i
                refreshTonePanel(!isAutoMode() && !isGradientMode())
            }
        }
        toneTabViews.add(tv)
        toneTabRow.addView(tv)
    }
    toneCard.addView(toneTabRow)
    toneCard.addView(toneSwatchScroll)

    colorBox.addView(swatchOuterRow)
    colorBox.addView(toneCard)
    colorBox.addView(gradAngleWrap)

    gradAngleCtrl = addPixelLabSlider(
        gradAngleWrap,
        "gradient angle",
        0,
        360,
        extractGradientAngle(currentGradient()),
        { "${it}°" }
    ) { ang ->
        onPickGradient(withRotatedGradientAngle(currentGradient(), ang))
    }

    refreshUi = {
        val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
        val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
        val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
        val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
        val mode = when {
            isAutoMode() -> 0
            isGradientMode() -> 2
            else -> 1
        }
        btnAuto.background = GradientDrawable().apply {
            setColor(if (mode == 0) actFill else offFill)
            setStroke(dp(1), if (mode == 0) actStroke else offStroke)
            cornerRadius = dp(10).toFloat()
        }
        btnAuto.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))

        btnColor.background = GradientDrawable().apply {
            setColor(if (mode == 1) actFill else offFill)
            setStroke(dp(1), if (mode == 1) actStroke else offStroke)
            cornerRadius = dp(10).toFloat()
        }
        btnColor.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))

        btnGrad.background = GradientDrawable().apply {
            setColor(if (mode == 2) actFill else offFill)
            setStroke(dp(1), if (mode == 2) actStroke else offStroke)
            cornerRadius = dp(10).toFloat()
        }
        btnGrad.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))

        colorBox.visibility = if (mode == 0) View.GONE else View.VISIBLE
        gradAngleWrap.visibility = if (mode == 2) View.VISIBLE else View.GONE

        swatchRow.removeAllViews()
        if (mode == 1) {
            val activeCol = currentColor()
            val allColors = (JsonPresetCodec.loadCustomColors(context) + AppDefaults.defaultColors).distinct()
            for (c in allColors) {
                val isSel = activeCol == c
                swatchRow.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        setMargins(dp(3), dp(2), dp(3), dp(2))
                    }
                    background = GradientDrawable().apply {
                        cornerRadius = dp(9).toFloat()
                        setColor(c)
                        setStroke(
                            dp(1),
                            if (isSel) (if (d) Color.WHITE else ThemeManager.textPrimary(false))
                            else ThemeManager.borderColor(d)
                        )
                    }
                    setOnClickListener {
                        autoShadeBaseColor = c
                        onPickColor(c)
                        refreshUi()
                    }
                })
            }
        } else if (mode == 2) {
            val activeGrad = currentGradient()
            val activeKey = JsonPresetCodec.gradToWebJson(activeGrad).toString()
            gradAngleCtrl.setValue(extractGradientAngle(activeGrad))
            val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
            for (g in allGrads) {
                val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeKey
                swatchRow.addView(createGradDot(g, isSel) {
                    onPickGradient(g)
                    refreshUi()
                })
            }
        }
        refreshTonePanel(mode == 1)
    }

    btnAuto.setOnClickListener {
        onSelectAuto()
        refreshUi()
    }
    btnColor.setOnClickListener {
        onSelectColorMode()
        refreshUi()
    }
    btnGrad.setOnClickListener {
        onSelectGradientMode()
        refreshUi()
    }
    refreshUi()
    return container
}

