package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.ShadowPolarMath
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.render.ShadowAndEmbossRenderer
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BlurConfig
import com.tzerone.tzphotoedit.model.BlurMode
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ColorGradingConfig
import com.tzerone.tzphotoedit.model.EmbossConfig
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.RelightConfig
import com.tzerone.tzphotoedit.ui.tools.relight.buildRelightToolUi
import com.tzerone.tzphotoedit.ui.tools.shadow3d.buildThreeDShadowToolUi
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.ShiningStyle
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ThreeDConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ToolPanelHost.buildLayerBlendToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val l = getTargetLayers().firstOrNull() ?: sel ?: return true
    fun currentLayerBlend(): LayerBlendMode = (getTargetLayers().firstOrNull() ?: getSelectedLayer())?.blendMode ?: l.blendMode
    val blendCards = LinkedHashMap<LayerBlendMode, LinearLayout>(LayerBlendMode.entries.size)
    var blendScrollRef: HorizontalScrollView? = null
    var opacityCtrl: SliderControl? = null

    fun syncBlendCards(active: LayerBlendMode = currentLayerBlend()) {
        for ((bm, card) in blendCards) {
            styleProBoxyCard(card, active = bm == active)
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()
            val alreadyDefault = cur != null && cur.blendMode == LayerBlendMode.NORMAL && cur.opacity == 100
            if (!alreadyDefault) {
                updateTargetLayersLive { target -> target.copyBase(blendMode = LayerBlendMode.NORMAL, opacity = 100) }
            }
            syncBlendCards(LayerBlendMode.NORMAL)
            opacityCtrl?.setValue(100)
            blendScrollRef?.scrollTo(0, 0)
        }
    ) { left ->
        val d = isDark()
        opacityCtrl = addPixelLabSlider(left, "opacity", 0, 100, l.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateTargetLayersLive { cur -> cur.copyBase(opacity = v) }
        }
        left.addView(TextView(context).apply {
            text = "Blend Mode"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(4), dp(2), dp(4))
        })
        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(2), 0, dp(6))
        }
        blendScrollRef = hs
        bindScrollMemory("layer_blend_modes", hs)
        val blendRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hs.addView(blendRow)
        left.addView(hs)

        fun blendModeIcon(bm: LayerBlendMode): Int = when (bm) {
            LayerBlendMode.NORMAL -> R.drawable.ic_blend_normal
            LayerBlendMode.DARKEN -> R.drawable.ic_blend_darken
            LayerBlendMode.MULTIPLY -> R.drawable.ic_blend_multiply
            LayerBlendMode.COLOR_BURN -> R.drawable.ic_blend_burn
            LayerBlendMode.LIGHTEN -> R.drawable.ic_blend_lighten
            LayerBlendMode.SCREEN -> R.drawable.ic_blend_screen
            LayerBlendMode.COLOR_DODGE -> R.drawable.ic_blend_dodge
            LayerBlendMode.ADD -> R.drawable.ic_blend_add
            LayerBlendMode.OVERLAY -> R.drawable.ic_blend_overlay
            LayerBlendMode.SOFT_LIGHT -> R.drawable.ic_blend_soft_light
            LayerBlendMode.HARD_LIGHT -> R.drawable.ic_blend_hard_light
            LayerBlendMode.DIFFERENCE -> R.drawable.ic_blend_difference
            LayerBlendMode.EXCLUSION -> R.drawable.ic_blend_exclusion
            LayerBlendMode.HUE -> R.drawable.ic_hue
            LayerBlendMode.SATURATION -> R.drawable.ic_saturation
            LayerBlendMode.COLOR -> R.drawable.ic_color_fill
            LayerBlendMode.LUMINOSITY -> R.drawable.ic_blend_luminosity
        }

        val activeInit = currentLayerBlend()
        for (bm in LayerBlendMode.entries) {
            val card = createProBoxyCard(
                iconRes = blendModeIcon(bm),
                label = bm.label,
                active = bm == activeInit,
                widthDp = 86,
                heightDp = 72
            ) {
                if (currentLayerBlend() == bm) return@createProBoxyCard
                updateTargetLayersLive { cur -> cur.copyBase(blendMode = bm) }
                syncBlendCards(bm)
            }
            blendCards[bm] = card
            blendRow.addView(card)
        }
    }
    return true
}

internal fun ToolPanelHost.buildBlurToolUi(body: LinearLayout, isBackground: Boolean) {
    val initialBlur = if (isBackground) {
        getProject().activeArtboard().background.blur
    } else {
        (getTargetLayers().firstOrNull { it is ImageLayer } as? ImageLayer)?.blur
            ?: (getSelectedLayer() as? ImageLayer)?.blur
            ?: run {
                buildPopupShell(body) { left ->
                    left.addView(TextView(context).apply {
                        text = "Select an image layer to apply Blur."
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTextColor(ThemeManager.textSecondary(isDark()))
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                    })
                }
                return
            }
    }
    val initialIntensity = if (initialBlur.enabled) initialBlur.intensity.coerceIn(10, 100) else 100
    var intensityAdjusted = initialBlur.enabled

    fun applyBlurUpdate(transform: (BlurConfig) -> BlurConfig) {
        if (isBackground) {
            val p = getProject()
            updateProjectLive(p.withActiveArtboardUpdated { ab ->
                ab.copy(background = ab.background.copy(blur = transform(ab.background.blur)))
            })
        } else {
            updateTargetLayersLive { cur ->
                if (cur is ImageLayer) cur.copy(blur = transform(cur.blur)) else cur
            }
        }
    }

    lateinit var intensityCtrl: SliderControl
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            intensityAdjusted = false
            applyBlurUpdate { BlurConfig(enabled = false, intensity = 100) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, initialBlur.enabled) { en ->
            if (en && !intensityAdjusted) {
                intensityCtrl.setValue(100)
                applyBlurUpdate { it.copy(enabled = true, intensity = 100) }
            } else {
                applyBlurUpdate { it.copy(enabled = en) }
            }
        }
        val d = isDark()
        val modeHs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(4))
        }
        val modeKey = if (isBackground) "blur_modes_bg" else "blur_modes_img"
        bindScrollMemory(modeKey, modeHs)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val focalBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (initialBlur.mode == BlurMode.RADIAL || initialBlur.mode == BlurMode.ZOOM) View.VISIBLE else View.GONE
        }

        fun rebuildModePills() {
            modeRow.removeAllViews()
            val curMode = if (isBackground) {
                getProject().activeArtboard().background.blur.mode
            } else {
                (getTargetLayers().firstOrNull { it is ImageLayer } as? ImageLayer)?.blur?.mode
                    ?: (getSelectedLayer() as? ImageLayer)?.blur?.mode
                    ?: BlurMode.NORMAL
            }
            for (m in BlurMode.entries) {
                val active = (m == curMode)
                val iconRes = when (m) {
                    BlurMode.NORMAL -> R.drawable.ic_blur
                    BlurMode.GAUSSIAN -> R.drawable.ic_opacity
                    BlurMode.BOX -> R.drawable.ic_marquee_rect
                    BlurMode.LENS -> R.drawable.ic_glow
                    BlurMode.RADIAL -> R.drawable.ic_rotate
                    BlurMode.ZOOM -> R.drawable.ic_zoom
                }
                val shortLabel = m.label.removeSuffix(" Blur")
                modeRow.addView(
                    createProBoxyCard(
                        iconRes = iconRes,
                        label = shortLabel,
                        active = active,
                        widthDp = 84,
                        heightDp = 72
                    ) {
                        applyBlurUpdate {
                            it.copy(
                                enabled = true,
                                mode = m,
                                intensity = if (intensityAdjusted) it.intensity else 100
                            )
                        }
                        focalBox.visibility = if (m == BlurMode.RADIAL || m == BlurMode.ZOOM) View.VISIBLE else View.GONE
                        refreshPanelScroll(left)
                        rebuildModePills()
                    }
                )
            }
        }
        rebuildModePills()
        modeHs.addView(modeRow)
        content.addView(modeHs)

        addPixelLabSlider(content, "blur radius", 1, 120, initialBlur.radius.coerceIn(1, 120), { "${it}px" }) { v ->
            applyBlurUpdate {
                it.copy(
                    enabled = true,
                    radius = v,
                    intensity = if (intensityAdjusted) it.intensity else 100
                )
            }
        }
        intensityCtrl = addPixelLabSlider(content, "intensity", 10, 100, initialIntensity, { "$it%" }) { v ->
            intensityAdjusted = true
            applyBlurUpdate { it.copy(enabled = true, intensity = v) }
        }
        addPixelLabSlider(focalBox, "center x", 5, 95, (initialBlur.centerX * 100f).roundToInt().coerceIn(5, 95), { "$it%" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, centerX = BlurEngine.clampFocal(v / 100f)) }
        }
        addPixelLabSlider(focalBox, "center y", 5, 95, (initialBlur.centerY * 100f).roundToInt().coerceIn(5, 95), { "$it%" }) { v ->
            applyBlurUpdate { it.copy(enabled = true, centerY = BlurEngine.clampFocal(v / 100f)) }
        }
        content.addView(focalBox)

        val noteTv = TextView(context).apply {
            text = if (d) "Tip: Lens gives bokeh highlights; Radial & Zoom adjust focal center." else "Lens gives bokeh; Radial & Zoom unlock focal X/Y."
            textSize = 10.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }
        content.addView(noteTv)
}

}

internal fun ToolPanelHost.buildColorGradingToolUi(body: LinearLayout, isGlobalEffects: Boolean) {
    fun currentCg(): ColorGradingConfig = if (isGlobalEffects) {
        getProject().effects.colorGrading
    } else {
        when (val cur = getTargetLayers().firstOrNull {
            it is TextLayer || it is ShapeLayer || it is ImageLayer
        } ?: getSelectedLayer()) {
            is TextLayer -> cur.colorGrading
            is ShapeLayer -> cur.colorGrading
            is ImageLayer -> cur.colorGrading
            else -> ColorGradingConfig()
        }
    }

    if (!isGlobalEffects) {
        val valid = getTargetLayers().any { it is TextLayer || it is ShapeLayer || it is ImageLayer } ||
            (getSelectedLayer().let { it is TextLayer || it is ShapeLayer || it is ImageLayer })
        if (!valid) {
            buildPopupShell(body) { left ->
                left.addView(TextView(context).apply {
                    text = "Select a Text, Image, or Shape layer to apply Color Grading."
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(isDark()))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
            }
            return
        }
    }

    fun applyCgUpdate(transform: (ColorGradingConfig) -> ColorGradingConfig) {
        if (isGlobalEffects) {
            val p = getProject()
            updateProjectLive(p.copy(effects = p.effects.copy(colorGrading = transform(p.effects.colorGrading))))
        } else {
            updateLayerColorGrading(transform)
        }
    }

    val initialCg = currentCg()
    var selectedWheel = 0 // 0=Shadows, 1=Midtones, 2=Highlights

    data class CgPreset(val title: String, val cfg: ColorGradingConfig)
    val presets = listOf(
        CgPreset(
            "Teal & Orange",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 195, shadowSat = 55, shadowLum = -10,
                midtoneHue = 30, midtoneSat = 22, midtoneLum = 5,
                highlightHue = 38, highlightSat = 48, highlightLum = 12,
                balance = -8, blending = 55, temperature = 12, tint = 0, vibrance = 24, fade = 0
            )
        ),
        CgPreset(
            "Moody Film",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 220, shadowSat = 40, shadowLum = -18,
                midtoneHue = 35, midtoneSat = 18, midtoneLum = -5,
                highlightHue = 46, highlightSat = 35, highlightLum = 4,
                balance = -15, blending = 62, temperature = -8, tint = 0, vibrance = -12, fade = 28
            )
        ),
        CgPreset(
            "Golden Warmth",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 25, shadowSat = 28, shadowLum = 4,
                midtoneHue = 36, midtoneSat = 38, midtoneLum = 8,
                highlightHue = 44, highlightSat = 52, highlightLum = 15,
                balance = 22, blending = 50, temperature = 34, tint = 6, vibrance = 20, fade = 0
            )
        ),
        CgPreset(
            "Pastel Fade",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 265, shadowSat = 26, shadowLum = 14,
                midtoneHue = 340, midtoneSat = 20, midtoneLum = 10,
                highlightHue = 52, highlightSat = 32, highlightLum = 12,
                balance = 12, blending = 68, temperature = 0, tint = 4, vibrance = -18, fade = 42
            )
        ),
        CgPreset(
            "Crisp Studio",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 215, shadowSat = 18, shadowLum = -12,
                midtoneHue = 0, midtoneSat = 0, midtoneLum = 6,
                highlightHue = 48, highlightSat = 14, highlightLum = 16,
                balance = 5, blending = 45, temperature = 4, tint = 0, vibrance = 26, fade = 0
            )
        ),
        CgPreset(
            "Vintage Matte",
            ColorGradingConfig(
                enabled = true,
                shadowHue = 155, shadowSat = 28, shadowLum = 8,
                midtoneHue = 40, midtoneSat = 26, midtoneLum = 2,
                highlightHue = 46, highlightSat = 42, highlightLum = -4,
                balance = -10, blending = 58, temperature = 18, tint = -8, vibrance = 0, fade = 36
            )
        )
    )

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            applyCgUpdate { ColorGradingConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val content = addEnabledSection(left, initialCg.enabled) { en ->
            applyCgUpdate { it.copy(enabled = en) }
        }

        val presetHs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(2), 0, dp(6))
        }
        bindScrollMemory(if (isGlobalEffects) "cg_presets_fx" else "cg_presets_layer", presetHs)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetHs.addView(presetRow)
        content.addView(presetHs)

        val wheelRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        content.addView(wheelRow)

        // Rainbow hue spectrum preview bar above wheel hue slider
        val hueSpectrum = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(8)
            ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.RED,
                    Color.YELLOW,
                    Color.GREEN,
                    Color.CYAN,
                    Color.BLUE,
                    Color.MAGENTA,
                    Color.RED
                )
            ).apply { cornerRadius = dp(4).toFloat() }
        }
        content.addView(hueSpectrum)

        fun wheelHue(cfg: ColorGradingConfig, w: Int): Int = when (w) {
            0 -> cfg.shadowHue
            1 -> cfg.midtoneHue
            else -> cfg.highlightHue
        }.coerceIn(0, 360)

        fun wheelSat(cfg: ColorGradingConfig, w: Int): Int = when (w) {
            0 -> cfg.shadowSat
            1 -> cfg.midtoneSat
            else -> cfg.highlightSat
        }.coerceIn(0, 100)

        fun wheelLum(cfg: ColorGradingConfig, w: Int): Int = when (w) {
            0 -> cfg.shadowLum
            1 -> cfg.midtoneLum
            else -> cfg.highlightLum
        }.coerceIn(-100, 100)

        fun wheelPreviewColor(hue: Int, sat: Int, lum: Int): Int {
            val l = (0.5f + lum / 400f).coerceIn(0.18f, 0.85f)
            val s = (sat / 100f).coerceIn(0f, 1f)
            return androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hue.toFloat(), s, l))
        }

        lateinit var hueCtrl: SliderControl
        lateinit var satCtrl: SliderControl
        lateinit var lumCtrl: SliderControl
        lateinit var balanceCtrl: SliderControl
        lateinit var blendingCtrl: SliderControl
        lateinit var tempCtrl: SliderControl
        lateinit var tintCtrl: SliderControl
        lateinit var vibranceCtrl: SliderControl
        lateinit var fadeCtrl: SliderControl
        lateinit var rebuildWheelsRef: () -> Unit

        hueCtrl = addPixelLabSlider(content, "wheel hue", 0, 360, wheelHue(initialCg, selectedWheel), { "${it}°" }) { v ->
            applyCgUpdate { c ->
                when (selectedWheel) {
                    0 -> c.copy(enabled = true, shadowHue = v)
                    1 -> c.copy(enabled = true, midtoneHue = v)
                    else -> c.copy(enabled = true, highlightHue = v)
                }
            }
            rebuildWheelsRef()
        }
        satCtrl = addPixelLabSlider(content, "wheel saturation", 0, 100, wheelSat(initialCg, selectedWheel), { "$it%" }) { v ->
            applyCgUpdate { c ->
                when (selectedWheel) {
                    0 -> c.copy(enabled = true, shadowSat = v)
                    1 -> c.copy(enabled = true, midtoneSat = v)
                    else -> c.copy(enabled = true, highlightSat = v)
                }
            }
            rebuildWheelsRef()
        }
        lumCtrl = addPixelLabSlider(content, "wheel luminance", -100, 100, wheelLum(initialCg, selectedWheel), { "$it" }) { v ->
            applyCgUpdate { c ->
                when (selectedWheel) {
                    0 -> c.copy(enabled = true, shadowLum = v)
                    1 -> c.copy(enabled = true, midtoneLum = v)
                    else -> c.copy(enabled = true, highlightLum = v)
                }
            }
            rebuildWheelsRef()
        }

        balanceCtrl = addPixelLabSlider(content, "balance", -100, 100, initialCg.balance.coerceIn(-100, 100), { "$it" }) { v ->
            applyCgUpdate { it.copy(enabled = true, balance = v) }
        }
        blendingCtrl = addPixelLabSlider(content, "blending", 0, 100, initialCg.blending.coerceIn(0, 100), { "$it%" }) { v ->
            applyCgUpdate { it.copy(enabled = true, blending = v) }
        }
        tempCtrl = addPixelLabSlider(content, "temperature", -100, 100, initialCg.temperature.coerceIn(-100, 100), { "$it" }) { v ->
            applyCgUpdate { it.copy(enabled = true, temperature = v) }
        }
        tintCtrl = addPixelLabSlider(content, "tint", -100, 100, initialCg.tint.coerceIn(-100, 100), { "$it" }) { v ->
            applyCgUpdate { it.copy(enabled = true, tint = v) }
        }
        vibranceCtrl = addPixelLabSlider(content, "vibrance", -100, 100, initialCg.vibrance.coerceIn(-100, 100), { "$it" }) { v ->
            applyCgUpdate { it.copy(enabled = true, vibrance = v) }
        }
        fadeCtrl = addPixelLabSlider(content, "fade", 0, 100, initialCg.fade.coerceIn(0, 100), { "$it%" }) { v ->
            applyCgUpdate { it.copy(enabled = true, fade = v) }
        }

        fun syncSlidersToConfig(cfg: ColorGradingConfig) {
            hueCtrl.setValue(wheelHue(cfg, selectedWheel))
            satCtrl.setValue(wheelSat(cfg, selectedWheel))
            lumCtrl.setValue(wheelLum(cfg, selectedWheel))
            balanceCtrl.setValue(cfg.balance.coerceIn(-100, 100))
            blendingCtrl.setValue(cfg.blending.coerceIn(0, 100))
            tempCtrl.setValue(cfg.temperature.coerceIn(-100, 100))
            tintCtrl.setValue(cfg.tint.coerceIn(-100, 100))
            vibranceCtrl.setValue(cfg.vibrance.coerceIn(-100, 100))
            fadeCtrl.setValue(cfg.fade.coerceIn(0, 100))
        }

        fun rebuildWheels() {
            wheelRow.removeAllViews()
            val cur = currentCg()
            val names = listOf("Shadows", "Midtones", "Highlights")
            for (idx in 0..2) {
                val isAct = idx == selectedWheel
                val h = wheelHue(cur, idx)
                val s = wheelSat(cur, idx)
                val l = wheelLum(cur, idx)
                val pill = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(isAct)
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                    addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(5) }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(wheelPreviewColor(h, s, l))
                            setStroke(dp(1), if (isAct) Color.WHITE else ThemeManager.borderColor(d))
                        }
                    })
                    addView(TextView(context).apply {
                        text = names[idx]
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.pillTextColor(d, isAct))
                        isSingleLine = true
                    })
                    setOnClickListener {
                        selectedWheel = idx
                        val latest = currentCg()
                        hueCtrl.setValue(wheelHue(latest, idx))
                        satCtrl.setValue(wheelSat(latest, idx))
                        lumCtrl.setValue(wheelLum(latest, idx))
                        rebuildWheels()
                    }
                }
                wheelRow.addView(pill)
            }
        }
        rebuildWheelsRef = ::rebuildWheels

        fun rebuildPresets() {
            presetRow.removeAllViews()
            val cur = currentCg()
            for (pr in presets) {
                val active = cur == pr.cfg
                presetRow.addView(TextView(context).apply {
                    text = pr.title
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.pillTextColor(d, active))
                    gravity = Gravity.CENTER
                    background = cardPillDrawable(active)
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                    setOnClickListener {
                        applyCgUpdate { pr.cfg }
                        syncSlidersToConfig(pr.cfg)
                        rebuildWheels()
                        rebuildPresets()
                    }
                })
            }
        }
        rebuildWheels()
        rebuildPresets()
}
}
