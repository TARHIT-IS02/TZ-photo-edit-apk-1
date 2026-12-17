package com.tzerone.tzphotoedit.ui

import com.tzerone.tzphotoedit.ui.AdvanceDialogs.ShapePickerChoice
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

internal fun AdvanceDialogs.showShapeCreatorDialogImpl(
        context: Context,
        @Suppress("UNUSED_PARAMETER") project: ProjectState,
        onAddShapeImage: (ShapeToImageExporter.HtmlShapeKind, Int, Int, Boolean) -> Unit
    ) {
    val dark = ThemeManager.isDark(context)
    val teal = accentColor(context)
    val accentBlue = accentBlueColor(context)
    val slateText = slateTextColor(context)
    val surfaceBg = surfaceBgColor(context)
    val borderStroke = borderStrokeColor(context)

    var selectedShape = ShapeToImageExporter.HtmlShapeKind.RECT
    var lockedRatio = false
    var widthPct = (selectedShape.defaultWidthRatio * 100f).roundToInt()
    var heightPct = (selectedShape.defaultHeightRatio * 100f).roundToInt()
    var lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
    var syncing = false

    val body = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
    }

    val itemCards = mutableMapOf<ShapeToImageExporter.HtmlShapeKind, LinearLayout>()
    val grid = GridLayout(context).apply {
        columnCount = 3
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
    }

    lateinit var btnFreeMode: TextView
    lateinit var btnLockMode: TextView
    lateinit var sbW: SeekBar
    lateinit var sbH: SeekBar
    lateinit var tvW: TextView
    lateinit var tvH: TextView

    fun syncModePills() {
        btnFreeMode.setTextColor(ThemeManager.pillTextColor(dark, !lockedRatio))
        btnFreeMode.background = ThemeManager.pillDrawable(context, dark, !lockedRatio, radiusDp = 7)
        btnLockMode.setTextColor(ThemeManager.pillTextColor(dark, lockedRatio))
        btnLockMode.background = ThemeManager.pillDrawable(context, dark, lockedRatio, radiusDp = 7)
    }

    fun syncSliders() {
        syncing = true
        sbW.progress = (widthPct - 5).coerceIn(0, 245)
        sbH.progress = (heightPct - 5).coerceIn(0, 245)
        tvW.text = "${widthPct}%"
        tvH.text = "${heightPct}%"
        syncing = false
    }

    fun refreshCardHighlights() {
        for ((k, box) in itemCards) {
            val active = k == selectedShape
            box.background = GradientDrawable().apply {
                setColor(if (active) ThemeManager.accentSoftBg(dark) else surfaceBg)
                cornerRadius = dp(context, 8).toFloat()
                setStroke(dp(context, if (active) 2 else 1), if (active) teal else borderStroke)
            }
        }
    }

    for (kind in ShapeToImageExporter.HtmlShapeKind.entries) {
        val item = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8))
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
            }
            setOnClickListener {
                selectedShape = kind
                lockedRatio = kind.isSquareOrCircle
                widthPct = (kind.defaultWidthRatio * 100f).roundToInt()
                heightPct = if (lockedRatio) widthPct else (kind.defaultHeightRatio * 100f).roundToInt()
                lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
                refreshCardHighlights()
                syncModePills()
                syncSliders()
            }
        }
        itemCards[kind] = item
        val previewBmp = ShapeToImageExporter.renderPreviewBitmap(kind, dp(context, 42))
        item.addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42))
            setImageBitmap(previewBmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
        })
        item.addView(TextView(context).apply {
            text = kind.label
            textSize = 11f
            setTextColor(slateText)
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(context, 4), 0, 0)
        })
        grid.addView(item)
    }
    body.addView(grid)
    refreshCardHighlights()

    // Relative Size section (Free Resizing vs Locked-Ratio 1:1) — ZERO color options
    val sizeBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ThemeManager.cardElevatedBg(dark))
            cornerRadius = dp(context, 8).toFloat()
            setStroke(dp(context, 1), borderStroke)
        }
        setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
    }
    sizeBox.addView(TextView(context).apply {
        text = "Relative Size Mode"
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(slateText)
        setPadding(0, 0, 0, dp(context, 6))
    })

    val modeRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
    }
    btnFreeMode = TextView(context).apply {
        text = "Free Resizing"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6)
        }
        setOnClickListener {
            lockedRatio = false
            syncModePills()
        }
    }
    btnLockMode = TextView(context).apply {
        text = "Locked-Ratio (1:1)"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(context, 8), dp(context, 7), dp(context, 8), dp(context, 7))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener {
            lockedRatio = true
            if (selectedShape.isSquareOrCircle) {
                heightPct = widthPct
                lockedAspect = 1f
                syncSliders()
            } else {
                lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
            }
            syncModePills()
        }
    }
    modeRow.addView(btnFreeMode)
    modeRow.addView(btnLockMode)
    sizeBox.addView(modeRow)
    syncModePills()

    fun buildPctBar(label: String, onChanged: (Int) -> Unit): Pair<SeekBar, TextView> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 2), 0, dp(context, 4))
        }
        val hdr = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hdr.addView(TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(slateText)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val tv = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
        }
        hdr.addView(tv)
        val barRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(context, 2), 0, 0)
        }
        val sb = SeekBar(context).apply {
            max = 245 // 5%..250%
            ThemeManager.applySeekBarTheme(this, dark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 4)
                marginEnd = dp(context, 4)
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (!fromUser || syncing) return
                    onChanged(5 + p)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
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
            setOnClickListener {
                if (syncing) return@setOnClickListener
                onChanged((5 + sb.progress - 1).coerceIn(5, 250))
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
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28))
            setOnClickListener {
                if (syncing) return@setOnClickListener
                onChanged((5 + sb.progress + 1).coerceIn(5, 250))
            }
        }
        barRow.addView(btnMinus)
        barRow.addView(sb)
        barRow.addView(btnPlus)
        row.addView(hdr)
        row.addView(barRow)
        sizeBox.addView(row)
        return sb to tv
    }

    val wPair = buildPctBar("Width Relative Size") { v ->
        widthPct = v
        if (lockedRatio) {
            heightPct = if (selectedShape.isSquareOrCircle) v else (v / lockedAspect).roundToInt().coerceIn(5, 250)
        } else {
            lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
        }
        syncSliders()
    }
    sbW = wPair.first
    tvW = wPair.second

    val hPair = buildPctBar("Height Relative Size") { v ->
        heightPct = v
        if (lockedRatio) {
            widthPct = if (selectedShape.isSquareOrCircle) v else (v * lockedAspect).roundToInt().coerceIn(5, 250)
        } else {
            lockedAspect = (widthPct.toFloat() / heightPct.coerceAtLeast(1).toFloat()).coerceAtLeast(0.05f)
        }
        syncSliders()
    }
    sbH = hPair.first
    tvH = hPair.second
    syncSliders()
    body.addView(sizeBox)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Shapes",
        subtitle = "High-Res Vector Shape",
        maxHeightFrac = 0.78f,
        scrollableBody = true,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", teal) { d ->
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("ADD SHAPE", teal) { d ->
                d.dismiss()
                onAddShapeImage(selectedShape, widthPct, heightPct, lockedRatio)
            }
        )
    ) { b, _ ->
        b.addView(body)
    }
    scaffold.dialog.show()
}

// =========================================================================
// 5. REFERENCE-STYLED VECTOR SHAPE PICKER POPUP
// =========================================================================


val shapePickerChoices: List<ShapePickerChoice> = listOf(
    ShapePickerChoice("rect", "Rectangle", BoundedShapeLabel.RECT, 0.64f, 0),
    ShapePickerChoice("rrect", "Round Rect", BoundedShapeLabel.RECT, 0.64f, 24),
    ShapePickerChoice("square", "Square", BoundedShapeLabel.RECT, 1.0f, 0, isSquareVariant = true),
    ShapePickerChoice("rsquare", "Round Square", BoundedShapeLabel.RECT, 1.0f, 24, isSquareVariant = true),
    ShapePickerChoice("circle", "Circle", BoundedShapeLabel.OVAL, 1.0f, 0, isSquareVariant = true),
    ShapePickerChoice("ellipse", "Ellipse", BoundedShapeLabel.OVAL, 0.64f, 0),
    ShapePickerChoice("triangle", "Triangle", BoundedShapeLabel.TRI1, 0.90f, 0),
    ShapePickerChoice("hexagon", "Hexagon", BoundedShapeLabel.HEX, 0.92f, 0),
    ShapePickerChoice("star", "Star", BoundedShapeLabel.STAR, 0.96f, 0),
    ShapePickerChoice("line", "Line", BoundedShapeLabel.LINE, 0.08f, 100),
    ShapePickerChoice("arrow", "Arrow", BoundedShapeLabel.ARROW, 0.36f, 0),
    ShapePickerChoice("tri2", "Right Tri", BoundedShapeLabel.TRI2, 1.0f, 0),
    ShapePickerChoice("diamond", "Diamond", BoundedShapeLabel.DIAMOND, 1.0f, 0),
    ShapePickerChoice("pentagon", "Pentagon", BoundedShapeLabel.PENT, 1.0f, 0),
    ShapePickerChoice("octagon", "Octagon", BoundedShapeLabel.OCT, 1.0f, 0),
    ShapePickerChoice("heart", "Heart", BoundedShapeLabel.HEART, 0.95f, 0),
    ShapePickerChoice("bolt", "Bolt", BoundedShapeLabel.LIGHTNING, 1.05f, 0),
    ShapePickerChoice("drop", "Drop", BoundedShapeLabel.DROP, 1.05f, 0),
    ShapePickerChoice("arc", "Arc", BoundedShapeLabel.ARC, 0.60f, 0),
    ShapePickerChoice("darrow", "Double Arrow", BoundedShapeLabel.DARROW, 0.38f, 0),
    ShapePickerChoice("varrow", "Up Arrow", BoundedShapeLabel.VARROW, 1.0f, 0),
    ShapePickerChoice("bubble1", "Speech", BoundedShapeLabel.BUBBLE1, 0.85f, 0),
    ShapePickerChoice("bubble2", "Callout", BoundedShapeLabel.BUBBLE2, 0.85f, 0),
    ShapePickerChoice("bubble3", "Thought", BoundedShapeLabel.BUBBLE3, 0.85f, 0),
    ShapePickerChoice("exit", "Ribbon", BoundedShapeLabel.EXIT, 0.64f, 0),
    ShapePickerChoice("post", "Badge", BoundedShapeLabel.POST, 0.64f, 0),
    ShapePickerChoice("cpost", "Banner", BoundedShapeLabel.CPOST, 0.64f, 0)
)

internal fun AdvanceDialogs.resolveActiveChoiceIdImpl(
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadius: Int
    ): String {
    return when (shapeLabel) {
        BoundedShapeLabel.RECT -> {
            val isSquare = abs(width - height) <= max(4f, max(width, height) * 0.04f)
            when {
                isSquare && cornerRadius > 0 -> "rsquare"
                isSquare -> "square"
                cornerRadius > 0 -> "rrect"
                else -> "rect"
            }
        }
        BoundedShapeLabel.OVAL -> {
            val isCircle = abs(width - height) <= max(4f, max(width, height) * 0.04f)
            if (isCircle) "circle" else "ellipse"
        }
        else -> shapePickerChoices.firstOrNull { it.shapeLabel == shapeLabel }?.id ?: "rect"
    }
}

internal fun AdvanceDialogs.drawVectorShapeIconImpl(
        canvas: Canvas,
        availW: Float,
        availH: Float,
        choiceId: String?,
        shapeLabel: BoundedShapeLabel,
        width: Float,
        height: Float,
        cornerRadiusPct: Int,
        fillColor: Int
    ) {
    if (availW <= 2f || availH <= 2f) return
    val cx = availW * 0.5f
    val cy = availH * 0.5f
    val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = fillColor
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    if (choiceId == "line" || shapeLabel == BoundedShapeLabel.LINE) {
        val len = availW * 0.68f
        strokePaint.strokeWidth = max(3f, min(availW, availH) * 0.12f)
        canvas.drawLine(cx - len * 0.5f, cy, cx + len * 0.5f, cy, strokePaint)
        return
    }

    if (choiceId == "arrow") {
        val len = availW * 0.64f
        val sw = max(3f, min(availW, availH) * 0.11f)
        strokePaint.strokeWidth = sw
        val sx = cx - len * 0.5f
        val ex = cx + len * 0.5f
        val head = min(len * 0.42f, availH * 0.28f)
        canvas.drawLine(sx, cy, ex, cy, strokePaint)
        val p = Path().apply {
            moveTo(ex - head, cy - head)
            lineTo(ex, cy)
            lineTo(ex - head, cy + head)
        }
        canvas.drawPath(p, strokePaint)
        return
    }

    val iconW: Float
    val iconH: Float
    val cornerPct: Int
    when (choiceId) {
        "rect" -> {
            iconW = availW * 0.72f
            iconH = availH * 0.64f
            cornerPct = 0
        }
        "rrect" -> {
            iconW = availW * 0.72f
            iconH = availH * 0.64f
            cornerPct = 34
        }
        "square" -> {
            val side = min(availW, availH) * 0.84f
            iconW = side
            iconH = side
            cornerPct = 0
        }
        "rsquare" -> {
            val side = min(availW, availH) * 0.84f
            iconW = side
            iconH = side
            cornerPct = 36
        }
        "circle" -> {
            val side = min(availW, availH) * 0.84f
            iconW = side
            iconH = side
            cornerPct = 0
        }
        "ellipse" -> {
            iconW = availW * 0.74f
            iconH = availH * 0.62f
            cornerPct = 0
        }
        else -> {
            val aspect = (width.coerceAtLeast(1f) / height.coerceAtLeast(1f)).coerceIn(0.35f, 2.2f)
            val maxBoxW = availW * 0.80f
            val maxBoxH = availH * 0.84f
            if (aspect >= 1f) {
                iconW = min(maxBoxW, maxBoxH * aspect)
                iconH = iconW / aspect
            } else {
                iconH = min(maxBoxH, maxBoxW / aspect)
                iconW = iconH * aspect
            }
            cornerPct = cornerRadiusPct
        }
    }

    val path = ShapePathBuilder.buildBoundedShapePath(shapeLabel, iconW, iconH, cornerPct)
    canvas.save()
    canvas.translate(cx, cy)
    canvas.drawPath(path, fillPaint)
    canvas.restore()
}

internal fun AdvanceDialogs.showShapePickerDialogImpl(
        context: Context,
        currentLabel: BoundedShapeLabel,
        currentWidth: Float,
        currentHeight: Float,
        currentCornerRadius: Int,
        onSelect: (ShapePickerChoice) -> Unit
    ) {
    val dark = ThemeManager.isDark(context)
    val fixedDialogH = ThemeManager.standardPopupDialogHeight(context)

    val itemUnselectedBg = if (dark) ThemeManager.panelSecondaryBg(true) else Color.parseColor("#F1F5F9")
    val itemUnselectedBorder = if (dark) ThemeManager.borderColor(true) else Color.parseColor("#CBD5E1")
    val itemSelectedBg = ThemeManager.accentSoftBg(dark)
    val itemSelectedBorder = if (dark) Color.parseColor("#9CA3AF") else Color.parseColor("#64748B")
    val iconFillCol = if (dark) Color.WHITE else Color.parseColor("#425265")
    val labelCol = if (dark) ThemeManager.textPrimary(true) else Color.parseColor("#0F172A")

    val grid = GridLayout(context).apply {
        columnCount = 3
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }

    var dialogRef: Dialog? = null
    val activeId = resolveActiveChoiceId(currentLabel, currentWidth, currentHeight, currentCornerRadius)
    for (choice in shapePickerChoices) {
        val isSelected = choice.id == activeId
        val cell = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 4), dp(context, 12), dp(context, 4), dp(context, 10))
            background = GradientDrawable().apply {
                setColor(if (isSelected) itemSelectedBg else itemUnselectedBg)
                cornerRadius = dp(context, 11).toFloat()
                setStroke(dp(context, if (isSelected) 2 else 1), if (isSelected) itemSelectedBorder else itemUnselectedBorder)
            }
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0
                height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
            }
            setOnClickListener {
                dialogRef?.dismiss()
                onSelect(choice)
            }
        }

        val iconView = object : View(context) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                drawVectorShapeIcon(
                    canvas = canvas,
                    availW = width.toFloat(),
                    availH = height.toFloat(),
                    choiceId = choice.id,
                    shapeLabel = choice.shapeLabel,
                    width = 100f,
                    height = 100f * choice.heightRatioToWidth,
                    cornerRadiusPct = choice.defaultCornerRadius,
                    fillColor = iconFillCol
                )
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 36))
        }
        cell.addView(iconView)

        cell.addView(TextView(context).apply {
            text = choice.label
            textSize = 12f
            setTextColor(labelCol)
            gravity = Gravity.CENTER
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(context, 7), 0, 0)
        })
        grid.addView(cell)
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Shapes",
        subtitle = "High-Res Vector Shape",
        fixedHeight = fixedDialogH,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", accentColor(context)) { d ->
                d.dismiss()
            }
        )
    ) { body, d ->
        dialogRef = d
        body.addView(grid)
    }
    dialogRef = scaffold.dialog
    scaffold.dialog.show()
}
