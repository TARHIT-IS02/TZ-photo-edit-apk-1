package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextBackgroundConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildTextSizeToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(fontSize = 96f), cur, context) else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addPixelLabSlider(left, "size", 1, 1200, tl.fontSize.toInt().coerceIn(1, 1200), { "${it}px" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(fontSize = v.toFloat()), cur, context) else cur
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildPaddingToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val target = getTargetLayers().firstOrNull {
        it is TextLayer || it is ImageLayer || it is ShapeLayer
    } ?: sel ?: return true

    fun readPad(l: CanvasLayer): com.tzerone.tzphotoedit.model.LayerPaddingConfig = when (l) {
        is TextLayer -> l.boxPadding
        is ImageLayer -> l.boxPadding
        is ShapeLayer -> l.boxPadding
        else -> com.tzerone.tzphotoedit.model.LayerPaddingConfig()
    }

    fun applyPad(
        transform: (com.tzerone.tzphotoedit.model.LayerPaddingConfig) -> com.tzerone.tzphotoedit.model.LayerPaddingConfig
    ) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> {
                    val next = transform(cur.boxPadding)
                    val effL = if (next.enabled) (12f + next.left).coerceIn(0f, 360f) else 12f
                    val effR = if (next.enabled) (12f + next.right).coerceIn(0f, 360f) else 12f
                    PixelLabRenderer.remeasureTextLayer(
                        cur.copy(boxPadding = next, paddingLeft = effL, paddingRight = effR),
                        cur,
                        context
                    )
                }
                is ImageLayer -> cur.copy(boxPadding = transform(cur.boxPadding))
                is ShapeLayer -> cur.copy(boxPadding = transform(cur.boxPadding))
                else -> cur
            }
        }
    }

    val initPad = readPad(target)
    var isLocked = initPad.locked
    val d = isDark()
    val lockAccentBlue = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            applyPad {
                com.tzerone.tzphotoedit.model.LayerPaddingConfig(
                    enabled = false,
                    locked = true,
                    top = 0f,
                    bottom = 0f,
                    left = 0f,
                    right = 0f
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, initPad.enabled) { en ->
            applyPad { it.copy(enabled = en) }
        }

        // Modern boxy mode cards matching Relative Position / Align theme
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(2) }
        }

        val slidersContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }
        val presetValues = listOf(0, 8, 16, 24, 40, 64)
        val presetBtns = ArrayList<TextView>(presetValues.size)

        lateinit var btnLockedMode: LinearLayout
        lateinit var btnUnlockedMode: LinearLayout

        fun refreshPresetChips() {
            val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
            val allEqual = curPad.top == curPad.bottom && curPad.bottom == curPad.left && curPad.left == curPad.right
            val activeVal = if (allEqual && curPad.enabled) curPad.top.roundToInt() else -1
            for (i in presetValues.indices) {
                val isAct = presetValues[i] == activeVal
                presetBtns[i].background = GradientDrawable().apply {
                    setColor(
                        if (isAct) ThemeManager.accentSoftBg(d)
                        else ThemeManager.cardElevatedBg(d)
                    )
                    cornerRadius = dp(9).toFloat()
                    setStroke(
                        dp(1),
                        if (isAct) lockAccentBlue else ThemeManager.borderColor(d)
                    )
                }
                presetBtns[i].setTextColor(
                    if (isAct) (if (d) Color.WHITE else lockAccentBlue)
                    else ThemeManager.textPrimary(d)
                )
            }
        }

        fun refreshLockVisual() {
            styleProBoxyCard(btnLockedMode, isLocked)
            styleProBoxyCard(btnUnlockedMode, !isLocked)
            refreshPresetChips()
        }

        fun rebuildSliders() {
            slidersContainer.removeAllViews()
            val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
            if (isLocked) {
                val avg = ((curPad.top + curPad.bottom + curPad.left + curPad.right) / 4f)
                    .roundToInt().coerceIn(0, 300)
                addPixelLabSlider(slidersContainer, "padding (all sides)", 0, 300, avg, { "${it}px" }) { v ->
                    val fv = v.toFloat()
                    applyPad {
                        it.copy(enabled = true, locked = true, top = fv, bottom = fv, left = fv, right = fv)
                    }
                    refreshPresetChips()
                }
            } else {
                addPixelLabSlider(slidersContainer, "top (up)", 0, 300, curPad.top.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, top = v.toFloat()) }
                    refreshPresetChips()
                }
                addPixelLabSlider(slidersContainer, "bottom (down)", 0, 300, curPad.bottom.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, bottom = v.toFloat()) }
                    refreshPresetChips()
                }
                addPixelLabSlider(slidersContainer, "left", 0, 300, curPad.left.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, left = v.toFloat()) }
                    refreshPresetChips()
                }
                addPixelLabSlider(slidersContainer, "right", 0, 300, curPad.right.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, right = v.toFloat()) }
                    refreshPresetChips()
                }
            }
            refreshPanelScroll(left)
        }

        btnLockedMode = createProBoxyCard(
            iconRes = R.drawable.ic_padding_all,
            label = "All Sides",
            active = isLocked,
            widthDp = 0,
            heightDp = 58
        ) {
            if (!isLocked) {
                isLocked = true
                val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
                val uni = maxOf(curPad.top, curPad.bottom, curPad.left, curPad.right)
                applyPad { it.copy(locked = true, top = uni, bottom = uni, left = uni, right = uni) }
                refreshLockVisual()
                rebuildSliders()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginEnd = dp(4) }
        }

        btnUnlockedMode = createProBoxyCard(
            iconRes = R.drawable.ic_padding_directional,
            label = "Directional",
            active = !isLocked,
            widthDp = 0,
            heightDp = 58
        ) {
            if (isLocked) {
                isLocked = false
                applyPad { it.copy(locked = false) }
                refreshLockVisual()
                rebuildSliders()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { marginStart = dp(4) }
        }

        modeRow.addView(btnLockedMode)
        modeRow.addView(btnUnlockedMode)

        for (pv in presetValues) {
            val chip = TextView(context).apply {
                text = "${pv}"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    val fv = pv.toFloat()
                    applyPad {
                        it.copy(enabled = pv > 0, locked = true, top = fv, bottom = fv, left = fv, right = fv)
                    }
                    isLocked = true
                    refreshLockVisual()
                    rebuildSliders()
                }
            }
            presetBtns.add(chip)
            presetRow.addView(chip)
        }
        content.addView(slidersContainer)
        content.addView(presetRow)
        content.addView(modeRow)

        refreshLockVisual()
        rebuildSliders()

        content.addView(TextView(context).apply {
            text = "Expands bounding-box margin without resizing subject so blur and effects never clip."
            textSize = 10.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        })
    }
    return true
}

internal fun ToolPanelHost.buildTextStyleToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) {
                    PixelLabRenderer.remeasureTextLayer(
                        cur.copy(bold = false, italic = false, underline = false, strikethrough = false),
                        cur,
                        context
                    )
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        fun applyStyleUpdate(transform: (TextLayer) -> TextLayer) {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(transform(cur), cur, context) else cur
            }
        }

        lateinit var cardBold: LinearLayout
        lateinit var cardItalic: LinearLayout
        lateinit var cardUnderline: LinearLayout
        lateinit var cardStrike: LinearLayout

        fun syncCards() {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            styleBoxyGridIconCard(cardBold, cur.bold)
            styleBoxyGridIconCard(cardItalic, cur.italic)
            styleBoxyGridIconCard(cardUnderline, cur.underline)
            styleBoxyGridIconCard(cardStrike, cur.strikethrough)
        }

        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeBox(iconRes: Int, active: Boolean, onClick: () -> Unit): LinearLayout {
            return createBoxyGridIconCard(
                iconRes = iconRes,
                active = active,
                forceDarkCardWhiteIcon = false,
                iconSizeDp = 24,
                onClick = onClick
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                    setMargins(dp(4), dp(3), dp(4), dp(3))
                }
            }
        }

        cardBold = makeBox(R.drawable.ic_text_bold, tl.bold) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(bold = !cur.bold) }
            syncCards()
        }
        cardItalic = makeBox(R.drawable.ic_text_italic, tl.italic) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(italic = !cur.italic) }
            syncCards()
        }
        cardUnderline = makeBox(R.drawable.ic_text_underline, tl.underline) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(underline = !cur.underline) }
            syncCards()
        }
        cardStrike = makeBox(R.drawable.ic_text_strikethrough, tl.strikethrough) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(strikethrough = !cur.strikethrough) }
            syncCards()
        }

        row1.addView(cardBold)
        row1.addView(cardItalic)
        row2.addView(cardUnderline)
        row2.addView(cardStrike)
        left.addView(row1)
        left.addView(row2)
    }
    return true
}

internal fun ToolPanelHost.buildTextCurveToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(curve = 0), cur, context) else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addPixelLabSlider(left, "bending", -100, 100, tl.curve, { "${it}°" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(curve = v), cur, context) else cur
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildTextBgToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    fun updateTextBg(transform: (TextBackgroundConfig) -> TextBackgroundConfig) {
        updateTargetLayersLive { cur ->
            if (cur is TextLayer) {
                val next = cur.copy(background = transform(cur.background))
                PixelLabRenderer.remeasureTextLayer(next, cur, context)
            } else cur
        }
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateTextBg { TextBackgroundConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addUnifiedColorSection(
            parent = left,
            sectionKey = "text_bg",
            showEnableToggle = true,
            initialEnabled = tl.background.enabled,
            supportsGradient = true,
            initialGradientMode = tl.background.fillType == FillType.GRADIENT,
            currentColor = { ((getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer)?.background?.color ?: tl.background.color },
            currentGradient = { ((getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer)?.background?.gradient ?: tl.background.gradient },
            onToggleEnabled = { en ->
                updateTextBg { it.copy(enabled = en) }
            },
            onPickColor = { c ->
                updateTextBg { it.copy(enabled = true, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateTextBg { it.copy(enabled = true, fillType = FillType.GRADIENT, gradient = g) }
            }
        )
        addPixelLabSlider(content, "corner radius", 0, 200, tl.background.radius.toInt().coerceIn(0, 200), { "${it}px" }) { v ->
            updateTextBg { it.copy(enabled = true, radius = v.toFloat()) }
        }
        addPixelLabSlider(content, "background size", 0, 500, tl.background.size.coerceIn(0, 500), { "$it%" }) { v ->
            updateTextBg { it.copy(enabled = true, size = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildTextAlignToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) cur.copy(align = 1) else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun rebuild() {
            row.removeAllViews()
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            fun addAlignBox(iconRes: Int, alignValue: Int) {
                val card = createBoxyGridIconCard(
                    iconRes = iconRes,
                    active = cur.align == alignValue,
                    forceDarkCardWhiteIcon = true,
                    iconSizeDp = 26
                ) {
                    updateTargetLayersLive { if (it is TextLayer) it.copy(align = alignValue) else it }
                    rebuild()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                        setMargins(dp(4), dp(3), dp(4), dp(3))
                    }
                }
                row.addView(card)
            }
            addAlignBox(R.drawable.ic_text_align_left, 0)
            addAlignBox(R.drawable.ic_text_align_center, 1)
            addAlignBox(R.drawable.ic_text_align_right, 2)
        }
        rebuild()
        left.addView(row)
    }
    return true
}

internal fun ToolPanelHost.buildTextSpacingToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) {
                    PixelLabRenderer.remeasureTextLayer(cur.copy(letterSpacing = 0f, lineSpacing = 1.15f), cur, context)
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addPixelLabSlider(left, "letter spacing", -30, 200, (tl.letterSpacing * 100f).roundToInt().coerceIn(-30, 200), { "$it" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(letterSpacing = v / 100f), cur, context) else cur
            }
        }
        addPixelLabSlider(left, "line spacing", 40, 400, (tl.lineSpacing * 100f).roundToInt().coerceIn(40, 400), { "$it" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(cur.copy(lineSpacing = v / 100f), cur, context) else cur
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildReflectionToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull { it is TextLayer || it is ImageLayer } ?: sel
    val refl = when (refLayer) {
        is TextLayer -> refLayer.reflection
        is ImageLayer -> refLayer.reflection
        else -> {
            buildPopupShell(body) { left ->
                left.addView(TextView(context).apply {
                    text = "Select a text or image layer to adjust Reflection."
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(isDark()))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
            }
            return true
        }
    }
    fun updateRefl(transform: (ReflectionConfig) -> ReflectionConfig) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(reflection = transform(cur.reflection))
                is ImageLayer -> cur.copy(reflection = transform(cur.reflection))
                else -> cur
            }
        }
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateRefl { ReflectionConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, refl.enabled) { en ->
            updateRefl { it.copy(enabled = en) }
        }
        addPixelLabSlider(content, "vertical offset", -500, 500, refl.offset.roundToInt().coerceIn(-500, 500), { "${it}px" }) { v ->
            updateRefl { it.copy(enabled = true, offset = v.toFloat()) }
        }
        addPixelLabSlider(content, "opacity", 0, 100, refl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, opacity = v) }
        }
        addPixelLabSlider(content, "stretch", 10, 300, refl.stretch.coerceIn(10, 300), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, stretch = v) }
        }
        addPixelLabSlider(content, "gradient", 0, 100, refl.gradient.coerceIn(0, 100), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, gradient = v) }
        }
        val d = isDark()
        val revRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        revRow.addView(TextView(context).apply {
            text = "Gradient Reverse"
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val swRev = SwitchMaterial(context).apply {
            isChecked = refl.gradientReverse
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                updateRefl { it.copy(enabled = true, gradientReverse = checked) }
            }
        }
        revRow.addView(swRev)
        content.addView(revRow)
    }
    return true
}

internal fun ToolPanelHost.buildTextureToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val hasTextureTarget = getTargetLayers().any { it is TextLayer || it is ShapeLayer } || sel is TextLayer || sel is ShapeLayer
    if (!hasTextureTarget) return true
    fun removeTextures() {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(textureUri = null)
                is ShapeLayer -> cur.copy(textureUri = null)
                else -> cur
            }
        }
    }
    buildPopupShell(
        body = body,
        onReset = {
            removeTextures()
            refreshActiveTool()
        }
    ) { left ->
        addPillButtonRow(
            left,
            listOf(
                "Pick Texture Image" to { onPickTextureImage() },
                "Remove Texture" to { removeTextures() }
            )
        )
    }
    return true
}
