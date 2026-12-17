package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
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
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.render.RealisticShadowEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RealisticShadowBlendMode
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.RealisticShadowMode
import com.tzerone.tzphotoedit.model.RealisticShadowPreset
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView

internal fun ToolPanelHost.buildRealisticShadowToolUi(body: LinearLayout, sel: CanvasLayer?) {
    val refLayer = getTargetLayers().firstOrNull {
        it is ImageLayer || it is TextLayer || it is ShapeLayer
    } ?: sel
    val initialRs = when (refLayer) {
        is ImageLayer -> refLayer.realisticShadow
        is TextLayer -> refLayer.realisticShadow
        is ShapeLayer -> refLayer.realisticShadow
        else -> return
    }

    fun readCurrentRs(): RealisticShadowConfig = when (val cur = getTargetLayers().firstOrNull {
        it is ImageLayer || it is TextLayer || it is ShapeLayer
    } ?: getSelectedLayer()) {
        is ImageLayer -> cur.realisticShadow
        is TextLayer -> cur.realisticShadow
        is ShapeLayer -> cur.realisticShadow
        else -> initialRs
    }

    fun updateRealisticShadow(transform: (RealisticShadowConfig) -> RealisticShadowConfig) {
        updateTargetLayersLive { layer ->
            when (layer) {
                is ImageLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                is TextLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                is ShapeLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                else -> layer
            }
        }
    }

    val variationHistory = ArrayList<RealisticShadowConfig>()

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            variationHistory.clear()
            updateRealisticShadow { RealisticShadowConfig(enabled = false) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val accent = ThemeManager.accentPrimary(d)

        val content = addEnabledSection(left, initialRs.enabled) { en ->
            if (en) {
                val cur = readCurrentRs()
                val next = if (cur.mode == RealisticShadowMode.AUTO && cur.variationSeed == 1 && !cur.enabled) {
                    RealisticShadowEngine.variationForSeed(cur.variationSeed, cur.copy(enabled = true))
                } else {
                    cur.copy(enabled = true)
                }
                updateRealisticShadow { next }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            } else {
                updateRealisticShadow { it.copy(enabled = false) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            }
        }

        fun styleBoxCard(card: LinearLayout, active: Boolean) {
            styleProBoxyCard(card, active)
        }

        // AUTO / MANUAL Mode Tabs (large box-shaped icon cards)
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val btnAutoMode = createProBoxyCard(
            iconRes = R.drawable.ic_auto_select,
            label = "Auto",
            active = initialRs.mode == RealisticShadowMode.AUTO,
            widthDp = 120,
            heightDp = 68
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(68), 1f).apply {
                setMargins(dp(2), dp(2), dp(4), dp(2))
            }
        }
        val btnManualMode = createProBoxyCard(
            iconRes = R.drawable.ic_sliders,
            label = "Manual",
            active = initialRs.mode == RealisticShadowMode.MANUAL,
            widthDp = 120,
            heightDp = 68
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(68), 1f).apply {
                setMargins(dp(4), dp(2), dp(2), dp(2))
            }
        }
        modeRow.addView(btnAutoMode)
        modeRow.addView(btnManualMode)
        content.addView(modeRow)

        val autoBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val manualBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        content.addView(autoBox)
        content.addView(manualBox)

        // Forward references for syncing controls
        val presetViews = LinkedHashMap<RealisticShadowPreset, LinearLayout>()
        val blendViews = LinkedHashMap<RealisticShadowBlendMode, LinearLayout>()
        lateinit var btnPrevVariation: LinearLayout
        lateinit var angleDial: LightAngleDialView
        lateinit var directionCtrl: SliderControl
        lateinit var intensityCtrl: SliderControl
        lateinit var softnessCtrl: SliderControl
        lateinit var spreadCtrl: SliderControl
        lateinit var elevationCtrl: SliderControl
        lateinit var contactCtrl: SliderControl
        lateinit var ambientCtrl: SliderControl
        lateinit var perspectiveCtrl: SliderControl
        lateinit var groundOffsetCtrl: SliderControl
        lateinit var autoTintSwitch: SwitchMaterial
        lateinit var colorSwatch: View

        fun syncManualControls(rs: RealisticShadowConfig) {
            for ((p, card) in presetViews) {
                styleBoxCard(card, p == rs.preset)
            }
            for ((b, card) in blendViews) {
                styleBoxCard(card, b == rs.blendMode)
            }
            val ang = ((rs.angleDeg % 360) + 360) % 360
            angleDial.angleDeg = ang
            directionCtrl.setValue(ang)
            intensityCtrl.setValue(rs.intensity.coerceIn(0, 100))
            softnessCtrl.setValue(rs.softness.coerceIn(0, 100))
            spreadCtrl.setValue(rs.spread.coerceIn(0, 100))
            elevationCtrl.setValue(rs.elevation.coerceIn(0, 100))
            contactCtrl.setValue(rs.contactStrength.coerceIn(0, 100))
            ambientCtrl.setValue(rs.ambientStrength.coerceIn(0, 100))
            perspectiveCtrl.setValue(rs.perspective.coerceIn(0, 100))
            groundOffsetCtrl.setValue(rs.groundOffset.coerceIn(-50, 50))
            if (autoTintSwitch.isChecked != rs.autoTint) {
                autoTintSwitch.isChecked = rs.autoTint
            }
            (colorSwatch.background as? GradientDrawable)?.setColor(rs.color)
            colorSwatch.alpha = if (rs.autoTint) 0.45f else 1f
        }

        fun syncModeVisibility(mode: RealisticShadowMode) {
            styleBoxCard(btnAutoMode, mode == RealisticShadowMode.AUTO)
            styleBoxCard(btnManualMode, mode == RealisticShadowMode.MANUAL)
            autoBox.visibility = if (mode == RealisticShadowMode.AUTO) View.VISIBLE else View.GONE
            manualBox.visibility = if (mode == RealisticShadowMode.MANUAL) View.VISIBLE else View.GONE
            btnPrevVariation.isEnabled = variationHistory.isNotEmpty()
            btnPrevVariation.alpha = if (variationHistory.isNotEmpty()) 1f else 0.45f
            refreshPanelScroll(left)
        }

        btnAutoMode.setOnClickListener {
            val cur = readCurrentRs()
            val next = if (cur.mode != RealisticShadowMode.AUTO) {
                RealisticShadowEngine.variationForSeed(cur.variationSeed, cur.copy(enabled = true, mode = RealisticShadowMode.AUTO))
            } else {
                cur.copy(enabled = true, mode = RealisticShadowMode.AUTO)
            }
            updateRealisticShadow { next }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncModeVisibility(RealisticShadowMode.AUTO)
            syncManualControls(next)
        }
        btnManualMode.setOnClickListener {
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            val cur = readCurrentRs()
            syncModeVisibility(RealisticShadowMode.MANUAL)
            syncManualControls(cur)
        }

        // --- AUTO MODE UI ---
        autoBox.addView(TextView(context).apply {
            text = "Analyzes subject transparency automatically (or removes opaque background offline) to project a natural ground shadow."
            textSize = 11.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(8))
        })

        val autoActionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(8))
        }
        val btnGenerateNew = createProBoxyCard(
            iconRes = R.drawable.ic_shining,
            label = "Generate New",
            active = true,
            widthDp = 120,
            heightDp = 70
        ) {
            val cur = readCurrentRs()
            if (variationHistory.size >= 20) variationHistory.removeAt(0)
            variationHistory.add(cur)
            val nextSeed = cur.variationSeed + 1
            val varied = RealisticShadowEngine.variationForSeed(nextSeed, cur)
            updateRealisticShadow { varied }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncManualControls(varied)
            btnPrevVariation.isEnabled = true
            btnPrevVariation.alpha = 1f
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(70), 1.35f).apply {
                setMargins(dp(2), dp(2), dp(4), dp(2))
            }
        }
        btnPrevVariation = createProBoxyCard(
            iconRes = R.drawable.ic_history,
            label = "Previous",
            active = false,
            widthDp = 96,
            heightDp = 70
        ) {
            if (variationHistory.isEmpty()) return@createProBoxyCard
            val prev = variationHistory.removeAt(variationHistory.lastIndex).copy(enabled = true)
            updateRealisticShadow { prev }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncManualControls(prev)
            btnPrevVariation.isEnabled = variationHistory.isNotEmpty()
            btnPrevVariation.alpha = if (variationHistory.isNotEmpty()) 1f else 0.45f
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(70), 1f).apply {
                setMargins(dp(4), dp(2), dp(2), dp(2))
            }
        }
        autoActionsRow.addView(btnGenerateNew)
        autoActionsRow.addView(btnPrevVariation)
        autoBox.addView(autoActionsRow)

        val btnReanalyzeAuto = createProBoxyCard(
            iconRes = R.drawable.ic_reset,
            label = "Re-analyze Subject",
            active = false,
            widthDp = 160,
            heightDp = 64
        ) {
            for (layer in getTargetLayers()) {
                RealisticShadowEngine.invalidateSubjectAnalysis(layer.id)
            }
            updateRealisticShadow { it.copy(enabled = true, analysisEpoch = it.analysisEpoch + 1) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            canvasStage.invalidate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(64)
            ).apply {
                setMargins(dp(2), dp(2), dp(2), dp(6))
            }
        }
        autoBox.addView(btnReanalyzeAuto)

        // --- MANUAL MODE UI ---
        manualBox.addView(TextView(context).apply {
            text = "Presets"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(4))
        })
        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, dp(6))
        }
        bindScrollMemory("rshadow_presets", presetScroll)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (p in RealisticShadowPreset.values()) {
            val iconRes = when (p) {
                RealisticShadowPreset.SOFT -> R.drawable.ic_blur
                RealisticShadowPreset.HARD -> R.drawable.ic_shadow
                RealisticShadowPreset.FLOATING -> R.drawable.ic_3d_shadow
                RealisticShadowPreset.CONTACT -> R.drawable.ic_inner_shadow
                RealisticShadowPreset.LONG_CAST -> R.drawable.ic_realistic_shadow
                RealisticShadowPreset.STUDIO -> R.drawable.ic_relight
                RealisticShadowPreset.CUSTOM -> R.drawable.ic_sliders
            }
            val card = createProBoxyCard(
                iconRes = iconRes,
                label = p.label,
                active = p == initialRs.preset,
                widthDp = 92,
                heightDp = 68
            ) {
                if (p == RealisticShadowPreset.CUSTOM) return@createProBoxyCard
                val next = RealisticShadowEngine.presetConfig(p, readCurrentRs()).copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = p
                )
                updateRealisticShadow { next }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                syncManualControls(next)
            }
            presetViews[p] = card
            presetRow.addView(card)
        }
        presetScroll.addView(presetRow)
        manualBox.addView(presetScroll)

        // Light / Shadow Direction Dial + Direction Slider
        val dialRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(4))
        }
        angleDial = LightAngleDialView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(82), dp(82)).apply { marginEnd = dp(10) }
            angleDeg = ((initialRs.angleDeg % 360) + 360) % 360
        }
        val dialRightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        fun markCustomAndSyncPresets(nextPreset: RealisticShadowPreset = RealisticShadowPreset.CUSTOM) {
            for ((p, card) in presetViews) {
                styleBoxCard(card, p == nextPreset)
            }
        }

        directionCtrl = addResettableShadowSlider(
            parent = dialRightCol,
            label = "Direction",
            min = 0,
            max = 360,
            current = ((initialRs.angleDeg % 360) + 360) % 360,
            defaultVal = RealisticShadowConfig().angleDeg,
            formatValue = { "${it}°" }
        ) { deg ->
            angleDial.angleDeg = deg
            updateRealisticShadow {
                it.copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = RealisticShadowPreset.CUSTOM,
                    angleDeg = deg
                )
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        angleDial.onAngleChanged = { deg ->
            directionCtrl.setValue(deg)
            updateRealisticShadow {
                it.copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = RealisticShadowPreset.CUSTOM,
                    angleDeg = deg
                )
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        dialRow.addView(angleDial)
        dialRow.addView(dialRightCol)
        manualBox.addView(dialRow)

        val def = RealisticShadowConfig()
        intensityCtrl = addResettableShadowSlider(manualBox, "Intensity", 0, 100, initialRs.intensity.coerceIn(0, 100), def.intensity, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, intensity = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        softnessCtrl = addResettableShadowSlider(manualBox, "Softness", 0, 100, initialRs.softness.coerceIn(0, 100), def.softness, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, softness = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        spreadCtrl = addResettableShadowSlider(manualBox, "Spread", 0, 100, initialRs.spread.coerceIn(0, 100), def.spread, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, spread = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        elevationCtrl = addResettableShadowSlider(manualBox, "Distance / Elevation", 0, 100, initialRs.elevation.coerceIn(0, 100), def.elevation, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, elevation = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        contactCtrl = addResettableShadowSlider(manualBox, "Contact Strength", 0, 100, initialRs.contactStrength.coerceIn(0, 100), def.contactStrength, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, contactStrength = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        ambientCtrl = addResettableShadowSlider(manualBox, "Ambient Strength", 0, 100, initialRs.ambientStrength.coerceIn(0, 100), def.ambientStrength, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, ambientStrength = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        perspectiveCtrl = addResettableShadowSlider(manualBox, "Perspective / Flatten", 0, 100, initialRs.perspective.coerceIn(0, 100), def.perspective, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, perspective = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        groundOffsetCtrl = addResettableShadowSlider(manualBox, "Ground-line Offset", -50, 50, initialRs.groundOffset.coerceIn(-50, 50), def.groundOffset, { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, groundOffset = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }

        // Color Row (Auto-Tint toggle + Color Picker swatch)
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(6), dp(2), dp(6))
        }
        colorRow.addView(TextView(context).apply {
            text = "Auto-Tint"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(0, 0, dp(8), 0)
        })
        autoTintSwitch = SwitchMaterial(context).apply {
            isChecked = initialRs.autoTint
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                updateRealisticShadow {
                    it.copy(
                        enabled = true,
                        mode = RealisticShadowMode.MANUAL,
                        preset = RealisticShadowPreset.CUSTOM,
                        autoTint = checked
                    )
                }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                colorSwatch.alpha = if (checked) 0.45f else 1f
                markCustomAndSyncPresets()
            }
        }
        colorRow.addView(autoTintSwitch)
        colorRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        colorRow.addView(TextView(context).apply {
            text = "Shadow Color"
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(0, 0, dp(8), 0)
        })
        colorSwatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(initialRs.color)
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            setOnClickListener {
                val cur = readCurrentRs()
                val prevCol = cur.color
                val prevAuto = cur.autoTint
                val prevPreset = cur.preset
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    onLiveChange = { liveCol ->
                        updateRealisticShadow {
                            it.copy(
                                enabled = true,
                                mode = RealisticShadowMode.MANUAL,
                                preset = RealisticShadowPreset.CUSTOM,
                                autoTint = false,
                                color = liveCol
                            )
                        }
                    },
                    onCancel = {
                        updateRealisticShadow {
                            it.copy(autoTint = prevAuto, color = prevCol, preset = prevPreset)
                        }
                    },
                    onConfirm = { picked ->
                        updateRealisticShadow {
                            it.copy(
                                enabled = true,
                                mode = RealisticShadowMode.MANUAL,
                                preset = RealisticShadowPreset.CUSTOM,
                                autoTint = false,
                                color = picked
                            )
                        }
                        syncManualControls(readCurrentRs())
                    }
                )
            }
        }
        colorRow.addView(colorSwatch)
        manualBox.addView(colorRow)

        // Blend Mode Pills
        manualBox.addView(TextView(context).apply {
            text = "Blend Mode"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(4))
        })
        val blendScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, dp(6))
        }
        val blendRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (bm in RealisticShadowBlendMode.values()) {
            val iconRes = when (bm) {
                RealisticShadowBlendMode.MULTIPLY -> R.drawable.ic_blend_multiply
                RealisticShadowBlendMode.NORMAL -> R.drawable.ic_blend_normal
                RealisticShadowBlendMode.DARKEN -> R.drawable.ic_blend_darken
                RealisticShadowBlendMode.SOFT_LIGHT -> R.drawable.ic_blend_soft_light
                RealisticShadowBlendMode.OVERLAY -> R.drawable.ic_blend_overlay
            }
            val card = createProBoxyCard(
                iconRes = iconRes,
                label = bm.label,
                active = bm == initialRs.blendMode,
                widthDp = 88,
                heightDp = 68
            ) {
                updateRealisticShadow {
                    it.copy(
                        enabled = true,
                        mode = RealisticShadowMode.MANUAL,
                        preset = RealisticShadowPreset.CUSTOM,
                        blendMode = bm
                    )
                }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                syncManualControls(readCurrentRs())
            }
            blendViews[bm] = card
            blendRow.addView(card)
        }
        blendScroll.addView(blendRow)
        manualBox.addView(blendScroll)

        val btnReanalyzeManual = createProBoxyCard(
            iconRes = R.drawable.ic_reset,
            label = "Re-analyze Subject",
            active = false,
            widthDp = 160,
            heightDp = 64
        ) {
            for (layer in getTargetLayers()) {
                RealisticShadowEngine.invalidateSubjectAnalysis(layer.id)
            }
            updateRealisticShadow { it.copy(enabled = true, analysisEpoch = it.analysisEpoch + 1) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            canvasStage.invalidate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(64)
            ).apply {
                setMargins(dp(2), dp(4), dp(2), dp(6))
            }
        }
        manualBox.addView(btnReanalyzeManual)

        syncModeVisibility(initialRs.mode)
        syncManualControls(initialRs)

        // Live sync when user drags the light source indicator on canvas
        canvasStage.onRealisticShadowLightChanged = { castDeg, elev ->
            val cur = readCurrentRs()
            syncModeVisibility(cur.mode)
            angleDial.angleDeg = castDeg
            directionCtrl.setValue(castDeg)
            elevationCtrl.setValue(elev)
            markCustomAndSyncPresets(RealisticShadowPreset.CUSTOM)
        }
}

}

private fun ToolPanelHost.addResettableShadowSlider(
    parent: LinearLayout,
    label: String,
    min: Int,
    max: Int,
    current: Int,
    defaultVal: Int,
    formatValue: (Int) -> String,
    onChange: (Int) -> Unit
): SliderControl {
    val d = isDark()
    val block = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        setPadding(0, dp(2), 0, dp(4))
    }

    val headerRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), 0, dp(2), dp(1))
    }
    val tvLabel = TextView(context).apply {
        text = "$label : "
        textSize = 12f
        setTextColor(ThemeManager.textSecondary(d))
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = 12f
        setTextColor(accentBlue())
        typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    var valueState = current.coerceIn(min, max)
    var programmaticSync = false
    lateinit var seekRef: SeekBar

    val btnResetVal = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
            marginStart = dp(6)
        }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(5), dp(5), dp(5), dp(5))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            val next = defaultVal.coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seekRef.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
        }
    }
    headerRow.addView(tvLabel)
    headerRow.addView(tvVal)
    block.addView(headerRow)

    val ctrlRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val range = (max - min).coerceAtLeast(1)
    seekRef = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        ThemeManager.applySeekBarTheme(this, d)
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (programmaticSync) return
                val v = (min + progress).coerceIn(min, max)
                valueState = v
                tvVal.text = formatValue(v)
                if (fromUser) onChange(v)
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
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_minus)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            val next = (valueState - 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seekRef.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
        }
    }

    val btnPlus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_plus_simple)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            val next = (valueState + 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seekRef.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
        }
    }

    ctrlRow.addView(btnMinus)
    ctrlRow.addView(seekRef)
    ctrlRow.addView(btnPlus)
    ctrlRow.addView(btnResetVal)
    block.addView(ctrlRow)
    parent.addView(block)

    return SliderControl { newVal ->
        val clamped = newVal.coerceIn(min, max)
        valueState = clamped
        programmaticSync = true
        seekRef.progress = clamped - min
        programmaticSync = false
        tvVal.text = formatValue(clamped)
}
}
