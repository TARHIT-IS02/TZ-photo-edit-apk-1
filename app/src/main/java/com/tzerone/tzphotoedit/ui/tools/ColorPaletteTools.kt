package com.tzerone.tzphotoedit.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.palette.ColorPaletteCardFactory
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateColorPaletteTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    if (toolId != "color_palette") return false

    val targetLayer = getTargetLayers().firstOrNull() ?: sel
    if (savedPaletteSource == PaletteSource.ELEMENT && targetLayer == null) {
        savedPaletteSource = PaletteSource.CANVAS
    }
    if (savedPaletteSource == PaletteSource.EXTERNAL && savedExternalImagePath.isNullOrBlank()) {
        savedPaletteSource = if (targetLayer != null) PaletteSource.ELEMENT else PaletteSource.CANVAS
    }
    if (targetLayer == null) {
        savedPaletteApplyTarget = PaletteApplyTarget.CANVAS_BG
    }

    var currentApplyTarget = if (targetLayer == null) PaletteApplyTarget.CANVAS_BG else savedPaletteApplyTarget

    fun applySolidColorToTarget(color: Int) = applyPaletteSolidColor(currentApplyTarget, color)
    fun applyGradientToTarget(g: GradientFill) = applyPaletteGradient(currentApplyTarget, g)


    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            snapshotBeforeEdit?.let { prev ->
                updateProjectLive(prev)
            }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        var currentTab = savedPaletteTab
        var currentSource = savedPaletteSource
        var currentResult: ColorPaletteAnalyzer.PaletteAnalysisResult? = null
        var activeColorSelected: Int? = when (val cur = getTargetLayers().firstOrNull() ?: sel) {
            is TextLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.COLOR) cur.color else null
            is ShapeLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.COLOR) cur.color else null
            is ArrowLayer -> if (cur.fillType == FillType.COLOR) cur.color else null
            is BezierLayer -> if (cur.fillEnabled && cur.fillType == FillType.COLOR) cur.color else null
            is ImageLayer -> if (cur.colorOverlayEnabled && cur.colorOverlayFillType == FillType.COLOR) cur.colorOverlay else null
            else -> {
                val bg = getProject().activeArtboard().background
                if (bg.type == BackgroundType.COLOR) bg.color else null
            }
        }
        var activeGradSelected: GradientFill? = when (val cur = getTargetLayers().firstOrNull() ?: sel) {
            is TextLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.GRADIENT) cur.gradient else null
            is ShapeLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.GRADIENT) cur.gradient else null
            is ArrowLayer -> if (cur.fillType == FillType.GRADIENT) cur.gradient else null
            is BezierLayer -> if (cur.fillEnabled && cur.fillType == FillType.GRADIENT) cur.gradient else null
            is ImageLayer -> if (cur.colorOverlayEnabled && cur.colorOverlayFillType == FillType.GRADIENT) cur.colorOverlayGradient else null
            else -> {
                val bg = getProject().activeArtboard().background
                if (bg.type == BackgroundType.GRADIENT) bg.gradient else null
            }
        }
        var harmonySeedOverride: Int? = null
        var loadGeneration = 0

        // Pinned top header: full-width segmented mode tabs + evenly spaced source & action bar
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        val tabBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val btnTabColors = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Colors", R.drawable.ic_color_palette, currentTab == PaletteTab.COLORS
        ) {}
        val btnTabGrads = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Gradients", R.drawable.ic_color_fill, currentTab == PaletteTab.GRADIENTS
        ) {}
        val btnTabHarmonies = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Harmony", R.drawable.ic_palette_harmony, currentTab == PaletteTab.HARMONIES
        ) {}
        tabBox.addView(btnTabColors)
        tabBox.addView(btnTabGrads)
        tabBox.addView(btnTabHarmonies)
        headerBar.addView(tabBox)

        val srcRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeHeaderActionPill(label: String, active: Boolean, iconRes: Int? = null, onClick: () -> Unit): LinearLayout {
            return ColorPaletteCardFactory.createBoxyActionTile(context, d, label, active, iconRes, onClick)
        }

        fun makeMiniActionChip(
            label: String,
            active: Boolean = false,
            textColorOverride: Int? = null,
            bgColorOverride: Int? = null,
            onClick: () -> Unit
        ): TextView {
            return ColorPaletteCardFactory.createBoxyChip(
                context, d, label, active, textColorOverride, bgColorOverride, onClick
            )
        }

        val contentHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun styleTabs() {
            fun styleTab(card: LinearLayout, selected: Boolean) {
                val fg = if (selected) ThemeManager.pillTextColor(d, true) else ThemeManager.textSecondary(d)
                card.background = GradientDrawable().apply {
                    setColor(if (selected) ColorPaletteCardFactory.boxyActiveFill(d) else ThemeManager.panelSecondaryBg(d))
                    cornerRadius = dp(11).toFloat()
                    setStroke(dp(1), if (selected) ColorPaletteCardFactory.boxyActiveStroke(d) else ThemeManager.borderColor(d))
                }
                (card.getChildAt(0) as? ImageView)?.setColorFilter(fg)
                (card.getChildAt(1) as? TextView)?.setTextColor(fg)
            }
            styleTab(btnTabColors, currentTab == PaletteTab.COLORS)
            styleTab(btnTabGrads, currentTab == PaletteTab.GRADIENTS)
            styleTab(btnTabHarmonies, currentTab == PaletteTab.HARMONIES)
        }

        fun addCategoryHeader(title: String, badge: String? = null) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(3), dp(2), dp(2))
            }
            row.addView(TextView(context).apply {
                text = title
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (!badge.isNullOrBlank()) {
                row.addView(TextView(context).apply {
                    text = badge
                    textSize = 10.2f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    background = GradientDrawable().apply {
                        setColor(ThemeManager.panelSecondaryBg(d))
                        cornerRadius = dp(6).toFloat()
                    }
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                })
            }
            contentHost.addView(row)
        }

        fun formatGradAngleBadge(g: GradientFill): String {
            return when (g.type) {
                GradientDirection.RADIAL -> "Radial"
                GradientDirection.LINEAR_H -> "0° H"
                GradientDirection.LINEAR_V -> "90° V"
                GradientDirection.LINEAR_DIAG -> "${g.angle.roundToInt()}°"
            }
        }

        fun createGradientSwatchCard(g: GradientFill, isSel: Boolean, onTap: () -> Unit): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(3), dp(1), dp(4), dp(2)) }
                val dot = object : View(context) {
                    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
                    override fun onDraw(canvas: Canvas) {
                        val cx = width / 2f
                        val cy = height / 2f
                        val sw = dp(if (isSel) 3 else 1).toFloat()
                        val r = (min(width, height) / 2f - sw).coerceAtLeast(1f)
                        val s = r * 2f
                        paint.shader = ShapePathBuilder.createShader(g, cx - r, cy - r, s, s)
                        canvas.drawCircle(cx, cy, r, paint)
                        paint.shader = null
                        strokePaint.strokeWidth = sw
                        strokePaint.color = if (isSel) Color.WHITE else ThemeManager.borderColor(d)
                        canvas.drawCircle(cx, cy, r, strokePaint)
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                }
                addView(dot)
                addView(TextView(context).apply {
                    text = formatGradAngleBadge(g)
                    textSize = 9.5f
                    setTextColor(if (isSel) accentBlue() else ThemeManager.textSecondary(d))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(1), 0, 0)
                })
                setOnClickListener { onTap() }
            }
        }

        fun resolveBackdropComparisonColor(): Int {
            val curLayer = getTargetLayers().firstOrNull() ?: sel
            if (currentApplyTarget == PaletteApplyTarget.STROKE || currentApplyTarget == PaletteApplyTarget.SHADOW) {
                when (curLayer) {
                    is TextLayer -> if (curLayer.colorEnabled) return curLayer.color
                    is ShapeLayer -> if (curLayer.colorEnabled) return curLayer.color
                    is ArrowLayer -> return curLayer.color
                    is BezierLayer -> if (curLayer.fillEnabled) return curLayer.color
                    else -> {}
                }
            }
            val bg = getProject().activeArtboard().background
            return when (bg.type) {
                BackgroundType.GRADIENT -> bg.gradient.stops.firstOrNull()?.color ?: bg.color
                BackgroundType.COLOR -> bg.color
                else -> Color.WHITE
            }
        }

        fun addSolidPaletteGroup(
            label: String,
            colors: List<Int>,
            scrollKey: String,
            badgeText: String? = null,
            onPick: ((Int) -> Unit)? = null,
            onRefresh: () -> Unit
        ) {
            if (colors.isEmpty()) return
            addCategoryHeader(label, badgeText ?: "${colors.size}")
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(2) }
            }
            bindScrollMemory(scrollKey, hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            for (c in colors) {
                val isSel = activeColorSelected == c
                val dot = ColorPaletteCardFactory.createLargeSwatchView(context, d, c, isSel) {
                    if (onPick != null) {
                        onPick(c)
                    } else {
                        activeColorSelected = c
                        activeGradSelected = null
                        harmonySeedOverride = c
                        applySolidColorToTarget(c)
                    }
                    onRefresh()
                }
                row.addView(dot)
            }
            hs.addView(row)
            contentHost.addView(hs)
        }

        fun addGradientPaletteGroup(
            label: String,
            badge: String?,
            gradients: List<GradientFill>,
            scrollKey: String,
            onRefresh: () -> Unit
        ) {
            if (gradients.isEmpty()) return
            addCategoryHeader(label, badge)
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(2) }
            }
            bindScrollMemory(scrollKey, hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
            for (g in gradients) {
                val isSel = activeGradSelected == g
                row.addView(createGradientSwatchCard(g, isSel) {
                    activeGradSelected = g
                    activeColorSelected = null
                    applyGradientToTarget(g)
                    onRefresh()
                })
            }
            hs.addView(row)
            contentHost.addView(hs)
        }

        fun addTargetAndInspectorStrip(
            res: ColorPaletteAnalyzer.PaletteAnalysisResult,
            onRefresh: () -> Unit
        ) {
            // 1) Apply-To Target Selector Row (full-width accessible chips)
            val targetRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
                setPadding(0, dp(1), 0, dp(1))
            }
            val availableTargets = if (targetLayer != null) {
                PaletteApplyTarget.values().toList()
            } else {
                listOf(PaletteApplyTarget.CANVAS_BG)
            }
            for (t in availableTargets) {
                val chip = makeMiniActionChip(t.label, active = currentApplyTarget == t) {
                    currentApplyTarget = t
                    savedPaletteApplyTarget = t
                    onRefresh()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                        setMargins(dp(2), 0, dp(2), 0)
                    }
                }
                targetRow.addView(chip)
            }
            contentHost.addView(targetRow)

            // 2) Live Inspector & Remix Strip (HEX + WCAG Contrast + Save + Gradient Remix)
            val inspectScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(3) }
            }
            bindScrollMemory("color_palette_inspector", inspectScroll)
            val inspectRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(3), dp(4), dp(3))
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(d))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            }

            val inspectedColor = activeColorSelected
                ?: activeGradSelected?.stops?.firstOrNull()?.color
                ?: res.primaryColors.firstOrNull()
                ?: Color.parseColor("#3B82F6")
            val hexCode = ColorPaletteAnalyzer.toHex(inspectedColor)
            val backdropColor = resolveBackdropComparisonColor()
            val ratio = ColorPaletteAnalyzer.contrastRatio(inspectedColor, backdropColor)
            val rating = ColorPaletteAnalyzer.wcagRating(ratio)
            val ratioStr = String.format(Locale.US, "%.1f:1 %s", ratio, rating)
            val ratingColor = when {
                ratio >= 4.5 -> Color.parseColor("#10B981")
                ratio >= 3.0 -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#EF4444")
            }

            // Color preview dot
            inspectRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(5) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(inspectedColor)
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            })

            // Tap HEX to copy
            inspectRow.addView(
                makeMiniActionChip(
                    label = "$hexCode  Copy",
                    active = false,
                    textColorOverride = ThemeManager.textPrimary(d)
                ) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Color HEX", hexCode))
                    Toast.makeText(context, "Copied $hexCode", Toast.LENGTH_SHORT).show()
                }
            )

            // Contrast pill
            inspectRow.addView(TextView(context).apply {
                text = "Contrast $ratioStr"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                setTextColor(ratingColor)
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
            })

            // Gradient remix controls when on Gradients tab or when active gradient exists
            if (currentTab == PaletteTab.GRADIENTS) {
                val curGrad = activeGradSelected ?: res.primaryGradients.firstOrNull()
                if (curGrad != null) {
                    inspectRow.addView(makeMiniActionChip("Reverse") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, reverseStops = true)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                    inspectRow.addView(makeMiniActionChip("+45°") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, rotateAngleDelta = 45f)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                    val isRadial = curGrad.type == GradientDirection.RADIAL
                    inspectRow.addView(makeMiniActionChip(if (isRadial) "To Linear" else "To Radial") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, forceRadial = !isRadial)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                }
            }

            // 1-tap Save current swatch/gradient
            inspectRow.addView(makeMiniActionChip("Save Swatch") {
                val g = if (currentTab == PaletteTab.GRADIENTS) activeGradSelected else null
                if (g != null) {
                    JsonPresetCodec.saveCustomGradient(context, g)
                    Toast.makeText(context, "Saved gradient preset", Toast.LENGTH_SHORT).show()
                } else {
                    JsonPresetCodec.saveCustomColor(context, inspectedColor)
                    Toast.makeText(context, "Saved $hexCode to presets", Toast.LENGTH_SHORT).show()
                }
            })

            inspectScroll.addView(inspectRow)
            contentHost.addView(inspectScroll)
        }

        fun renderResultUi() {
            styleTabs()
            contentHost.removeAllViews()
            val res = currentResult
            if (res == null) {
                val loadBox = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(20), dp(8), dp(20))
                }
                loadBox.addView(ProgressBar(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
                })
                loadBox.addView(TextView(context).apply {
                    text = "Analyzing colors & gradient alignment..."
                    textSize = 12f
                    setTextColor(ThemeManager.textSecondary(d))
                })
                contentHost.addView(loadBox)
                refreshPanelScroll(left)
                return
            }

            addTargetAndInspectorStrip(res) { renderResultUi() }

            when (currentTab) {
                PaletteTab.COLORS -> {
                    addSolidPaletteGroup("Primary Colors", res.primaryColors, "cp_primary") { renderResultUi() }
                    addSolidPaletteGroup("Highlights", res.highlightColors, "cp_highlights") { renderResultUi() }
                    addSolidPaletteGroup("Shadows / Shaders", res.shadowColors, "cp_shadows") { renderResultUi() }
                    addSolidPaletteGroup("Secondary Tones", res.secondaryColors, "cp_secondary") { renderResultUi() }
                }
                PaletteTab.GRADIENTS -> {
                    val alignLabel = when (res.detectedDirection) {
                        GradientDirection.RADIAL -> "Auto: Radial"
                        else -> "Auto: ${res.detectedAngle.roundToInt()}° • Pos Captured"
                    }
                    addGradientPaletteGroup(
                        label = "Primary Gradients",
                        badge = alignLabel,
                        gradients = res.primaryGradients,
                        scrollKey = "cp_grad_primary"
                    ) { renderResultUi() }
                    addGradientPaletteGroup(
                        label = "Secondary Gradients",
                        badge = "${res.secondaryGradients.size} presets",
                        gradients = res.secondaryGradients,
                        scrollKey = "cp_grad_secondary"
                    ) { renderResultUi() }
                }
                PaletteTab.HARMONIES -> {
                    val seedCandidates = (listOfNotNull(activeColorSelected) + res.primaryColors + res.highlightColors).distinct().take(8)
                    val seedColor = harmonySeedOverride
                        ?: activeColorSelected
                        ?: activeGradSelected?.stops?.firstOrNull()?.color
                        ?: res.primaryColors.firstOrNull()
                        ?: Color.parseColor("#3B82F6")
                    val harmony = ColorPaletteAnalyzer.buildHarmonySet(seedColor)

                    if (seedCandidates.isNotEmpty()) {
                        addSolidPaletteGroup(
                            label = "Seed Color (tap to generate harmonies)",
                            colors = seedCandidates,
                            scrollKey = "cp_harm_seeds",
                            badgeText = ColorPaletteAnalyzer.toHex(seedColor),
                            onPick = { pickedSeed ->
                                harmonySeedOverride = pickedSeed
                                activeColorSelected = pickedSeed
                                activeGradSelected = null
                                applySolidColorToTarget(pickedSeed)
                            }
                        ) { renderResultUi() }
                    }

                    // High-contrast suggested text color pair
                    val textPairRatio = ColorPaletteAnalyzer.contrastRatio(harmony.suggestedTextColor, harmony.baseColor)
                    val pairBadge = String.format(
                        Locale.US,
                        "%s • %.1f:1 %s",
                        ColorPaletteAnalyzer.toHex(harmony.suggestedTextColor),
                        textPairRatio,
                        ColorPaletteAnalyzer.wcagRating(textPairRatio)
                    )
                    addCategoryHeader("Suggested Readable Ink", pairBadge)
                    val pairRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(2), dp(2), dp(2), dp(4))
                    }
                    pairRow.addView(
                        makeMiniActionChip(
                            label = "Apply Ink (${ColorPaletteAnalyzer.toHex(harmony.suggestedTextColor)})",
                            textColorOverride = harmony.suggestedTextColor,
                            bgColorOverride = harmony.baseColor
                        ) {
                            activeColorSelected = harmony.suggestedTextColor
                            activeGradSelected = null
                            applySolidColorToTarget(harmony.suggestedTextColor)
                            renderResultUi()
                        }
                    )
                    contentHost.addView(pairRow)

                    addSolidPaletteGroup("Tints & Shades", harmony.tintsAndShades, "cp_harm_tints") { renderResultUi() }
                    addSolidPaletteGroup("Complementary", harmony.complementary, "cp_harm_comp") { renderResultUi() }
                    addSolidPaletteGroup("Analogous", harmony.analogous, "cp_harm_ana") { renderResultUi() }
                    addSolidPaletteGroup("Triadic", harmony.triadic, "cp_harm_tri") { renderResultUi() }
                    addSolidPaletteGroup("Split-Complementary", harmony.splitComplementary, "cp_harm_split") { renderResultUi() }
                    addSolidPaletteGroup("Tetradic", harmony.tetradic, "cp_harm_tet") { renderResultUi() }

                    val harmGradients = buildList {
                        if (harmony.complementary.size >= 2) {
                            add(
                                GradientFill(
                                    type = GradientDirection.LINEAR_DIAG,
                                    angle = 135f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.baseColor),
                                        GradientStop(1f, harmony.complementary[1])
                                    )
                                )
                            )
                        }
                        if (harmony.analogous.size >= 3) {
                            add(
                                GradientFill(
                                    type = GradientDirection.LINEAR_H,
                                    angle = 90f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.analogous[0]),
                                        GradientStop(0.5f, harmony.baseColor),
                                        GradientStop(1f, harmony.analogous[2])
                                    )
                                )
                            )
                        }
                        if (harmony.triadic.size >= 3) {
                            add(
                                GradientFill(
                                    type = GradientDirection.RADIAL,
                                    angle = 0f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.tintsAndShades.getOrElse(1) { harmony.baseColor }),
                                        GradientStop(0.55f, harmony.triadic[1]),
                                        GradientStop(1f, harmony.triadic[2])
                                    ),
                                    startX = 0.5f,
                                    startY = 0.5f,
                                    endX = 0.96f,
                                    endY = 0.96f
                                )
                            )
                        }
                    }.map { ColorPaletteAnalyzer.normalizeGradientAlignment(it) }
                    addGradientPaletteGroup(
                        label = "Harmony Gradients",
                        badge = "${harmGradients.size} generated",
                        gradients = harmGradients,
                        scrollKey = "cp_harm_grads"
                    ) { renderResultUi() }
                }
            }
            refreshPanelScroll(left)
        }

        fun triggerAnalysis(forceReload: Boolean = false) {
            val ab = getProject().activeArtboard()
            val activeLayer = getTargetLayers().firstOrNull() ?: sel
            val cacheKey = when (currentSource) {
                PaletteSource.ELEMENT -> when (activeLayer) {
                    is ImageLayer -> "img_${activeLayer.uriString}_${activeLayer.cropLeft}_${activeLayer.cropTop}_${activeLayer.cropRight}_${activeLayer.cropBottom}"
                    is ShapeLayer -> "shp_${activeLayer.id}_${activeLayer.effectiveFillType()}_${activeLayer.color}_${activeLayer.gradient.hashCode()}_${activeLayer.textureUri}"
                    is TextLayer -> "txt_${activeLayer.id}_${activeLayer.effectiveFillType()}_${activeLayer.color}_${activeLayer.gradient.hashCode()}_${activeLayer.textureUri}"
                    is ArrowLayer -> "arr_${activeLayer.id}_${activeLayer.fillType}_${activeLayer.color}_${activeLayer.gradient.hashCode()}"
                    is BezierLayer -> "bez_${activeLayer.id}_${activeLayer.fillType}_${activeLayer.color}_${activeLayer.gradient.hashCode()}"
                    else -> "canvas_${ab.id}_${getProject().layers.size}"
                }
                PaletteSource.CANVAS -> "canvas_${ab.id}_${getProject().layers.size}_${ab.background.type}_${ab.background.color}_${ab.background.gradient.hashCode()}_${ab.background.imageUri}"
                PaletteSource.EXTERNAL -> "ext_${savedExternalImagePath ?: ""}"
            }

            if (!forceReload) {
                paletteAnalysisCache[cacheKey]?.let { cached ->
                    currentResult = cached
                    renderResultUi()
                    return
                }
            }

            currentResult = null
            renderResultUi()
            val gen = ++loadGeneration
            val appCtx = context.applicationContext
            val snapshotProj = getProject()

            RenderCacheManager.ioExecutor.execute {
                try {
                    val computed = runCatching {
                        when (currentSource) {
                            PaletteSource.EXTERNAL -> {
                                val path = savedExternalImagePath
                                val bmp = if (!path.isNullOrBlank() && File(path).exists()) {
                                    decodeSampledBitmapForPalette(path, 220)
                                } else null
                                if (bmp != null) {
                                    try {
                                        bitmapToAnalysis(bmp)
                                    } finally {
                                        if (!bmp.isRecycled) bmp.recycle()
                                    }
                                } else {
                                    ColorPaletteAnalyzer.analyzeSolidColor(Color.parseColor("#3B82F6"))
                                }
                            }
                            PaletteSource.ELEMENT -> {
                                when {
                                    activeLayer is ImageLayer && activeLayer.uriString.isNotBlank() -> {
                                        val bmp = PixelLabRenderer.loadHighResBitmap(appCtx, activeLayer.uriString, 220)
                                            ?: decodeSampledBitmapForPalette(activeLayer.uriString, 220)
                                        if (bmp != null) {
                                            try {
                                                bitmapToAnalysis(bmp)
                                            } finally {
                                                if (!bmp.isRecycled) bmp.recycle()
                                            }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.colorOverlay)
                                        }
                                    }
                                    activeLayer is ShapeLayer && !activeLayer.textureUri.isNullOrBlank() -> {
                                        val bmp = activeLayer.textureUri?.let { decodeSampledBitmapForPalette(it, 220) }
                                        if (bmp != null) {
                                            try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                        }
                                    }
                                    activeLayer is TextLayer && !activeLayer.textureUri.isNullOrBlank() -> {
                                        val bmp = activeLayer.textureUri?.let { decodeSampledBitmapForPalette(it, 220) }
                                        if (bmp != null) {
                                            try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                        }
                                    }
                                    activeLayer is ShapeLayer && activeLayer.effectiveFillType() == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is TextLayer && activeLayer.effectiveFillType() == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is ArrowLayer && activeLayer.fillType == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is BezierLayer && activeLayer.fillEnabled && activeLayer.fillType == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is ShapeLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                    activeLayer is TextLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                    activeLayer is ArrowLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.color)
                                    activeLayer is BezierLayer -> ColorPaletteAnalyzer.analyzeSolidColor(
                                        if (activeLayer.fillEnabled) activeLayer.color else activeLayer.stroke.color
                                    )
                                    else -> {
                                        val aspect = ab.width.coerceAtLeast(1).toFloat() / ab.height.coerceAtLeast(1).toFloat()
                                        val sw = if (aspect >= 1f) 200 else (200f * aspect).roundToInt().coerceAtLeast(64)
                                        val sh = if (aspect < 1f) 200 else (200f / aspect).roundToInt().coerceAtLeast(64)
                                        val bmp = PixelLabRenderer.exportArtboardToBitmap(appCtx, snapshotProj, ab, sw, sh, includeBackground = true)
                                        try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                    }
                                }
                            }
                            PaletteSource.CANVAS -> {
                                val aspect = ab.width.coerceAtLeast(1).toFloat() / ab.height.coerceAtLeast(1).toFloat()
                                val sw = if (aspect >= 1f) 200 else (200f * aspect).roundToInt().coerceAtLeast(64)
                                val sh = if (aspect < 1f) 200 else (200f / aspect).roundToInt().coerceAtLeast(64)
                                val bmp = PixelLabRenderer.exportArtboardToBitmap(appCtx, snapshotProj, ab, sw, sh, includeBackground = true)
                                try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                            }
                        }
                    }.getOrElse {
                        ColorPaletteAnalyzer.analyzeSolidColor(Color.parseColor("#3B82F6"))
                    }

                    RenderCacheManager.postMain {
                        if (!left.isAttachedToWindow || gen != loadGeneration) return@postMain
                        paletteAnalysisCache[cacheKey] = computed
                        currentResult = computed
                        renderResultUi()
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }

        fun rebuildSourceRow() {
            srcRow.removeAllViews()
            if (targetLayer != null) {
                srcRow.addView(makeHeaderActionPill("Element", currentSource == PaletteSource.ELEMENT, R.drawable.ic_palette_element) {
                    currentSource = PaletteSource.ELEMENT
                    savedPaletteSource = currentSource
                    rebuildSourceRow()
                    triggerAnalysis()
                })
            }
            srcRow.addView(makeHeaderActionPill("Canvas", currentSource == PaletteSource.CANVAS, R.drawable.ic_palette_canvas) {
                currentSource = PaletteSource.CANVAS
                savedPaletteSource = currentSource
                rebuildSourceRow()
                triggerAnalysis()
            })
            srcRow.addView(makeHeaderActionPill("Pick Image", currentSource == PaletteSource.EXTERNAL, R.drawable.ic_import_image) {
                onPickPaletteAnalyzeImage { pickedPath ->
                    if (pickedPath.isNotBlank()) {
                        savedExternalImagePath = pickedPath
                        currentSource = PaletteSource.EXTERNAL
                        savedPaletteSource = PaletteSource.EXTERNAL
                        rebuildSourceRow()
                        triggerAnalysis(forceReload = true)
                    }
                }
            })
            srcRow.addView(makeHeaderActionPill("Save All", active = false, iconRes = R.drawable.ic_save) {
                val res = currentResult ?: return@makeHeaderActionPill
                val harmonyExtra = if (currentTab == PaletteTab.HARMONIES) {
                    val seedColor = harmonySeedOverride
                        ?: activeColorSelected
                        ?: res.primaryColors.firstOrNull()
                        ?: Color.parseColor("#3B82F6")
                    ColorPaletteAnalyzer.buildHarmonySet(seedColor).allHarmonyColors
                } else emptyList()
                val colorsToSave = (res.allSolidColors + harmonyExtra).distinct()
                JsonPresetCodec.saveCustomColors(context, colorsToSave)
                JsonPresetCodec.saveCustomGradients(context, res.allGradients)
                Toast.makeText(
                    context,
                    "Saved ${colorsToSave.size} colors & ${res.allGradients.size} gradients",
                    Toast.LENGTH_SHORT
                ).show()
            })
        }

        btnTabColors.setOnClickListener {
            if (currentTab != PaletteTab.COLORS) {
                currentTab = PaletteTab.COLORS
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }
        btnTabGrads.setOnClickListener {
            if (currentTab != PaletteTab.GRADIENTS) {
                currentTab = PaletteTab.GRADIENTS
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }
        btnTabHarmonies.setOnClickListener {
            if (currentTab != PaletteTab.HARMONIES) {
                currentTab = PaletteTab.HARMONIES
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }

        headerBar.addView(srcRow)
        pinHeaderRow(left, headerBar)
        left.addView(contentHost)

        rebuildSourceRow()
        triggerAnalysis()
    }
    return true
}
