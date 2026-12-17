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

internal fun ToolPanelHost.openFillSheet(body: LinearLayout, isBackground: Boolean) {
    val sel = if (isBackground) null else (getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: return)
    val proj = getProject()
    val activeBg = proj.activeArtboard().background

    var isGradientMode = when {
        isBackground -> activeBg.type == BackgroundType.GRADIENT
        sel is TextLayer -> sel.effectiveFillType() == FillType.GRADIENT
        sel is ShapeLayer -> sel.effectiveFillType() == FillType.GRADIENT
        sel is ArrowLayer -> sel.fillType == FillType.GRADIENT
        sel is ImageLayer -> sel.colorOverlayFillType == FillType.GRADIENT
        else -> false
    }

    var tintEnabled = when {
        isBackground -> getProject().activeArtboard().background.type != BackgroundType.TRANSPARENT
        sel is ImageLayer -> sel.colorOverlayEnabled
        sel is TextLayer -> sel.colorEnabled
        sel is ShapeLayer -> sel.colorEnabled
        else -> true
    }
    val hasEnableToggle = sel is ImageLayer || sel is TextLayer || sel is ShapeLayer || isBackground

    fun currentColor(): Int {
        val active = getTargetLayers().firstOrNull() ?: getSelectedLayer()
        return when {
            isBackground -> getProject().activeArtboard().background.color
            sel is TextLayer -> (active as? TextLayer)?.color ?: sel.color
            sel is ShapeLayer -> (active as? ShapeLayer)?.color ?: sel.color
            sel is ArrowLayer -> (active as? ArrowLayer)?.color ?: sel.color
            sel is ImageLayer -> (active as? ImageLayer)?.colorOverlay ?: sel.colorOverlay
            else -> Color.WHITE
        }
    }

    fun currentGrad(): GradientFill {
        val active = getTargetLayers().firstOrNull() ?: getSelectedLayer()
        return when {
            isBackground -> getProject().activeArtboard().background.gradient
            sel is TextLayer -> (active as? TextLayer)?.gradient ?: sel.gradient
            sel is ShapeLayer -> (active as? ShapeLayer)?.gradient ?: sel.gradient
            sel is ArrowLayer -> (active as? ArrowLayer)?.gradient ?: sel.gradient
            sel is ImageLayer -> (active as? ImageLayer)?.colorOverlayGradient ?: sel.colorOverlayGradient
            else -> GradientFill()
        }
    }

    var tintEnableSwitch: SwitchMaterial? = null
    var suppressSwitchEvent = false
    var tintBodyRef: LinearLayout? = null

    fun setTintEnabledUi(checked: Boolean) {
        tintEnabled = checked
        tintBodyRef?.visibility = View.VISIBLE
        tintBodyRef?.alpha = if (!hasEnableToggle || checked) 1f else 0.58f
        tintEnableSwitch?.let { sw ->
            if (sw.isChecked != checked) {
                suppressSwitchEvent = true
                sw.isChecked = checked
                suppressSwitchEvent = false
            }
        }
    }

    fun applyColor(c: Int) {
        setTintEnabledUi(true)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.applyPickedColorToBackground(ab.background, c))
            })
        } else {
            updateTargetLayersLive { cur -> EyedropperStateLogic.applyPickedColorToLayer(cur, c) }
        }
    }

    fun applyGradient(g: GradientFill) {
        setTintEnabledUi(true)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = g))
            })
        } else {
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g)
                    is ShapeLayer -> cur.copy(colorEnabled = true, fillType = FillType.GRADIENT, gradient = g)
                    is ArrowLayer -> cur.copy(fillType = FillType.GRADIENT, gradient = g)
                    is ImageLayer -> cur.copy(
                        colorOverlayEnabled = true,
                        colorOverlayFillType = FillType.GRADIENT,
                        colorOverlayGradient = g
                    )
                    else -> cur
                }
            }
        }
    }

    fun disableAppliedFill() {
        setTintEnabledUi(false)
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = EyedropperStateLogic.disableBackgroundColor(ab.background))
            })
        } else {
            updateTargetLayersLive { cur -> EyedropperStateLogic.disableLayerColor(cur) }
        }
    }

    fun createGradientDotView(g: GradientFill, isSel: Boolean, onTap: () -> Unit): View {
        val dotSize = dp(34)
        return object : View(context) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
            }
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
                    if (isDark()) Color.WHITE else ThemeManager.textPrimary(false)
                } else {
                    ThemeManager.borderColor(isDark())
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

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            if (isBackground) {
                val origBg = snapshotBeforeEdit?.activeArtboard()?.background
                if (origBg != null) {
                    val p = getProject()
                    updateProjectLive(p.withActiveArtboardUpdated { ab -> ab.copy(background = origBg) })
                }
            } else {
                disableAppliedFill()
            }
            refreshActiveTool()
        }
    ) { leftCol ->
        val tintBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            alpha = if (!hasEnableToggle || tintEnabled) 1f else 0.58f
        }
        tintBodyRef = tintBody

        lateinit var renderSwatchesRef: () -> Unit
        lateinit var swatchScrollRef: HorizontalScrollView

        val d = isDark()
        val headerTint = ThemeManager.accentPrimary(d)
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

        val topHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(4) }
            setPadding(dp(2), 0, dp(2), 0)
        }

        val btnFillImport = makeHeaderTextAction("IMPORT") {
            val folderType = if (isGradientMode) {
                AppStorageManager.JsonFolderType.GRADIENTS
            } else {
                AppStorageManager.JsonFolderType.COLORS
            }
            val title = if (isGradientMode) "Import Gradients JSON" else "Import Colors JSON"
            Dialogs.showImportJsonSourceDialog(context, title, folderType) { raw ->
                runCatching {
                    val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                    if (isGradientMode && imported.gradients.isNotEmpty()) {
                        applyGradient(imported.gradients.first())
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(context, "Imported ${imported.gradients.size} gradients", Toast.LENGTH_SHORT).show()
                    } else if (!isGradientMode && imported.colors.isNotEmpty()) {
                        applyColor(imported.colors.first())
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(context, "Imported ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                    } else if (imported.gradients.isNotEmpty() || imported.colors.isNotEmpty()) {
                        if (imported.gradients.isNotEmpty()) {
                            isGradientMode = true
                            applyGradient(imported.gradients.first())
                        } else {
                            isGradientMode = false
                            applyColor(imported.colors.first())
                        }
                        renderSwatchesRef()
                        swatchScrollRef.post { swatchScrollRef.smoothScrollTo(0, 0) }
                        Toast.makeText(
                            context,
                            "Imported ${imported.colors.size} colors, ${imported.gradients.size} gradients",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(context, "No valid colors or gradients found", Toast.LENGTH_SHORT).show()
                    }
                }.onFailure {
                    Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val btnFillExport = makeHeaderTextAction("EXPORT") {
            if (isGradientMode) {
                Dialogs.showExportGradientsSelectionDialog(
                    context = context,
                    activeGradient = currentGrad(),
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

        val centerSlot = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        if (hasEnableToggle) {
            centerSlot.addView(TextView(context).apply {
                text = "Enabled : "
                textSize = 13f
                setTextColor(ThemeManager.textSecondary(d))
            })
            val sw = SwitchMaterial(context).apply {
                isChecked = tintEnabled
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
                    if (suppressSwitchEvent) return@setOnCheckedChangeListener
                    tintEnabled = checked
                    tintBody.visibility = View.VISIBLE
                    tintBody.alpha = if (checked) 1f else 0.58f
                    val defaultRed = EyedropperStateLogic.DEFAULT_ENABLE_COLOR
                    if (isBackground) {
                        val p = getProject()
                        val targetType = if (checked) {
                            if (isGradientMode) BackgroundType.GRADIENT else BackgroundType.COLOR
                        } else {
                            BackgroundType.TRANSPARENT
                        }
                        updateProjectLive(p.withActiveArtboardUpdated { ab ->
                            ab.copy(
                                background = if (checked && !isGradientMode) {
                                    ab.background.copy(type = targetType, color = defaultRed)
                                } else {
                                    ab.background.copy(type = targetType)
                                }
                            )
                        })
                    } else {
                        updateTargetLayersLive { cur ->
                            when (cur) {
                                is ImageLayer -> if (checked && !isGradientMode) {
                                    cur.copy(colorOverlayEnabled = true, colorOverlayFillType = FillType.COLOR, colorOverlay = defaultRed)
                                } else {
                                    cur.copy(colorOverlayEnabled = checked)
                                }
                                is TextLayer -> if (checked && !isGradientMode) {
                                    cur.copy(colorEnabled = true, fillType = FillType.COLOR, color = defaultRed)
                                } else {
                                    cur.copy(colorEnabled = checked)
                                }
                                is ShapeLayer -> if (checked && !isGradientMode) {
                                    cur.copy(
                                        colorEnabled = true,
                                        fillType = FillType.COLOR,
                                        color = defaultRed,
                                        fillOpacity = if (cur.fillOpacity <= 0) 100 else cur.fillOpacity
                                    )
                                } else {
                                    cur.copy(colorEnabled = checked)
                                }
                                else -> cur
                            }
                        }
                    }
                    renderSwatchesRef()
                }
            }
            tintEnableSwitch = sw
            centerSlot.addView(sw)
        }

        topHeaderRow.addView(btnFillImport)
        topHeaderRow.addView(centerSlot)
        topHeaderRow.addView(btnFillExport)
        pinHeaderRow(leftCol, topHeaderRow)

        val segAccent = ThemeManager.accentPrimary(d)
        val segWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(1), 0, dp(6))
        }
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
        segWrap.addView(btnSegColor)
        segWrap.addView(btnSegGrad)
        tintBody.addView(segWrap)

        val outerStripRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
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
        swatchScrollRef = swatchScroll
        val swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        swatchScroll.addView(swatchRow)
        stripFrame.addView(swatchScroll)
        bindScrollMemory("fill_${activeToolId}_${isGradientMode}", swatchScroll)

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
                if (isGradientMode) {
                    val prevGrad = currentGrad()
                    Dialogs.showGradientMakerDialog(
                        context = context,
                        initial = prevGrad,
                        project = getProject(),
                        allowImportExport = false,
                        onLiveChange = { liveGrad ->
                            applyGradient(liveGrad)
                        },
                        onCancel = {
                            applyGradient(prevGrad)
                        },
                        onConfirm = { g ->
                            JsonPresetCodec.saveCustomGradient(context, g)
                            applyGradient(g)
                            renderSwatchesRef()
                            swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                        }
                    )
                } else {
                    val prevCol = currentColor()
                    val prevEnabled = tintEnabled
                    Dialogs.showColorPickerDialog(
                        context = context,
                        initialColor = prevCol,
                        project = getProject(),
                        allowImportExport = false,
                        initialEnabled = if (hasEnableToggle) prevEnabled else true,
                        onDisable = if (hasEnableToggle) {
                            {
                                disableAppliedFill()
                                renderSwatchesRef()
                            }
                        } else null,
                        onLiveChange = { liveCol ->
                            applyColor(liveCol)
                        },
                        onCancel = {
                            if (prevEnabled || !hasEnableToggle) {
                                applyColor(prevCol)
                            } else {
                                disableAppliedFill()
                            }
                            renderSwatchesRef()
                        },
                        onConfirm = { picked ->
                            JsonPresetCodec.saveCustomColor(context, picked)
                            applyColor(picked)
                            renderSwatchesRef()
                            swatchScroll.post { swatchScroll.smoothScrollTo(0, 0) }
                        }
                    )
                }
            }
        }

        outerStripRow.addView(stripFrame)
        outerStripRow.addView(plusBtn)
        tintBody.addView(outerStripRow)

        // Live boxy Shades · Tints · Tones variation card (visible in solid color mode)
        var activeToneTab = 0 // 0 = Shades, 1 = Tints, 2 = Tones
        var shadeBaseColor = currentColor()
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

        lateinit var baseRenderRef: () -> Unit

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
                        applyColor(c)
                        baseRenderRef()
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
                    refreshTonePanel()
                }
            }
            toneTabViews.add(tv)
            toneTabRow.addView(tv)
        }
        toneCard.addView(toneTabRow)
        toneCard.addView(toneSwatchScroll)
        tintBody.addView(toneCard)

        fun renderSwatches() {
            val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
            val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)

            btnSegColor.background = GradientDrawable().apply {
                setColor(if (!isGradientMode) actFill else offFill)
                setStroke(dp(1), if (!isGradientMode) actStroke else offStroke)
                cornerRadius = dp(10).toFloat()
            }
            btnSegColor.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))

            btnSegGrad.background = GradientDrawable().apply {
                setColor(if (isGradientMode) actFill else offFill)
                setStroke(dp(1), if (isGradientMode) actStroke else offStroke)
                cornerRadius = dp(10).toFloat()
            }
            btnSegGrad.setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))

            swatchRow.removeAllViews()

            if (!isGradientMode) {
                val activeCol = currentColor()
                val allColors = (JsonPresetCodec.loadCustomColors(context) + AppDefaults.defaultColors).distinct()
                for (c in allColors) {
                    val isSel = activeCol == c
                    val dot = View(context).apply {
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
                            shadeBaseColor = c
                            applyColor(c)
                            renderSwatches()
                        }
                    }
                    swatchRow.addView(dot)
                }
            } else {
                val allGrads = JsonPresetCodec.loadCustomGradients(context) + AppDefaults.defaultGradients
                val activeGradKey = JsonPresetCodec.gradToWebJson(currentGrad()).toString()
                for (g in allGrads) {
                    val isSel = JsonPresetCodec.gradToWebJson(g).toString() == activeGradKey
                    val dot = createGradientDotView(g, isSel) {
                        applyGradient(g)
                        renderSwatches()
                    }
                    swatchRow.addView(dot)
                }
            }
            refreshTonePanel()
        }
        baseRenderRef = ::renderSwatches
        renderSwatchesRef = ::renderSwatches

        btnSegColor.setOnClickListener {
            isGradientMode = false
            applyColor(currentColor())
            renderSwatches()
        }
        btnSegGrad.setOnClickListener {
            isGradientMode = true
            applyGradient(currentGrad())
            renderSwatches()
        }

        leftCol.addView(tintBody)
        renderSwatches()
    }
}
