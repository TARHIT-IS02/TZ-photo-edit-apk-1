package com.tzerone.tzphotoedit.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.AdvanceImageResampler
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ShapeToImageExporter
import com.tzerone.tzphotoedit.model.AdvanceSizeSettings
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object AdvanceDialogs {

    internal fun accentColor(ctx: Context): Int = ThemeManager.accentPrimary(ThemeManager.isDark(ctx))
    internal fun accentBlueColor(ctx: Context): Int = ThemeManager.accentBlue(ThemeManager.isDark(ctx))
    internal fun slateTextColor(ctx: Context): Int = ThemeManager.textPrimary(ThemeManager.isDark(ctx))
    internal fun mutedTextColor(ctx: Context): Int = ThemeManager.textSecondary(ThemeManager.isDark(ctx))
    internal fun surfaceBgColor(ctx: Context): Int = ThemeManager.panelSecondaryBg(ThemeManager.isDark(ctx))
    internal fun borderStrokeColor(ctx: Context): Int = ThemeManager.borderColor(ThemeManager.isDark(ctx))

    internal fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).roundToInt()

    internal fun styleBoxInput(ctx: Context): GradientDrawable =
        ThemeManager.inputDrawable(ctx, ThemeManager.isDark(ctx), 7)

    internal fun applyTealSwitch(sw: SwitchMaterial) {
        ThemeManager.applySwitchTheme(sw, ThemeManager.isDark(sw.context))
    }

    // =========================================================================
    // 1. ADVANCE IMAGE SIZE DIALOG (matching reference HTML #tabImgSize)
    // =========================================================================

    fun showAdvanceImageSizeDialog(
        context: Context,
        project: ProjectState,
        applyCanvasResize: Boolean = true,
        initialSettings: AdvanceSizeSettings? = null,
        fixedHeight: Int? = null,
        onApplied: (ProjectState) -> Unit
    ) {
        val origW = project.width.coerceAtLeast(1)
        val origH = project.height.coerceAtLeast(1)
        val origDpi = project.dpi.coerceIn(1f, 99999f)
        val seedAdv = initialSettings ?: project.advanceSize

        var pw = (initialSettings?.width ?: origW).coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM).toFloat()
        var ph = (initialSettings?.height ?: origH).coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM).toFloat()
        var res = (initialSettings?.dpi ?: origDpi).coerceIn(1f, 99999f)
        var anchorPw = pw
        var anchorPh = ph
        var anchorRes = res
        var link = true
        var resample = seedAdv?.resample ?: true
        var unit = AdvanceImageResampler.SizeUnit.PX
        var resUnit = AdvanceImageResampler.ResUnit.PPI
        var method = seedAdv?.let { adv ->
            AdvanceImageResampler.ResampleMethod.entries.find { it.code == adv.methodCode }
        } ?: AdvanceImageResampler.ResampleMethod.AUTO
        var reduceNoise = (seedAdv?.reduceNoisePct ?: 0).coerceIn(0, 100)
        var fitKey = seedAdv?.fitKey ?: "orig"
        var syncing = false

        fun syncAnchorToCurrent() {
            anchorPw = pw
            anchorPh = ph
            anchorRes = res
        }

        val dark = ThemeManager.isDark(context)
        val accentBlue = accentBlueColor(context)
        val slateText = slateTextColor(context)
        val mutedText = mutedTextColor(context)
        val borderStroke = borderStrokeColor(context)
        val cardBgCol = ThemeManager.cardBg(dark)
        val bracketColW = dp(context, 36)
        val innerLabelW = dp(context, 72)
        val labelColW = bracketColW + innerLabelW
        val unitColW = dp(context, 102)
        val fieldH = dp(context, 42)

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 2), 0, dp(context, 2))
        }

        fun makeRightLabel(textStr: String, widthPx: Int = labelColW, singleLine: Boolean = true): TextView {
            return TextView(context).apply {
                text = textStr
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(mutedText)
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                maxLines = if (singleLine) 1 else 2
                setPadding(0, 0, dp(context, 6), 0)
                layoutParams = LinearLayout.LayoutParams(widthPx, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
        }

        fun makeNumberEdit(): EditText = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            textSize = 13.5f
            setTextColor(slateText)
            setHintTextColor(mutedText)
            background = styleBoxInput(context)
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
            isSingleLine = true
            maxLines = 1
            minHeight = fieldH
            minimumHeight = fieldH
            imeOptions = EditorInfo.IME_ACTION_DONE
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }

        lateinit var updateUiRef: (Boolean) -> Unit

        // Row 1: Image Size: [1.63M (was ...)]      [Reset Gear]
        val rowImgSize = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }
        val tvMbInfo = TextView(context).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnReset = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32))
            background = ThemeManager.circleButtonDrawable(context, dark)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(slateText)
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Reset Image Size"
            ThemeManager.styleOutlineCircleView(this)
        }
        rowImgSize.addView(makeRightLabel("Image Size:"))
        rowImgSize.addView(tvMbInfo)
        rowImgSize.addView(btnReset)
        content.addView(rowImgSize)

        // Row 2: Dimensions: [1280 × 1280 px]
        val rowDimInfo = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }
        val tvDimInfo = TextView(context).apply {
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        rowDimInfo.addView(makeRightLabel("Dimensions:"))
        rowDimInfo.addView(tvDimInfo)
        content.addView(rowDimInfo)

        // Row 3: Fit To: [Dropdown]
        val fitRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }
        val fitDropdown = CompactDropdown.create(
            context = context,
            items = AdvanceImageResampler.FIT_PRESETS.map { CompactDropdown.Item(it.key, it.label, it.label) },
            initialId = fitKey,
            triggerTextSizeSp = 13.5f
        ) { item ->
            if (syncing) return@create
            val preset = AdvanceImageResampler.FIT_PRESETS.firstOrNull { it.key == item.id } ?: return@create
            fitKey = preset.key
            when {
                preset.key == "orig" -> {
                    pw = origW.toFloat()
                    ph = origH.toFloat()
                    res = origDpi
                }
                preset.w != null && preset.h != null -> {
                    if (!resample) resample = true
                    pw = preset.w.toFloat()
                    ph = preset.h.toFloat()
                }
            }
            syncAnchorToCurrent()
            updateUiRef(true)
        }
        fitDropdown.trigger.minimumHeight = fieldH
        fitDropdown.trigger.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        fitRow.addView(makeRightLabel("Fit To:"))
        fitRow.addView(fitDropdown.trigger)
        content.addView(fitRow)

        // Grouped .grp block: Left U-Bracket + Circular Link Toggle spanning Width & Height, plus Resolution aligned below
        val grpSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }

        val whRowWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 10) }
        }

        val bracketCol = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(bracketColW, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        val bracketLineView = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
                strokeWidth = 1.6f * resources.displayMetrics.density
            }
            private val armPath = Path()
            override fun onDraw(canvas: Canvas) {
                val h = height.toFloat()
                val w = width.toFloat()
                if (h <= 4f || w <= 4f) return
                p.color = mutedText
                p.alpha = 185
                val leftX = w * 0.5f
                val topY = (h * 0.23f).coerceAtLeast(dp(context, 10).toFloat())
                val botY = (h * 0.77f).coerceAtLeast(topY + 8f)
                val rightX = w - dp(context, 2).toFloat()
                val rad = dp(context, 6).toFloat().coerceAtMost((rightX - leftX) * 0.5f)
                val cy = h * 0.5f
                val gapHalf = dp(context, 16).toFloat()

                armPath.reset()
                armPath.moveTo(rightX, topY)
                armPath.lineTo(leftX + rad, topY)
                armPath.quadTo(leftX, topY, leftX, topY + rad)
                armPath.lineTo(leftX, (cy - gapHalf).coerceAtLeast(topY + rad))
                canvas.drawPath(armPath, p)

                armPath.reset()
                armPath.moveTo(leftX, (cy + gapHalf).coerceAtMost(botY - rad))
                armPath.lineTo(leftX, botY - rad)
                armPath.quadTo(leftX, botY, leftX + rad, botY)
                armPath.lineTo(rightX, botY)
                canvas.drawPath(armPath, p)
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val btnLink = ImageButton(context).apply {
            val sz = dp(context, 28)
            layoutParams = android.widget.FrameLayout.LayoutParams(sz, sz, Gravity.CENTER)
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Constrain proportions"
            ThemeManager.styleOutlineCircleView(this)
        }
        fun syncLinkButtonUi() {
            btnLink.setImageResource(if (link) R.drawable.ic_link else R.drawable.ic_link_off)
            btnLink.setColorFilter(if (link) accentBlue else mutedText)
            btnLink.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(cardBgCol)
                setStroke(dp(context, 1), if (link) accentBlue else borderStroke)
            }
        }
        syncLinkButtonUi()
        bracketCol.addView(bracketLineView)
        bracketCol.addView(btnLink)

        val whFieldsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val etW = makeNumberEdit()
        val etH = makeNumberEdit()

        val allUnits = AdvanceImageResampler.SizeUnit.entries
        fun sizeUnitDisplayLabel(u: AdvanceImageResampler.SizeUnit): String = when (u) {
            AdvanceImageResampler.SizeUnit.CM -> "cm"
            AdvanceImageResampler.SizeUnit.MM -> "mm"
            else -> u.label
        }
        fun buildUnitItems(canResample: Boolean) = allUnits.map { u ->
            val en = canResample || (u != AdvanceImageResampler.SizeUnit.PX && u != AdvanceImageResampler.SizeUnit.PCT)
            CompactDropdown.Item(u.name, u.label, sizeUnitDisplayLabel(u), enabled = en)
        }

        val ddUnitW = CompactDropdown.create(
            context = context,
            items = buildUnitItems(resample),
            initialId = unit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            val picked = allUnits.firstOrNull { it.name == item.id } ?: return@create
            if (!resample && (picked == AdvanceImageResampler.SizeUnit.PX || picked == AdvanceImageResampler.SizeUnit.PCT)) {
                updateUiRef(true)
                return@create
            }
            unit = picked
            updateUiRef(true)
        }
        val ddUnitH = CompactDropdown.create(
            context = context,
            items = buildUnitItems(resample),
            initialId = unit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            val picked = allUnits.firstOrNull { it.name == item.id } ?: return@create
            if (!resample && (picked == AdvanceImageResampler.SizeUnit.PX || picked == AdvanceImageResampler.SizeUnit.PCT)) {
                updateUiRef(true)
                return@create
            }
            unit = picked
            updateUiRef(true)
        }

        fun makeGrpFieldRow(label: String, edit: EditText, unitTrigger: LinearLayout, bottomGapDp: Int): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(context, bottomGapDp) }
                addView(makeRightLabel(label, innerLabelW))
                edit.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(context, 6)
                }
                addView(edit)
                unitTrigger.minimumHeight = fieldH
                unitTrigger.layoutParams = LinearLayout.LayoutParams(unitColW, LinearLayout.LayoutParams.WRAP_CONTENT)
                addView(unitTrigger)
            }
        }

        whFieldsCol.addView(makeGrpFieldRow("Width:", etW, ddUnitW.trigger, 10))
        whFieldsCol.addView(makeGrpFieldRow("Height:", etH, ddUnitH.trigger, 0))
        whRowWrap.addView(bracketCol)
        whRowWrap.addView(whFieldsCol)
        grpSection.addView(whRowWrap)

        // Resolution Row aligned in column 2 directly below Height:
        val resRowWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        resRowWrap.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(bracketColW, dp(context, 1))
        })
        val etRes = makeNumberEdit()
        val resUnits = AdvanceImageResampler.ResUnit.entries
        val ddResUnit = CompactDropdown.create(
            context = context,
            items = resUnits.map {
                val shortDisp = if (it == AdvanceImageResampler.ResUnit.PPI) "Pixels/in" else "Pixels/cm"
                CompactDropdown.Item(it.name, it.label, shortDisp)
            },
            initialId = resUnit.name,
            align = CompactDropdown.PopupAlign.END,
            triggerTextSizeSp = 12.5f
        ) { item ->
            if (syncing) return@create
            resUnit = resUnits.firstOrNull { it.name == item.id } ?: return@create
            updateUiRef(true)
        }
        val resFieldsInner = makeGrpFieldRow("Resolution:", etRes, ddResUnit.trigger, 0).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        resRowWrap.addView(resFieldsInner)
        grpSection.addView(resRowWrap)
        content.addView(grpSection)

        // Row: [x] Resample: | Method Dropdown
        val resampRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }
        val resampLabelWrap = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(context, 6), 0)
            layoutParams = LinearLayout.LayoutParams(labelColW, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        val cbResample = CheckBox(context).apply {
            isChecked = resample
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            scaleX = 0.88f
            scaleY = 0.88f
            buttonTintList = ColorStateList.valueOf(accentBlue)
            setPadding(0, 0, 0, 0)
        }
        val tvResampleLbl = TextView(context).apply {
            text = "Resample:"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            setTextColor(mutedText)
            setOnClickListener { cbResample.performClick() }
        }
        resampLabelWrap.addView(cbResample)
        resampLabelWrap.addView(tvResampleLbl)

        val methods = AdvanceImageResampler.ResampleMethod.entries
        val ddMethod = CompactDropdown.create(
            context = context,
            items = methods.map { CompactDropdown.Item(it.name, it.label, it.label) },
            initialId = method.name,
            triggerTextSizeSp = 13.5f
        ) { item ->
            if (syncing) return@create
            method = methods.firstOrNull { it.name == item.id } ?: return@create
            updateUiRef(false)
        }
        ddMethod.trigger.minimumHeight = fieldH
        ddMethod.trigger.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        resampRow.addView(resampLabelWrap)
        resampRow.addView(ddMethod.trigger)
        content.addView(resampRow)

        // Row: Reduce Noise: [SeekBar] [50] [%]
        val noiseRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 6) }
        }
        noiseRow.addView(makeRightLabel("Reduce\nNoise:", singleLine = false))

        val btnNoiseMinus = TextView(context).apply {
            text = "−"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginEnd = dp(context, 4)
            }
        }
        val sbNoise = SeekBar(context).apply {
            max = 100
            progress = 0
            ThemeManager.applySeekBarTheme(this, dark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 2)
                marginEnd = dp(context, 2)
            }
        }
        val btnNoisePlus = TextView(context).apply {
            text = "+"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginStart = dp(context, 4)
                marginEnd = dp(context, 6)
            }
        }
        val etNoise = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13.5f
            setTextColor(slateText)
            background = styleBoxInput(context)
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            minHeight = fieldH
            minimumHeight = fieldH
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText("0")
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(dp(context, 52), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(context, 4)
            }
        }
        btnNoiseMinus.setOnClickListener {
            val next = (sbNoise.progress - 1).coerceIn(0, 100)
            sbNoise.progress = next
            etNoise.setText(next.toString())
        }
        btnNoisePlus.setOnClickListener {
            val next = (sbNoise.progress + 1).coerceIn(0, 100)
            sbNoise.progress = next
            etNoise.setText(next.toString())
        }
        val tvNoisePct = TextView(context).apply {
            text = "%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mutedText)
        }
        noiseRow.addView(btnNoiseMinus)
        noiseRow.addView(sbNoise)
        noiseRow.addView(btnNoisePlus)
        noiseRow.addView(etNoise)
        noiseRow.addView(tvNoisePct)
        content.addView(noiseRow)

        fun updateUiFromState(updateInputs: Boolean = true) {
            syncing = true
            val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
            val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
            tvMbInfo.text = if (rw != origW || rh != origH) {
                "$curMb (was $origMb)"
            } else {
                curMb
            }
            tvDimInfo.text = "$rw × $rh px"

            if (!resample && (unit == AdvanceImageResampler.SizeUnit.PX || unit == AdvanceImageResampler.SizeUnit.PCT)) {
                unit = AdvanceImageResampler.SizeUnit.IN
            }
            val uItems = buildUnitItems(resample)
            ddUnitW.setItems(uItems, unit.name)
            ddUnitH.setItems(uItems, unit.name)

            if (updateInputs) {
                val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                if (etW.text.toString() != wDisp) etW.setText(wDisp)
                if (etH.text.toString() != hDisp) etH.setText(hDisp)

                val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                val resDisp = String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.')
                if (etRes.text.toString() != resDisp) etRes.setText(resDisp)
            }

            fitDropdown.selectById(fitKey, notify = false)
            cbResample.isChecked = resample
            ddMethod.isEnabled = resample
            ddMethod.selectById(method.name, notify = false)
            ddResUnit.selectById(resUnit.name, notify = false)

            val noiseOn = resample
            sbNoise.isEnabled = noiseOn
            etNoise.isEnabled = noiseOn
            noiseRow.alpha = if (noiseOn) 1f else 0.45f
            if (sbNoise.progress != reduceNoise) sbNoise.progress = reduceNoise
            val noiseStr = reduceNoise.toString()
            if (etNoise.text.toString() != noiseStr) etNoise.setText(noiseStr)
            syncing = false
        }
        updateUiRef = ::updateUiFromState

        btnLink.setOnClickListener {
            link = !link
            syncLinkButtonUi()
        }

        btnReset.setOnClickListener {
            pw = origW.toFloat()
            ph = origH.toFloat()
            res = origDpi
            syncAnchorToCurrent()
            fitKey = "orig"
            resample = true
            method = AdvanceImageResampler.ResampleMethod.AUTO
            reduceNoise = 0
            updateUiFromState(true)
        }

        etW.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                if (!resample) {
                    res = (pw / AdvanceImageResampler.toInches(v, unit).coerceAtLeast(1e-4f)).coerceIn(1f, 99999f)
                    syncAnchorToCurrent()
                    syncing = true
                    val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                    etH.setText(hDisp)
                    val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                    etRes.setText(String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.'))
                    syncing = false
                    return
                }
                val aspect = (anchorPw / anchorPh.coerceAtLeast(1f)).takeIf { it > 0.01f }
                    ?: (origW.toFloat() / origH.toFloat())
                val rawEdited = AdvanceImageResampler.fromUnit(v, unit, origW, res)
                val (newW, newH) = AdvanceImageResampler.computeAspectLockedResize(
                    editedPx = rawEdited,
                    editIsWidth = true,
                    link = link,
                    aspect = aspect,
                    fallbackOtherPx = ph
                )
                pw = newW
                ph = newH
                syncAnchorToCurrent()
                fitKey = "custom"
                syncing = true
                val hDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit)
                etH.setText(hDisp)
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById("custom", notify = false)
                syncing = false
            }
        })

        etH.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                if (!resample) {
                    res = (ph / AdvanceImageResampler.toInches(v, unit).coerceAtLeast(1e-4f)).coerceIn(1f, 99999f)
                    syncAnchorToCurrent()
                    syncing = true
                    val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                    etW.setText(wDisp)
                    val resDispVal = if (resUnit == AdvanceImageResampler.ResUnit.PPI) res else res / 2.54f
                    etRes.setText(String.format(Locale.US, "%.2f", resDispVal).trimEnd('0').trimEnd('.'))
                    syncing = false
                    return
                }
                val aspect = (anchorPw / anchorPh.coerceAtLeast(1f)).takeIf { it > 0.01f }
                    ?: (origW.toFloat() / origH.toFloat())
                val rawEdited = AdvanceImageResampler.fromUnit(v, unit, origH, res)
                val (newW, newH) = AdvanceImageResampler.computeAspectLockedResize(
                    editedPx = rawEdited,
                    editIsWidth = false,
                    link = link,
                    aspect = aspect,
                    fallbackOtherPx = pw
                )
                pw = newW
                ph = newH
                syncAnchorToCurrent()
                fitKey = "custom"
                syncing = true
                val wDisp = AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit)
                etW.setText(wDisp)
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById("custom", notify = false)
                syncing = false
            }
        })

        etRes.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val v = s?.toString()?.toFloatOrNull() ?: return
                if (v <= 0f) return
                val newRes = (if (resUnit == AdvanceImageResampler.ResUnit.PPI) v else v * 2.54f).coerceIn(1f, 99999f)
                var resScaledClamped = false
                if (resample) {
                    val resScaled = AdvanceImageResampler.computeResolutionChange(
                        anchorW = anchorPw,
                        anchorH = anchorPh,
                        anchorDpi = anchorRes,
                        newDpi = newRes,
                        resample = true
                    )
                    pw = resScaled.widthPx
                    ph = resScaled.heightPx
                    resScaledClamped = resScaled.clamped
                    fitKey = if (
                        pw.roundToInt() == origW &&
                        ph.roundToInt() == origH &&
                        kotlin.math.abs(newRes - origDpi) < 0.01f
                    ) "orig" else "custom"
                }
                res = newRes
                syncing = true
                if (!resample || resScaledClamped || unit == AdvanceImageResampler.SizeUnit.PX || unit == AdvanceImageResampler.SizeUnit.PCT) {
                    etW.setText(AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(pw, unit, origW, res), unit))
                    etH.setText(AdvanceImageResampler.formatValue(AdvanceImageResampler.toUnit(ph, unit, origH, res), unit))
                }
                val rw = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val rh = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
                val curMb = AdvanceImageResampler.formatMegabytes(rw, rh)
                val origMb = AdvanceImageResampler.formatMegabytes(origW, origH)
                tvMbInfo.text = if (rw != origW || rh != origH) "$curMb (was $origMb)" else curMb
                tvDimInfo.text = "$rw × $rh px"
                fitDropdown.selectById(fitKey, notify = false)
                syncing = false
            }
        })

        cbResample.setOnCheckedChangeListener { _, checked ->
            if (syncing) return@setOnCheckedChangeListener
            resample = checked
            if (!checked) {
                pw = origW.toFloat()
                ph = origH.toFloat()
            }
            syncAnchorToCurrent()
            updateUiFromState(true)
        }

        sbNoise.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || syncing) return
                syncing = true
                reduceNoise = progress
                etNoise.setText(progress.toString())
                syncing = false
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(false)
            }
        })

        etNoise.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val raw = s?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) {
                    syncing = true
                    reduceNoise = 0
                    sbNoise.progress = 0
                    syncing = false
                    return
                }
                val parsed = raw.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(0, 100)
                syncing = true
                reduceNoise = clamped
                sbNoise.progress = clamped
                if (parsed != clamped) {
                    etNoise.setText(clamped.toString())
                    etNoise.setSelection(etNoise.text.length)
                }
                syncing = false
            }
        })

        updateUiFromState(true)

        val mainHandler = Handler(Looper.getMainLooper())

        fun applyAndClose(d: Dialog) {
            val targetW = pw.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val targetH = ph.roundToInt().coerceIn(AdvanceImageResampler.MIN_DIM, AdvanceImageResampler.MAX_DIM)
            val savedAdv = AdvanceSizeSettings(
                width = targetW,
                height = targetH,
                dpi = res,
                resample = resample,
                methodCode = method.code,
                reduceNoisePct = reduceNoise,
                fitKey = fitKey
            )
            if (!applyCanvasResize) {
                d.dismiss()
                onApplied(project.copy(advanceSize = savedAdv))
                return
            }
            if (!resample || (targetW == origW && targetH == origH && reduceNoise <= 0)) {
                d.dismiss()
                val updated = AdvanceImageResampler.applyAdvanceResize(context, project, targetW, targetH, res, resample, method, reduceNoise)
                onApplied(updated.copy(advanceSize = savedAdv))
            } else {
                d.dismiss()
                val msg = if (targetW == origW && targetH == origH) {
                    "Applying noise reduction..."
                } else {
                    "Resampling to ${targetW}×${targetH}..."
                }
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                val appCtx = context.applicationContext
                RenderCacheManager.renderExecutor.execute {
                    try {
                        val updated = AdvanceImageResampler.applyAdvanceResize(
                            appCtx,
                            project,
                            targetW,
                            targetH,
                            res,
                            resample,
                            method,
                            reduceNoise
                        )
                        mainHandler.post {
                            val act = context as? android.app.Activity
                            if (act != null && (act.isDestroyed || act.isFinishing)) return@post
                            onApplied(updated.copy(advanceSize = savedAdv))
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Advanced Image Size",
            isNested = !applyCanvasResize,
            fixedHeight = fixedHeight,
            scrollableBody = true,
            maxHeightFrac = 0.88f,
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    applyAndClose(d)
                }
            )
        ) { body, _ ->
            body.addView(content)
        }
        scaffold.dialog.show()
    }

    // =========================================================================
    // 2. GRID & MAGNETIC SNAP SETTINGS DIALOG (HTML #tabGrid)
    // =========================================================================

    fun showGridSnapSettingsDialog(
        context: Context,
        initialGrid: GridState,
        project: ProjectState,
        selectedGuideIsHorizontal: Boolean = true,
        selectedGuideIndex: Int = -1,
        initialAdvancedGrid: Boolean = false,
        onAdvancedGridChange: ((Boolean) -> Unit)? = null,
        onLiveChange: (GridState) -> Unit,
        onConfirm: (GridState) -> Unit
    ) = showGridSnapSettingsDialogImpl(
        context, initialGrid, project, selectedGuideIsHorizontal, selectedGuideIndex,
        initialAdvancedGrid, onAdvancedGridChange, onLiveChange, onConfirm
    )
    fun showBrushPickerDialog(
        context: Context,
        currentPresetId: String,
        brushColor: Int,
        onSelect: (BrushEngine.BrushPreset) -> Unit
    ) {
        BrushPickerController.show(context, currentPresetId, brushColor, onSelect)
    }

    // =========================================================================
    // 4. SHAPE CREATOR DIALOG (11 HTML shapes -> PNG ImageLayer, ZERO color controls)
    // =========================================================================

    fun showShapeCreatorDialog(
        context: Context,
        @Suppress("UNUSED_PARAMETER") project: ProjectState,
        onAddShapeImage: (ShapeToImageExporter.HtmlShapeKind, Int, Int, Boolean) -> Unit
    ) = showShapeCreatorDialogImpl(context, project, onAddShapeImage)
    data class ShapePickerChoice(
        val id: String,
        val label: String,
        val shapeLabel: BoundedShapeLabel,
        val heightRatioToWidth: Float,
        val defaultCornerRadius: Int = 0,
        val isSquareVariant: Boolean = false
    )
    fun resolveActiveChoiceId(
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadius: Int
    ): String = resolveActiveChoiceIdImpl(shapeLabel, width, height, cornerRadius)
    fun drawVectorShapeIcon(
        canvas: Canvas,
        availW: Float,
        availH: Float,
        choiceId: String?,
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadiusPct: Int,
        fillColor: Int
    ) = drawVectorShapeIconImpl(canvas, availW, availH, choiceId, shapeLabel, width, height, cornerRadiusPct, fillColor)
    fun showShapePickerDialog(
        context: Context,
        currentLabel: BoundedShapeLabel,
        currentWidth: Float,
        currentHeight: Float,
        currentCornerRadius: Int,
        onSelect: (ShapePickerChoice) -> Unit
    ) = showShapePickerDialogImpl(context, currentLabel, currentWidth, currentHeight, currentCornerRadius, onSelect)
}
