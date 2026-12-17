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

internal fun AdvanceDialogs.showGridSnapSettingsDialogImpl(
        context: Context,
        initialGrid: GridState,
        project: ProjectState,
        selectedGuideIsHorizontal: Boolean = true,
        selectedGuideIndex: Int = -1,
        initialAdvancedGrid: Boolean = false,
        onAdvancedGridChange: ((Boolean) -> Unit)? = null,
    onLiveChange: (GridState) -> Unit,
    onConfirm: (GridState) -> Unit
) {
    var state = initialGrid
    var advGrid = initialAdvancedGrid
    var committed = false
    lateinit var scaffold: ThemeManager.UnifiedPopupScaffold

    var curGuideHoriz = selectedGuideIsHorizontal
    var curGuideIdx = selectedGuideIndex
    fun normalizeActiveGuide() {
        val (nh, ni) = GridGuideMath.normalizeActiveGuide(state, curGuideHoriz, curGuideIdx)
        curGuideHoriz = nh
        curGuideIdx = ni
    }
    normalizeActiveGuide()

    val dark = ThemeManager.isDark(context)
    val accentBlue = accentBlueColor(context)
    val slateText = slateTextColor(context)
    val mutedText = mutedTextColor(context)
    val borderStroke = borderStrokeColor(context)
    val dangerCol = ThemeManager.dangerColor(dark)

    val btnReset = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32))
        background = ThemeManager.circleButtonDrawable(context, dark)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(slateText)
        setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        ThemeManager.styleOutlineCircleView(this)
    }

    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    var syncingGridUi = false
    var syncAllControlsHook: (() -> Unit)? = null

    fun update(next: GridState, syncControls: Boolean = true) {
        state = next
        normalizeActiveGuide()
        onLiveChange(next)
        if (syncControls) syncAllControlsHook?.invoke()
    }

    fun makeSwitchRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit): SwitchMaterial {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 6))
        }
        row.addView(TextView(context).apply {
            text = label
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = SwitchMaterial(context).apply {
            isChecked = checked
            applyTealSwitch(this)
            setOnCheckedChangeListener { _, isCh ->
                if (!syncingGridUi) onToggle(isCh)
            }
        }
        row.addView(sw)
        content.addView(row)
        return sw
    }

    val swShowGrid = makeSwitchRow("Show Grid Overlay", state.enabled) { en -> update(state.copy(enabled = en), false) }
    val swShowGuides = makeSwitchRow("Show Guides", state.showGuides) { sg -> update(state.copy(showGuides = sg), false) }
    val swShowPixelGrid = makeSwitchRow("Show Pixel Grid Mesh", state.showPixelGrid) { pg -> update(state.copy(showPixelGrid = pg), false) }
    val swSnap = makeSwitchRow("Magnetic Snap", state.snap) { sn -> update(state.copy(snap = sn), false) }
    val swArtboardSnap = makeSwitchRow("Artboard Snap", state.artboardSnap) { asn -> update(state.copy(artboardSnap = asn), false) }
    val swAdvGrid = makeSwitchRow("Advanced Grid", advGrid) { en ->
        advGrid = en
        onAdvancedGridChange?.invoke(en)
    }

    // Quick Guide Presets + Axis Clear section (Spec 6: ×H / ×V transferred here)
    val presetSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 8))
    }
    presetSection.addView(TextView(context).apply {
        text = "Guide Presets & Clear Axis"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(mutedText)
        setPadding(0, 0, 0, dp(context, 6))
    })
    val presetRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    fun addPresetChip(title: String, onTap: () -> Unit) {
        presetRow.addView(TextView(context).apply {
            text = title
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (title == "Clear") dangerCol else accentBlue)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
            setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply { marginEnd = dp(context, 4) }
            setOnClickListener { onTap() }
        })
    }
    fun applyPresetCount(count: Int) {
        val (nextGrid, nh, ni) = GridGuideMath.applySymmetricPreset(state, count)
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    addPresetChip("2×2") { applyPresetCount(2) }
    addPresetChip("3×3") { applyPresetCount(3) }
    addPresetChip("4×4") { applyPresetCount(4) }
    addPresetChip("5×5") { applyPresetCount(5) }
    addPresetChip("Clear") {
        curGuideIdx = -1
        update(state.copy(hGuides = emptyList(), vGuides = emptyList()))
    }
    presetSection.addView(presetRow)

    val axisOpsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(context, 6), 0, 0)
    }
    fun makeAxisChip(label: String, col: Int, marginEndDp: Int = 4, onTap: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(col)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
            setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, marginEndDp)
            }
            setOnClickListener { onTap() }
        }
    }
    val btnAddH = makeAxisChip("+H", slateText) {
        val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
            state, horizontal = true, count = state.hGuides.size + 1,
            preferHorizontal = true, currentIndex = state.hGuides.size
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    val btnSubH = makeAxisChip("-H", slateText) {
        if (state.hGuides.isEmpty()) return@makeAxisChip
        val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
            state, horizontal = true, count = state.hGuides.size - 1,
            preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    val btnClearH = makeAxisChip("×H", dangerCol) {
        if (state.hGuides.isEmpty()) return@makeAxisChip
        val (nextGrid, nh, ni) = GridGuideMath.clearAxis(
            state, horizontal = true, preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    val btnAddV = makeAxisChip("+V", slateText) {
        val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
            state, horizontal = false, count = state.vGuides.size + 1,
            preferHorizontal = false, currentIndex = state.vGuides.size
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    val btnSubV = makeAxisChip("-V", slateText) {
        if (state.vGuides.isEmpty()) return@makeAxisChip
        val (nextGrid, nh, ni) = GridGuideMath.applyAxisCount(
            state, horizontal = false, count = state.vGuides.size - 1,
            preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    val btnClearV = makeAxisChip("×V", dangerCol, marginEndDp = 0) {
        if (state.vGuides.isEmpty()) return@makeAxisChip
        val (nextGrid, nh, ni) = GridGuideMath.clearAxis(
            state, horizontal = false, preferHorizontal = curGuideHoriz, currentIndex = curGuideIdx
        )
        curGuideHoriz = nh
        curGuideIdx = ni
        update(nextGrid)
    }
    axisOpsRow.addView(btnAddH)
    axisOpsRow.addView(btnSubH)
    axisOpsRow.addView(btnClearH)
    axisOpsRow.addView(btnAddV)
    axisOpsRow.addView(btnSubV)
    axisOpsRow.addView(btnClearV)
    presetSection.addView(axisOpsRow)
    content.addView(presetSection)

    // Guide Count section (Spec 6: Count transferred from floating bar)
    val countSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
    }
    countSection.addView(TextView(context).apply {
        text = "Guide Count"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(mutedText)
        setPadding(0, 0, 0, dp(context, 4))
    })

    fun makeGuideCountControl(label: String, isHorizontal: Boolean): (Int) -> Unit {
        val maxGuides = 500
        val sliderCap = 50
        val col = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 2), 0, dp(context, 6))
        }
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(context, 4))
        }
        val tvLabel = TextView(context).apply {
            text = label
            textSize = 12.5f
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val etCount = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(context, 6), dp(context, 2), dp(context, 6), dp(context, 2))
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
            layoutParams = LinearLayout.LayoutParams(dp(context, 56), dp(context, 28))
        }
        topRow.addView(tvLabel)
        topRow.addView(etCount)

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sb = SeekBar(context).apply {
            max = sliderCap
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ThemeManager.applySeekBarTheme(this, dark)
        }

        fun commitAxisCount(rawCount: Int, updateText: Boolean) {
            val c = rawCount.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
            val (nextState, nh, ni) = GridGuideMath.applyAxisCount(
                state,
                horizontal = isHorizontal,
                count = c,
                preferHorizontal = curGuideHoriz,
                currentIndex = curGuideIdx
            )
            curGuideHoriz = nh
            curGuideIdx = ni
            syncingGridUi = true
            sb.progress = c.coerceAtMost(sliderCap)
            if (updateText && etCount.text?.toString() != c.toString()) {
                etCount.setText(c.toString())
                etCount.setSelection(etCount.text.length)
            }
            syncingGridUi = false
            update(nextState, syncControls = true)
        }

        val btnMinus = TextView(context).apply {
            text = "−"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
            setOnClickListener {
                val cur = if (isHorizontal) state.hGuides.size else state.vGuides.size
                commitAxisCount(cur - 1, true)
            }
        }
        val btnPlus = TextView(context).apply {
            text = "+"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
            setOnClickListener {
                val cur = if (isHorizontal) state.hGuides.size else state.vGuides.size
                commitAxisCount(cur + 1, true)
            }
        }

        etCount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingGridUi) return
                val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(0, maxGuides)
                commitAxisCount(clamped, updateText = (clamped != parsed))
            }
        })
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !syncingGridUi) commitAxisCount(p, true)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })

        row.addView(btnMinus)
        row.addView(sb)
        row.addView(btnPlus)
        col.addView(topRow)
        col.addView(row)
        countSection.addView(col)

        return { actualCount: Int ->
            val clamped = actualCount.coerceIn(0, maxGuides)
            sb.progress = clamped.coerceAtMost(sliderCap)
            if (etCount.text?.toString() != clamped.toString()) {
                etCount.setText(clamped.toString())
            }
        }
    }

    val syncHCountUi = makeGuideCountControl("Horizontal Guides", true)
    val syncVCountUi = makeGuideCountControl("Vertical Guides", false)
    content.addView(countSection)

    // Selected Guide Position section (Spec 6: Pos transferred from floating bar)
    val posSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
    }
    val posHdr = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(context, 4))
    }
    val tvPosTitle = TextView(context).apply {
        text = "Guide Position"
        textSize = 12.5f
        setTextColor(slateText)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val tvPosVal = TextView(context).apply {
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accentBlue)
    }
    val btnPrevGuide = TextView(context).apply {
        text = "‹"
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        gravity = Gravity.CENTER
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 6)
        layoutParams = LinearLayout.LayoutParams(dp(context, 26), dp(context, 24)).apply {
            marginEnd = dp(context, 4)
        }
        setOnClickListener {
            val (nh, ni) = GridGuideMath.stepGuideSelection(state, curGuideHoriz, curGuideIdx, -1)
            curGuideHoriz = nh
            curGuideIdx = ni
            syncAllControlsHook?.invoke()
        }
    }
    val btnNextGuide = TextView(context).apply {
        text = "›"
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        gravity = Gravity.CENTER
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 6)
        layoutParams = LinearLayout.LayoutParams(dp(context, 26), dp(context, 24)).apply {
            marginEnd = dp(context, 6)
        }
        setOnClickListener {
            val (nh, ni) = GridGuideMath.stepGuideSelection(state, curGuideHoriz, curGuideIdx, +1)
            curGuideHoriz = nh
            curGuideIdx = ni
            syncAllControlsHook?.invoke()
        }
    }
    posHdr.addView(tvPosTitle)
    posHdr.addView(btnPrevGuide)
    posHdr.addView(btnNextGuide)
    posHdr.addView(tvPosVal)
    val posRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val sbPos = SeekBar(context).apply {
        max = 98
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        ThemeManager.applySeekBarTheme(this, dark)
    }
    fun applyGuidePositionPct(pct: Int) {
        normalizeActiveGuide()
        val nextState = GridGuideMath.updateGuidePositionPct(state, curGuideHoriz, curGuideIdx, pct)
        if (nextState !== state) {
            update(nextState, syncControls = true)
        }
    }
    val btnPosMinus = TextView(context).apply {
        text = "−"
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(context, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
        setOnClickListener {
            val list = if (curGuideHoriz) state.hGuides else state.vGuides
            val curNorm = list.getOrNull(curGuideIdx) ?: return@setOnClickListener
            applyGuidePositionPct((curNorm * 100f).roundToInt() - 1)
        }
    }
    val btnPosPlus = TextView(context).apply {
        text = "+"
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(context, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(context, 30), dp(context, 30))
        setOnClickListener {
            val list = if (curGuideHoriz) state.hGuides else state.vGuides
            val curNorm = list.getOrNull(curGuideIdx) ?: return@setOnClickListener
            applyGuidePositionPct((curNorm * 100f).roundToInt() + 1)
        }
    }
    sbPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            if (fromUser && !syncingGridUi) applyGuidePositionPct(p + 1)
        }
        override fun onStartTrackingTouch(s: SeekBar?) = Unit
        override fun onStopTrackingTouch(s: SeekBar?) = Unit
    })
    posRow.addView(btnPosMinus)
    posRow.addView(sbPos)
    posRow.addView(btnPosPlus)
    posSection.addView(posHdr)
    posSection.addView(posRow)
    content.addView(posSection)

    fun makeSlider(
        container: LinearLayout,
        title: String,
        minVal: Int,
        maxVal: Int,
        curVal: Int,
        suffix: String,
        onChanged: (Int) -> Unit
    ): Pair<SeekBar, TextView> {
        val block = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 4), dp(context, 2), dp(context, 4), dp(context, 8))
        }
        val hdr = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hdr.addView(TextView(context).apply {
            text = title
            textSize = 12.5f
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val tvVal = TextView(context).apply {
            text = "$curVal$suffix"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
        }
        hdr.addView(tvVal)
        val sliderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 4), 0, 0)
        }
        val sb = SeekBar(context).apply {
            max = maxVal - minVal
            progress = (curVal - minVal).coerceIn(0, maxVal - minVal)
            ThemeManager.applySeekBarTheme(this, dark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 4)
                marginEnd = dp(context, 4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    tvVal.text = "$v$suffix"
                    if (fromUser && !syncingGridUi) onChanged(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
        }
        fun stepGridVal(delta: Int) {
            val cur = minVal + sb.progress
            val next = (cur + delta).coerceIn(minVal, maxVal)
            sb.progress = next - minVal
            tvVal.text = "$next$suffix"
            if (!syncingGridUi) onChanged(next)
        }
        val btnMinus = TextView(context).apply {
            text = "−"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28))
            setOnClickListener { stepGridVal(-1) }
        }
        val btnPlus = TextView(context).apply {
            text = "+"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(context, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28))
            setOnClickListener { stepGridVal(1) }
        }
        sliderRow.addView(btnMinus)
        sliderRow.addView(sb)
        sliderRow.addView(btnPlus)
        block.addView(hdr)
        block.addView(sliderRow)
        container.addView(block)
        return sb to tvVal
    }

    val (sbSize, _) = makeSlider(content, "Grid Size", 8, 400, state.size, "px") { v ->
        update(state.copy(size = v), syncControls = false)
    }

    syncAllControlsHook = {
        syncingGridUi = true
        swShowGrid.isChecked = state.enabled
        swShowGuides.isChecked = state.showGuides
        swShowPixelGrid.isChecked = state.showPixelGrid
        swSnap.isChecked = state.snap
        swArtboardSnap.isChecked = state.artboardSnap
        swAdvGrid.isChecked = advGrid
        sbSize.progress = (state.size - 8).coerceIn(0, 392)

        val hCnt = state.hGuides.size
        val vCnt = state.vGuides.size
        btnSubH.alpha = if (hCnt > 0) 1f else 0.45f
        btnSubH.isEnabled = hCnt > 0
        btnClearH.alpha = if (hCnt > 0) 1f else 0.45f
        btnClearH.isEnabled = hCnt > 0

        btnSubV.alpha = if (vCnt > 0) 1f else 0.45f
        btnSubV.isEnabled = vCnt > 0
        btnClearV.alpha = if (vCnt > 0) 1f else 0.45f
        btnClearV.isEnabled = vCnt > 0

        syncHCountUi(hCnt)
        syncVCountUi(vCnt)

        normalizeActiveGuide()
        val totalGuides = hCnt + vCnt
        btnPrevGuide.isEnabled = totalGuides > 1
        btnNextGuide.isEnabled = totalGuides > 1
        btnPrevGuide.alpha = if (totalGuides > 1) 1f else 0.4f
        btnNextGuide.alpha = if (totalGuides > 1) 1f else 0.4f

        val pct = GridGuideMath.activeGuidePositionPct(state, curGuideHoriz, curGuideIdx)
        if (pct != null) {
            val axisName = if (curGuideHoriz) "H#${curGuideIdx + 1}" else "V#${curGuideIdx + 1}"
            tvPosTitle.text = "Pos ($axisName)"
            tvPosVal.text = "$pct%"
            sbPos.progress = pct - 1
            sbPos.isEnabled = true
            btnPosMinus.isEnabled = true
            btnPosPlus.isEnabled = true
            posRow.alpha = 1f
        } else {
            tvPosTitle.text = "Pos"
            tvPosVal.text = "No guide"
            sbPos.progress = 49
            sbPos.isEnabled = false
            btnPosMinus.isEnabled = false
            btnPosPlus.isEnabled = false
            posRow.alpha = 0.45f
        }
        syncingGridUi = false
    }
    syncAllControlsHook?.invoke()

    fun openSecondaryGridOptionsPopup() {
        val parentGridHeight = scaffold.rootCard.height.takeIf { it > 0 }
            ?: ThemeManager.standardPopupDialogHeight(context)
        lateinit var subScaffold: ThemeManager.UnifiedPopupScaffold
        val subBody = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 10))
        }
        colorRow.addView(TextView(context).apply {
            text = "Grid Color"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val colorSwatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 28))
            background = GradientDrawable().apply {
                setColor(state.color)
                cornerRadius = dp(context, 6).toFloat()
                setStroke(dp(context, 1), borderStroke)
            }
        }
        colorRow.addView(colorSwatch)
        colorRow.setOnClickListener {
            ColorAndGradientDialogs.showColorPickerDialog(
                context = context,
                initialColor = state.color,
                project = project,
                isNested = true,
                nestedMatchHeight = subScaffold.rootCard.height.takeIf { it > 0 } ?: parentGridHeight,
                onLiveChange = { c ->
                    (colorSwatch.background as? GradientDrawable)?.setColor(c)
                    update(state.copy(color = c), syncControls = false)
                }
            ) { c ->
                (colorSwatch.background as? GradientDrawable)?.setColor(c)
                update(state.copy(color = c), syncControls = false)
            }
        }
        subBody.addView(colorRow)
        makeSlider(subBody, "Grid Opacity", 5, 100, state.opacity, "%") { v ->
            update(state.copy(opacity = v), syncControls = false)
        }
        makeSlider(subBody, "Snap Strength", 0, 100, state.snapStrength, "%") { v ->
            update(state.copy(snapStrength = v), syncControls = false)
        }
        makeSlider(subBody, "Magnetic Field", 2, 60, state.magneticField, "px") { v ->
            update(state.copy(magneticField = v), syncControls = false)
        }
        subScaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Grid & Snap Fine-Tuning",
            subtitle = "Appearance, Strength & Field",
            isNested = true,
            fixedHeight = parentGridHeight,
            scrollableBody = true,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("DONE", accentColor(context)) { d ->
                    d.dismiss()
                }
            )
        ) { body, _ ->
            body.addView(subBody)
        }
        subScaffold.dialog.show()
    }

    val btnMoreGrid = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 10)
        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(context, 4)
            bottomMargin = dp(context, 4)
        }
        addView(TextView(context).apply {
            text = "More Grid & Snap Options"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        addView(TextView(context).apply {
            text = "Color · Opacity · Field ›"
            textSize = 11.5f
            setTextColor(mutedText)
        })
        setOnClickListener { openSecondaryGridOptionsPopup() }
    }
    content.addView(btnMoreGrid)

    btnReset.setOnClickListener {
        val def = GridState(enabled = state.enabled, snap = state.snap)
        curGuideHoriz = true
        curGuideIdx = 0
        advGrid = false
        onAdvancedGridChange?.invoke(false)
        update(def, syncControls = true)
    }

    scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Grid & Magnetic Snap",
        subtitle = "Guides, Pixel Grid & Snap Field",
        trailingHeaderView = btnReset,
        fixedHeight = ThemeManager.standardPopupDialogHeight(context),
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", accentColor(context)) { d ->
                onLiveChange(initialGrid)
                onAdvancedGridChange?.invoke(initialAdvancedGrid)
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("OK", accentColor(context)) { d ->
                committed = true
                onConfirm(state)
                d.dismiss()
            }
        )
    ) { body, _ ->
        body.addView(content)
    }
    scaffold.dialog.setOnDismissListener {
        if (!committed) {
            onLiveChange(initialGrid)
            onAdvancedGridChange?.invoke(initialAdvancedGrid)
        }
    }
    scaffold.dialog.show()
}

// =========================================================================
// 3. BRUSH PICKER POPUP (15 HTML Procedural Brushes with curved stroke previews)
// =========================================================================

