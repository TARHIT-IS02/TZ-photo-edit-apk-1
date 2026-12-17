package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.figmaLayoutPresets
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutCategory
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

/**
 * Advanced Figma-style Layout & Frame Preset system supporting phones, tablets,
 * desktop/PC screens, social/app frames, multi-frame responsive layout packs,
 * and saved custom user artboard layouts / aspect ratios.
 */
internal object LayoutPresetDialog {

    fun show(
        context: Context,
        currentArtboards: List<FrameSpec> = emptyList(),
        onAddFrames: (List<FrameSpec>) -> Unit,
        onResizeCurrentArtboard: (FrameSpec) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        fun dp(v: Int) = (v * context.resources.displayMetrics.density).roundToInt()

        val categories = FigmaLayoutCategory.entries
        var activeCategory = FigmaLayoutCategory.PHONE
        var selectedPreset: FigmaLayoutPreset? =
            figmaLayoutPresets.first { it.category == activeCategory }

        // Keep typed custom values across tab rebuilds
        var draftSaveName = ""
        var draftCustomName = ""
        var draftWidthText = (currentArtboards.firstOrNull()?.width ?: 1080).toString()
        var draftHeightText = (currentArtboards.firstOrNull()?.height ?: 1080).toString()

        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(catRow)
        }

        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        val listScroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(listCol)
        }

        val catViews = LinkedHashMap<FigmaLayoutCategory, TextView>()
        var btnResizeRef: TextView? = null
        var btnAddRef: TextView? = null

        fun parseDraftFrame(): FrameSpec? {
            val w = draftWidthText.trim().toIntOrNull() ?: return null
            val h = draftHeightText.trim().toIntOrNull() ?: return null
            if (w <= 0 || h <= 0) return null
            val cw = w.coerceIn(64, 8192)
            val ch = h.coerceIn(64, 8192)
            val nm = draftCustomName.trim().ifEmpty { "Custom ${cw}×${ch}" }
            return FrameSpec(nm, cw, ch)
        }

        fun resolveActiveFrames(): List<FrameSpec> {
            val sel = selectedPreset
            if (sel != null && sel.frames.isNotEmpty()) return sel.frames
            if (activeCategory == FigmaLayoutCategory.CUSTOM) {
                parseDraftFrame()?.let { return listOf(it) }
            }
            return emptyList()
        }

        fun updateFooterButtons() {
            val frames = resolveActiveFrames()
            val hasAny = frames.isNotEmpty()
            val isSingle = frames.size == 1
            btnResizeRef?.apply {
                isEnabled = isSingle
                alpha = if (isSingle) 1f else 0.35f
            }
            btnAddRef?.apply {
                isEnabled = hasAny
                alpha = if (hasAny) 1f else 0.35f
                text = if (frames.size > 1) {
                    "ADD ${frames.size} FRAMES"
                } else {
                    "ADD FRAME"
                }
            }
        }

        fun makeStyledInput(hintText: String, initialValue: String, numeric: Boolean = false): EditText {
            return EditText(context).apply {
                hint = hintText
                setText(initialValue)
                setTextColor(ThemeManager.textPrimary(dark))
                setHintTextColor(ThemeManager.textSecondary(dark))
                textSize = 12.5f
                isSingleLine = true
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (dark) Color.parseColor("#1E1E24") else Color.parseColor("#F8FAFC"))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(dark))
                }
            }
        }

        fun makeActionButton(label: String, iconRes: Int, filled: Boolean, onClick: () -> Unit): LinearLayout {
            val accent = ThemeManager.accentPrimary(dark)
            val fg = if (filled) ThemeManager.pillTextColor(dark, true) else accent
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (filled) accent else ThemeManager.accentSoftBg(dark))
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), accent)
                }
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(iconRes)
                    setColorFilter(fg)
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(fg)
                    isSingleLine = true
                })
                setOnClickListener { onClick() }
            }
        }

        fun addPresetRow(
            preset: FigmaLayoutPreset,
            deletable: Boolean,
            onRefresh: () -> Unit
        ) {
            val activeStroke = ThemeManager.accentPrimary(dark)
            val activeBg = ThemeManager.accentSoftBg(dark)
            val inactiveBg = ThemeManager.cardElevatedBg(dark)
            val inactiveBorder = ThemeManager.borderColor(dark)
            val isSel = selectedPreset?.id == preset.id

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                background = GradientDrawable().apply {
                    setColor(if (isSel) activeBg else inactiveBg)
                    cornerRadius = dp(8).toFloat()
                    setStroke(dp(1), if (isSel) activeStroke else inactiveBorder)
                }
            }

            // Aspect ratio wireframe preview uniformly scaled to fit multi-frame packs without clipping
            val previewWrap = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(dp(56), dp(42)).apply {
                    marginEnd = dp(12)
                }
            }
            val previewSpecs = preset.frames.take(3)
            val previewBoxes = MultiSelectAndArtboardMath.computeLayoutPreviewBoxes(
                frames = previewSpecs,
                maxTotalWidthDp = 46f,
                maxTotalHeightDp = 34f,
                gapDp = 3f,
                minSideDp = 5f
            )
            for ((idx, box) in previewBoxes.withIndex()) {
                val pw = dp(box.widthDp.roundToInt()).coerceAtLeast(dp(5))
                val ph = dp(box.heightDp.roundToInt()).coerceAtLeast(dp(5))
                previewWrap.addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(pw, ph).apply {
                        if (idx > 0) marginStart = dp(3)
                    }
                    background = GradientDrawable().apply {
                        setColor(if (dark) Color.parseColor("#2A2A32") else Color.WHITE)
                        cornerRadius = dp(3).toFloat()
                        setStroke(dp(1), if (isSel) activeStroke else Color.parseColor("#94A3B8"))
                    }
                })
            }
            row.addView(previewWrap)

            val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(context).apply {
                    text = preset.title
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ThemeManager.textPrimary(dark))
                })
                addView(TextView(context).apply {
                    text = preset.subtitle
                    textSize = 11.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(textCol)

            row.addView(TextView(context).apply {
                text = if (preset.frames.size > 1) "${preset.frames.size}x" else "Frame"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(if (isSel) activeStroke else ThemeManager.textSecondary(dark))
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = ThemeManager.pillDrawable(context, dark, active = isSel, radiusDp = 8)
            })

            if (deletable) {
                row.addView(ImageButton(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(6) }
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(R.drawable.ic_delete)
                    setColorFilter(ThemeManager.dangerColor(dark))
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        cornerRadius = dp(6).toFloat()
                        setStroke(dp(1), ThemeManager.borderColor(dark))
                    }
                    contentDescription = "Delete custom layout"
                    setOnClickListener {
                        JsonPresetCodec.deleteCustomLayoutPreset(context, preset.id)
                        if (selectedPreset?.id == preset.id) {
                            selectedPreset = null
                        }
                        onRefresh()
                    }
                })
            }

            row.setOnClickListener {
                selectedPreset = preset
                onRefresh()
            }
            listCol.addView(row)
        }

        fun rebuildPresetList() {
            listCol.removeAllViews()
            val cardBg = ThemeManager.cardElevatedBg(dark)
            val cardBorder = ThemeManager.borderColor(dark)

            if (activeCategory == FigmaLayoutCategory.CUSTOM) {
                val savedCustoms = JsonPresetCodec.loadCustomLayoutPresets(context)
                if (selectedPreset?.category != FigmaLayoutCategory.CUSTOM ||
                    savedCustoms.none { it.id == selectedPreset?.id }
                ) {
                    selectedPreset = savedCustoms.firstOrNull()
                }

                // Card 1: Save current artboard / layout configuration
                if (currentArtboards.isNotEmpty()) {
                    val summary = if (currentArtboards.size == 1) {
                        val f = currentArtboards.first()
                        "1 artboard • ${f.width} × ${f.height}"
                    } else {
                        "${currentArtboards.size} artboards • " +
                            currentArtboards.take(2).joinToString(", ") { "${it.width}×${it.height}" } +
                            if (currentArtboards.size > 2) "…" else ""
                    }

                    val saveCard = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(10) }
                        background = GradientDrawable().apply {
                            setColor(cardBg)
                            cornerRadius = dp(8).toFloat()
                            setStroke(dp(1), cardBorder)
                        }
                    }
                    saveCard.addView(TextView(context).apply {
                        text = "Save Current Artboard Layout"
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.textPrimary(dark))
                    })
                    saveCard.addView(TextView(context).apply {
                        text = summary
                        textSize = 11f
                        setTextColor(ThemeManager.textSecondary(dark))
                        setPadding(0, dp(2), 0, dp(8))
                    })
                    val saveRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val etSaveName = makeStyledInput("Layout name (optional)", draftSaveName).apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(8)
                        }
                    }
                    saveRow.addView(etSaveName)
                    saveRow.addView(makeActionButton("Save", R.drawable.ic_save, filled = true) {
                        val label = etSaveName.text.toString().trim().ifEmpty {
                            if (currentArtboards.size == 1) {
                                val f = currentArtboards.first()
                                "${f.name} (${f.width}×${f.height})"
                            } else {
                                "Layout Pack (${currentArtboards.size} frames)"
                            }
                        }
                        val saved = JsonPresetCodec.saveCustomLayoutPreset(context, label, currentArtboards)
                        draftSaveName = ""
                        selectedPreset = saved
                        Toast.makeText(context, "Saved current layout", Toast.LENGTH_SHORT).show()
                        rebuildPresetList()
                    })
                    saveCard.addView(saveRow)
                    listCol.addView(saveCard)
                }

                // Card 2: Modern boxy Custom Size / Aspect Ratio creator
                val createCard = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(12) }
                    background = GradientDrawable().apply {
                        setColor(cardBg)
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), cardBorder)
                    }
                }

                fun gcdInt(a: Int, b: Int): Int {
                    var x = kotlin.math.abs(a)
                    var y = kotlin.math.abs(b)
                    while (y != 0) {
                        val t = y
                        y = x % y
                        x = t
                    }
                    return x.coerceAtLeast(1)
                }

                val ratioBadge = TextView(context).apply {
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.accentPrimary(dark))
                    setPadding(dp(9), dp(4), dp(9), dp(4))
                    background = ThemeManager.pillDrawable(context, dark, active = true, radiusDp = 8)
                }
                val headerRowCustom = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(8) }
                    addView(TextView(context).apply {
                        text = "Custom Size / Aspect Ratio"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.textPrimary(dark))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(ratioBadge)
                }
                createCard.addView(headerRowCustom)

                val etW = makeStyledInput("1080", draftWidthText, numeric = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                val etH = makeStyledInput("1080", draftHeightText, numeric = true).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                val etCustomName = makeStyledInput("Preset name (optional)", draftCustomName).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }

                val quickRatios = listOf(
                    Triple("1:1", 1080, 1080),
                    Triple("4:5", 1080, 1350),
                    Triple("3:4", 1080, 1440),
                    Triple("4:3", 1440, 1080),
                    Triple("16:9", 1920, 1080),
                    Triple("9:16", 1080, 1920)
                )
                val ratioViews = ArrayList<TextView>(quickRatios.size)

                fun refreshCustomPreview() {
                    val w = etW.text.toString().trim().toIntOrNull()?.coerceIn(1, 99999)
                    val h = etH.text.toString().trim().toIntOrNull()?.coerceIn(1, 99999)
                    if (w != null && h != null) {
                        val g = gcdInt(w, h)
                        ratioBadge.text = "${w / g}:${h / g}"
                    } else {
                        ratioBadge.text = "Custom"
                    }
                    for (i in quickRatios.indices) {
                        val (_, rw, rh) = quickRatios[i]
                        val act = (w == rw && h == rh)
                        ratioViews[i].background = GradientDrawable().apply {
                            setColor(
                                if (act) ThemeManager.accentSoftBg(dark)
                                else (if (dark) Color.parseColor("#262628") else Color.parseColor("#F1F5F9"))
                            )
                            cornerRadius = dp(9).toFloat()
                            setStroke(
                                dp(1),
                                if (act) ThemeManager.accentPrimary(dark) else cardBorder
                            )
                        }
                        ratioViews[i].setTextColor(
                            if (act) ThemeManager.accentPrimary(dark) else ThemeManager.textPrimary(dark)
                        )
                    }
                }

                // Quick ratio boxy chips
                val ratioRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(10) }
                }
                for ((label, rw, rh) in quickRatios) {
                    val tv = TextView(context).apply {
                        text = label
                        textSize = 11f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                            setMargins(dp(2), 0, dp(2), 0)
                        }
                        setOnClickListener {
                            draftWidthText = rw.toString()
                            draftHeightText = rh.toString()
                            etW.setText(draftWidthText)
                            etH.setText(draftHeightText)
                            selectedPreset = null
                            refreshCustomPreview()
                            updateFooterButtons()
                        }
                    }
                    ratioViews.add(tv)
                    ratioRow.addView(tv)
                }
                createCard.addView(ratioRow)

                val widthBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(context).apply {
                        text = "WIDTH (PX)"
                        textSize = 10f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.textSecondary(dark))
                        setPadding(dp(2), 0, 0, dp(3))
                    })
                    addView(etW)
                }
                val heightBox = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    addView(TextView(context).apply {
                        text = "HEIGHT (PX)"
                        textSize = 10f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(ThemeManager.textSecondary(dark))
                        setPadding(dp(2), 0, 0, dp(3))
                    })
                    addView(etH)
                }
                val btnSwap = TextView(context).apply {
                    text = "⇄"
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.accentPrimary(dark))
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                        setMargins(dp(6), dp(14), dp(6), 0)
                    }
                    background = GradientDrawable().apply {
                        setColor(if (dark) Color.parseColor("#262628") else Color.parseColor("#F1F5F9"))
                        cornerRadius = dp(10).toFloat()
                        setStroke(dp(1), cardBorder)
                    }
                    setOnClickListener {
                        val oldW = etW.text.toString()
                        val oldH = etH.text.toString()
                        draftWidthText = oldH
                        draftHeightText = oldW
                        etW.setText(oldH)
                        etH.setText(oldW)
                        selectedPreset = null
                        refreshCustomPreview()
                        updateFooterButtons()
                    }
                }
                val dimRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                dimRow.addView(widthBox)
                dimRow.addView(btnSwap)
                dimRow.addView(heightBox)
                createCard.addView(dimRow)
                createCard.addView(etCustomName)

                val dimWatcher = object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable?) {
                        draftWidthText = etW.text.toString()
                        draftHeightText = etH.text.toString()
                        selectedPreset = null
                        refreshCustomPreview()
                        updateFooterButtons()
                    }
                }
                etW.addTextChangedListener(dimWatcher)
                etH.addTextChangedListener(dimWatcher)
                refreshCustomPreview()

                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                btnRow.addView(makeActionButton("Save Custom", R.drawable.ic_plus_simple, filled = false) {
                    draftWidthText = etW.text.toString()
                    draftHeightText = etH.text.toString()
                    draftCustomName = etCustomName.text.toString()
                    val frame = parseDraftFrame()
                    if (frame == null) {
                        Toast.makeText(context, "Enter valid width and height", Toast.LENGTH_SHORT).show()
                        return@makeActionButton
                    }
                    val saved = JsonPresetCodec.saveCustomLayoutPreset(context, frame.name, listOf(frame))
                    draftCustomName = ""
                    selectedPreset = saved
                    Toast.makeText(context, "Custom layout saved", Toast.LENGTH_SHORT).show()
                    rebuildPresetList()
                })
                createCard.addView(btnRow)
                listCol.addView(createCard)

                // Saved Custom Layouts Header + List
                listCol.addView(TextView(context).apply {
                    text = "Saved Custom Layouts (${savedCustoms.size})"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(dp(2), dp(2), dp(2), dp(6))
                })

                if (savedCustoms.isEmpty()) {
                    listCol.addView(TextView(context).apply {
                        text = "No saved custom layouts yet. Save your current artboard above or create a custom size."
                        textSize = 12f
                        setTextColor(ThemeManager.textSecondary(dark))
                        gravity = Gravity.CENTER
                        setPadding(dp(14), dp(18), dp(14), dp(18))
                        background = GradientDrawable().apply {
                            setColor(cardBg)
                            cornerRadius = dp(8).toFloat()
                            setStroke(dp(1), cardBorder)
                        }
                    })
                } else {
                    for (preset in savedCustoms) {
                        addPresetRow(preset, deletable = true) { rebuildPresetList() }
                    }
                }
                updateFooterButtons()
                return
            }

            val items = figmaLayoutPresets.filter { it.category == activeCategory }
            if (items.none { it.id == selectedPreset?.id } && items.isNotEmpty()) {
                selectedPreset = items.first()
            }
            for (preset in items) {
                addPresetRow(preset, deletable = false) { rebuildPresetList() }
            }
            updateFooterButtons()
        }

        fun updateCatTabs() {
            for ((cat, tv) in catViews) {
                val active = cat == activeCategory
                tv.background = ThemeManager.pillDrawable(context, dark, active = active, radiusDp = 8)
                tv.setTextColor(
                    if (active) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark)
                )
            }
        }

        for (cat in categories) {
            val tab = TextView(context).apply {
                text = cat.label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                setOnClickListener {
                    activeCategory = cat
                    updateCatTabs()
                    rebuildPresetList()
                }
            }
            catViews[cat] = tab
            catRow.addView(tab)
        }
        updateCatTabs()

        val dm = context.resources.displayMetrics
        val dialogHeight = (dm.heightPixels * 0.72f).roundToInt().coerceIn(dp(380), dp(640))

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Layout Frames",
            subtitle = "Devices, Desktop, Social, Packs & Custom",
            fixedHeight = dialogHeight,
            maxWidthDp = 392,
            scrollableFixedBody = false,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark), alignLeft = true) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("RESIZE CURRENT", ThemeManager.accentBlue(dark)) { d ->
                    val frames = resolveActiveFrames()
                    if (frames.size == 1) {
                        val f = frames.first()
                        d.dismiss()
                        onResizeCurrentArtboard(f)
                    }
                },
                ThemeManager.PopupFooterAction("ADD FRAME", ThemeManager.accentPrimary(dark)) { d ->
                    val frames = resolveActiveFrames()
                    if (frames.isNotEmpty()) {
                        d.dismiss()
                        onAddFrames(frames)
                    }
                }
            )
        ) { body, _ ->
            body.addView(catScroll)
            body.addView(listScroll)
        }

        // Capture footer buttons to toggle Resize availability dynamically
        val footer = scaffold.footerRow
        for (i in 0 until footer.childCount) {
            val child = footer.getChildAt(i)
            if (child is TextView) {
                if (child.text == "RESIZE CURRENT") btnResizeRef = child
                if (child.text == "ADD FRAME") btnAddRef = child
            }
        }

        rebuildPresetList()
        scaffold.dialog.show()
    }
}
