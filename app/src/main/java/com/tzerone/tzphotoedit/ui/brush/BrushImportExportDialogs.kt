package com.tzerone.tzphotoedit.ui

import com.tzerone.tzphotoedit.ui.BrushPickerController.ExportFormat
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import com.tzerone.tzphotoedit.model.BrushPackRepository
import kotlin.math.min
import kotlin.math.roundToInt

internal fun BrushPickerController.renderAlphaTipThumbnailImpl(
    tip: BrushPackCodec.ImportedBrushTip,
    widthPx: Int,
    heightPx: Int,
    tintColor: Int
): Bitmap {
    val bmp = Bitmap.createBitmap(widthPx.coerceAtLeast(12), heightPx.coerceAtLeast(12), Bitmap.Config.ARGB_8888)
    val tw = tip.width.coerceAtLeast(1)
    val th = tip.height.coerceAtLeast(1)
    val px = IntArray(tw * th)
    val rgb = tintColor and 0x00FFFFFF
    for (i in px.indices) {
        val a = if (i < tip.alphaBytes.size) (tip.alphaBytes[i].toInt() and 0xFF) else 0
        px[i] = (a shl 24) or rgb
    }
    val raw = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
    raw.setPixels(px, 0, tw, 0, 0, tw, th)
    val scale = min((widthPx - 4f) / tw, (heightPx - 4f) / th).coerceAtLeast(0.05f)
    val dw = (tw * scale).roundToInt().coerceAtLeast(2)
    val dh = (th * scale).roundToInt().coerceAtLeast(2)
    val scaled = Bitmap.createScaledBitmap(raw, dw, dh, true)
    val canvas = Canvas(bmp)
    canvas.drawBitmap(scaled, (widthPx - dw) * 0.5f, (heightPx - dh) * 0.5f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    if (scaled !== raw && !scaled.isRecycled) scaled.recycle()
    if (!raw.isRecycled) raw.recycle()
    return bmp
}

internal fun BrushPickerController.showImportPreviewDialogImpl(
    context: Context,
    parsed: List<BrushPackCodec.ImportedBrushTip>,
    warnings: List<String>,
    previewColor: Int,
    fixedDialogHeight: Int = ThemeManager.standardPopupDialogHeight(context),
    onConfirmImport: (List<BrushPackCodec.ImportedBrushTip>, BrushPackRepository.DuplicateStrategy) -> Unit
) {
    if (!isContextAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val accent = ThemeManager.accentPrimary(dark)
    val slateText = ThemeManager.textPrimary(dark)
    val mutedText = ThemeManager.textSecondary(dark)
    val surfaceBg = ThemeManager.panelSecondaryBg(dark)
    val borderStroke = ThemeManager.borderColor(dark)

    val checked = BooleanArray(parsed.size) { true }
    val hasConflict = parsed.map { BrushPackRepository.hasDuplicateName(context, it.name) }
    val anyConflict = hasConflict.any { it }
    var dupStrategy = BrushPackRepository.DuplicateStrategy.KEEP_BOTH

    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    if (warnings.isNotEmpty()) {
        body.addView(TextView(context).apply {
            text = "Notes: ${warnings.take(2).joinToString(" • ")}"
            textSize = 11f
            setTextColor(mutedText)
            setPadding(dp(context, 4), 0, dp(context, 4), dp(context, 6))
        })
    }

    if (anyConflict) {
        body.addView(TextView(context).apply {
            text = "Duplicate Brush Names"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            setPadding(dp(context, 2), dp(context, 2), 0, dp(context, 4))
        })
        val pillRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 8)
            }
        }
        val strategyViews = ArrayList<Pair<BrushPackRepository.DuplicateStrategy, TextView>>()
        fun refreshStrategyPills() {
            for ((st, tv) in strategyViews) {
                val active = st == dupStrategy
                tv.background = ThemeManager.pillDrawable(context, dark, active)
                tv.setTextColor(ThemeManager.pillTextColor(dark, active))
            }
        }
        val options = listOf(
            BrushPackRepository.DuplicateStrategy.KEEP_BOTH to "Keep Both",
            BrushPackRepository.DuplicateStrategy.REPLACE to "Replace",
            BrushPackRepository.DuplicateStrategy.SKIP to "Skip"
        )
        for ((st, label) in options) {
            val tv = TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(context, 4)
                }
                setOnClickListener {
                    dupStrategy = st
                    refreshStrategyPills()
                }
            }
            strategyViews.add(st to tv)
            pillRow.addView(tv)
        }
        refreshStrategyPills()
        body.addView(pillRow)
    }

    val selectAllBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 6))
    }
    val countLabel = TextView(context).apply {
        text = "${parsed.size} of ${parsed.size} selected"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val selectAllBtn = TextView(context).apply {
        text = "Toggle All"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
    }
    selectAllBar.addView(countLabel)
    selectAllBar.addView(selectAllBtn)
    body.addView(selectAllBar)

    val checkBoxes = ArrayList<CheckBox>(parsed.size)
    fun updateSelectedCounter() {
        val n = checked.count { it }
        countLabel.text = "$n of ${parsed.size} selected"
    }

    selectAllBtn.setOnClickListener {
        val allOn = checked.all { it }
        for (i in checked.indices) {
            checked[i] = !allOn
            checkBoxes[i].isChecked = !allOn
        }
        updateSelectedCounter()
    }

    val thumbW = dp(context, 52)
    val thumbH = dp(context, 38)
    for (i in parsed.indices) {
        val tip = parsed[i]
        val conflict = hasConflict[i]
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
            background = GradientDrawable().apply {
                setColor(surfaceBg)
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, 1), borderStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 5)
            }
        }
        val thumb = renderAlphaTipThumbnail(tip, thumbW, thumbH, previewColor)
        row.addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(thumbW, thumbH).apply {
                marginEnd = dp(context, 10)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(thumb)
        })
        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(context).apply {
            text = tip.name
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        })
        infoCol.addView(TextView(context).apply {
            val fmt = tip.sourceFormat.uppercase()
            text = if (conflict) "$fmt • ${tip.width}×${tip.height} • Duplicate name" else "$fmt • ${tip.width}×${tip.height}"
            textSize = 10.5f
            setTextColor(mutedText)
        })
        row.addView(infoCol)

        val cb = CheckBox(context).apply {
            isChecked = true
            setOnCheckedChangeListener { _, isChecked ->
                checked[i] = isChecked
                updateSelectedCounter()
            }
        }
        checkBoxes.add(cb)
        row.addView(cb)
        row.setOnClickListener { cb.toggle() }
        body.addView(row)
    }

    ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Import Brush Preview",
        subtitle = "Choose tips to add to your palette",
        isNested = true,
        fixedHeight = fixedDialogHeight,
        scrollableBody = true,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", mutedText) { d -> d.dismiss() },
            ThemeManager.PopupFooterAction("IMPORT", accent) { d ->
                val chosen = parsed.filterIndexed { idx, _ -> checked[idx] }
                if (chosen.isEmpty()) {
                    Toast.makeText(context, "Select at least 1 brush", Toast.LENGTH_SHORT).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                onConfirmImport(chosen, dupStrategy)
            }
        )
    ) { b, _ ->
        b.addView(body)
    }.dialog.show()
}

internal fun BrushPickerController.showExportChooserDialogImpl(
    context: Context,
    explicitSelection: List<BrushEngine.BrushPreset>?,
    customPresets: List<BrushEngine.BrushPreset>,
    allPresets: List<BrushEngine.BrushPreset>,
    fixedDialogHeight: Int = ThemeManager.standardPopupDialogHeight(context),
    onProceed: (targets: List<BrushEngine.BrushPreset>, format: ExportFormat, share: Boolean) -> Unit
) {
    if (!isContextAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val accent = ThemeManager.accentPrimary(dark)
    val slateText = ThemeManager.textPrimary(dark)
    val mutedText = ThemeManager.textSecondary(dark)
    val surfaceBg = ThemeManager.panelSecondaryBg(dark)
    val borderStroke = ThemeManager.borderColor(dark)

    var exportAll = explicitSelection == null && customPresets.isEmpty()
    var chosenFormat = ExportFormat.BRUSHPACK

    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    fun resolveTargets(): List<BrushEngine.BrushPreset> = when {
        explicitSelection != null -> explicitSelection
        exportAll -> allPresets
        else -> customPresets
    }

    body.addView(TextView(context).apply {
        text = "Brushes to Export"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(mutedText)
        setPadding(0, 0, 0, dp(context, 4))
    })

    if (explicitSelection != null) {
        body.addView(TextView(context).apply {
            text = "${explicitSelection.size} selected brush(es)"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            background = GradientDrawable().apply {
                setColor(surfaceBg)
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, 1), borderStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 10)
            }
        })
    } else {
        val scopeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 10)
            }
        }
        val customPill = TextView(context).apply {
            text = "My Brushes (${customPresets.size})"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }
        val allPill = TextView(context).apply {
            text = "All Brushes (${allPresets.size})"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun refreshScope() {
            val canCustom = customPresets.isNotEmpty()
            customPill.alpha = if (canCustom) 1f else 0.45f
            customPill.isEnabled = canCustom
            customPill.background = ThemeManager.pillDrawable(context, dark, !exportAll && canCustom)
            customPill.setTextColor(ThemeManager.pillTextColor(dark, !exportAll && canCustom))
            allPill.background = ThemeManager.pillDrawable(context, dark, exportAll)
            allPill.setTextColor(ThemeManager.pillTextColor(dark, exportAll))
        }
        customPill.setOnClickListener {
            exportAll = false
            refreshScope()
        }
        allPill.setOnClickListener {
            exportAll = true
            refreshScope()
        }
        refreshScope()
        scopeRow.addView(customPill)
        scopeRow.addView(allPill)
        body.addView(scopeRow)
    }

    body.addView(TextView(context).apply {
        text = "Export Format"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(mutedText)
        setPadding(0, 0, 0, dp(context, 4))
    })

    val formatCards = ArrayList<Triple<ExportFormat, LinearLayout, TextView>>()
    fun refreshFormatCards() {
        for ((fmt, card, titleTv) in formatCards) {
            val active = fmt == chosenFormat
            card.background = GradientDrawable().apply {
                setColor(if (active) ThemeManager.accentSoftBg(dark) else surfaceBg)
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, if (active) 2 else 1), if (active) accent else borderStroke)
            }
            titleTv.setTextColor(if (active) accent else slateText)
        }
    }
    for (fmt in ExportFormat.entries) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(context, 6)
            }
        }
        val titleTv = TextView(context).apply {
            text = fmt.label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        card.addView(titleTv)
        card.addView(TextView(context).apply {
            text = fmt.desc
            textSize = 11f
            setTextColor(mutedText)
        })
        card.setOnClickListener {
            chosenFormat = fmt
            refreshFormatCards()
        }
        formatCards.add(Triple(fmt, card, titleTv))
        body.addView(card)
    }
    refreshFormatCards()

    ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Brushes",
        isNested = true,
        fixedHeight = fixedDialogHeight,
        scrollableBody = true,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", mutedText, alignLeft = true) { d -> d.dismiss() },
            ThemeManager.PopupFooterAction("SHARE", slateText) { d ->
                d.dismiss()
                onProceed(resolveTargets(), chosenFormat, true)
            },
            ThemeManager.PopupFooterAction("SAVE", accent) { d ->
                d.dismiss()
                onProceed(resolveTargets(), chosenFormat, false)
            }
        )
    ) { b, _ ->
        b.addView(body)
    }.dialog.show()
}
