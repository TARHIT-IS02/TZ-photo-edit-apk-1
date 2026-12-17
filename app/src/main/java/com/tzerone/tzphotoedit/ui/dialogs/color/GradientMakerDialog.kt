package com.tzerone.tzphotoedit.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.dialogs.ColorWheelView
import com.tzerone.tzphotoedit.ui.dialogs.EyedropperCanvasView
import com.tzerone.tzphotoedit.ui.dialogs.GradientPreviewBox
import com.tzerone.tzphotoedit.ui.dialogs.GradientRangeBar
import com.tzerone.tzphotoedit.ui.dialogs.GradientStopsBar
import com.tzerone.tzphotoedit.ui.dialogs.GradientThumbView
import com.tzerone.tzphotoedit.ui.dialogs.makeCheckerShader
import java.util.Locale
import java.util.Collections
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ColorAndGradientDialogs.showGradientMakerDialogImpl(
        context: Context,
        initial: GradientFill,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        onLiveChange: ((GradientFill) -> Unit)? = null,
    onCancel: (() -> Unit)? = null,
    isNested: Boolean = false,
    nestedMatchHeight: Int? = null,
    onConfirm: (GradientFill) -> Unit
) {
    if (!isUiAlive(context)) return
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val (dialogW, defaultH) = unifiedPopupSize(context)
    val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
    var committed = false
    var subDialogShowing = false

    var curType = initial.type
    val stops = initial.stops
        .map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }
        .sortedBy { it.offset }
        .toMutableList()
        .apply {
            if (size < 2) {
                clear()
                add(GradientStop(0f, Color.parseColor("#388DFF")))
                add(GradientStop(1f, Color.parseColor("#FFFFFF")))
            }
        }
    var selectedStopIdx = 0

    fun defaultCoordsFor(dir: GradientDirection, angle: Float): FloatArray {
        return when (dir) {
            GradientDirection.LINEAR_H -> floatArrayOf(0f, 0.5f, 1f, 0.5f)
            GradientDirection.LINEAR_V -> floatArrayOf(0.5f, 0f, 0.5f, 1f)
            GradientDirection.LINEAR_DIAG -> {
                val norm = ((angle % 360f) + 360f) % 360f
                if (norm in 20f..80f) floatArrayOf(1f, 0f, 0f, 1f)
                else floatArrayOf(0f, 0f, 1f, 1f)
            }
            GradientDirection.RADIAL -> floatArrayOf(0.5f, 0.5f, 1f, 0.5f)
        }
    }

    val initCoords = if (
        initial.startX != null && initial.startY != null &&
        initial.endX != null && initial.endY != null
    ) {
        floatArrayOf(initial.startX, initial.startY, initial.endX, initial.endY)
    } else {
        defaultCoordsFor(initial.type, initial.angle)
    }

    var sx = initCoords[0]
    var sy = initCoords[1]
    var ex = initCoords[2]
    var ey = initCoords[3]

    fun buildCurrentGradient(): GradientFill {
        val angleDeg = ((Math.toDegrees(atan2((ey - sy).toDouble(), (ex - sx).toDouble())) + 90.0 + 360.0) % 360.0).toFloat()
        val sortedStops = stops.map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }.sortedBy { it.offset }
        return GradientFill(
            type = curType,
            angle = if (curType == GradientDirection.RADIAL) 0f else angleDeg,
            stops = sortedStops,
            startX = sx,
            startY = sy,
            endX = ex,
            endY = ey
        )
    }

    val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
    contentCol.addView(makeUnifiedHeaderBar(context, "Gradient Editor"), 0)

    // Preset geometry definitions (6 thumbnails matching Video 2)
    data class GradGeomPreset(
        val dir: GradientDirection,
        val angle: Float,
        val sx: Float,
        val sy: Float,
        val ex: Float,
        val ey: Float
    )
    val presets = listOf(
        GradGeomPreset(GradientDirection.LINEAR_H, 90f, 0f, 0.5f, 1f, 0.5f),
        GradGeomPreset(GradientDirection.LINEAR_V, 180f, 0.5f, 0f, 0.5f, 1f),
        GradGeomPreset(GradientDirection.LINEAR_DIAG, 135f, 0f, 0f, 1f, 1f),
        GradGeomPreset(GradientDirection.LINEAR_DIAG, 45f, 1f, 0f, 0f, 1f),
        GradGeomPreset(GradientDirection.RADIAL, 0f, 0.5f, 0.5f, 1f, 0.5f),
        GradGeomPreset(GradientDirection.RADIAL, 0f, 0.5f, 0.5f, 0.96f, 0.96f)
    )
    var activePresetIdx = presets.indexOfFirst { p ->
        p.dir == curType &&
            kotlin.math.abs(p.sx - sx) < 0.08f &&
            kotlin.math.abs(p.sy - sy) < 0.08f &&
            kotlin.math.abs(p.ex - ex) < 0.08f &&
            kotlin.math.abs(p.ey - ey) < 0.08f
    }

    // 1. Row of 6 preset thumbnails
    val presetRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
    }
    val presetViews = ArrayList<GradientThumbView>(presets.size)

    lateinit var previewBox: GradientPreviewBox
    lateinit var stopsBar: GradientStopsBar

    fun syncAll(fireLive: Boolean) {
        previewBox.updateState(curType, stops, sx, sy, ex, ey)
        stopsBar.updateState(stops, selectedStopIdx)
        for (i in presetViews.indices) {
            presetViews[i].updateStops(stops, selected = (i == activePresetIdx))
        }
        if (fireLive) {
            onLiveChange?.invoke(buildCurrentGradient())
        }
    }

    for ((idx, preset) in presets.withIndex()) {
        val tv = GradientThumbView(
            ctx = context,
            dir = preset.dir,
            sx = preset.sx,
            sy = preset.sy,
            ex = preset.ex,
            ey = preset.ey
        ).apply {
            val size = dp(context, 36)
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                setMargins(dp(context, 3), 0, dp(context, 3), 0)
            }
            setOnClickListener {
                activePresetIdx = idx
                curType = preset.dir
                sx = preset.sx
                sy = preset.sy
                ex = preset.ex
                ey = preset.ey
                syncAll(fireLive = true)
            }
        }
        presetViews.add(tv)
        presetRow.addView(tv)
    }
    card.addView(presetRow)

    // 2. Large live gradient preview box fills remaining vertical space in fixed container
    val previewSlot = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply { bottomMargin = dp(context, 8) }
    }
    previewBox = GradientPreviewBox(context).apply {
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        onHandlesChanged = { nsx, nsy, nex, ney ->
            sx = nsx
            sy = nsy
            ex = nex
            ey = ney
            activePresetIdx = -1
            syncAll(fireLive = true)
        }
    }
    previewSlot.addView(previewBox)
    card.addView(previewSlot)

    // 3. Gradient bar + stop markers
    stopsBar = GradientStopsBar(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 48)
        ).apply { bottomMargin = dp(context, 8) }
        onSelectStop = { idx ->
            selectedStopIdx = idx.coerceIn(0, stops.lastIndex)
            syncAll(fireLive = false)
        }
        onMoveStop = { idx, newOffset ->
            val targetStop = stops[idx].copy(offset = newOffset.coerceIn(0f, 1f))
            stops[idx] = targetStop
            // Keep stops sorted while keeping selectedStopIdx pointing to the moved stop
            val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
            stops.clear()
            indexed.forEachIndexed { newPos, pair ->
                stops.add(pair.second)
                if (pair.first == idx) selectedStopIdx = newPos
            }
            syncAll(fireLive = true)
        }
    }
    card.addView(stopsBar)

    // 4. Row of 6 round blue buttons: +, -, <, reverse, >, paint-bucket
    val actionsRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 6) }
    }
    val dark = ThemeManager.isDark(context)
    val blueBg = if (dark) ThemeManager.accentPrimary(true) else Color.parseColor("#1E88E5")

    fun makeBlueCircleIconBtn(iconRes: Int, desc: String, onClick: () -> Unit): ImageButton {
        return ImageButton(context).apply {
            val sz = dp(context, 38)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
                setMargins(dp(context, 4), 0, dp(context, 4), 0)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(blueBg)
            }
            setImageResource(iconRes)
            setColorFilter(Color.WHITE)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(context, 9), dp(context, 9), dp(context, 9), dp(context, 9))
            contentDescription = desc
            ThemeManager.styleOutlineCircleView(this)
            setOnClickListener { onClick() }
        }
    }

    // "+" Add stop
    actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_plus_simple, "Add Stop") {
        val curStop = stops[selectedStopIdx]
        val neighborIdx = if (selectedStopIdx < stops.lastIndex) selectedStopIdx + 1 else selectedStopIdx - 1
        val neighbor = stops.getOrElse(neighborIdx) { curStop }
        val newOff = ((curStop.offset + neighbor.offset) / 2f).coerceIn(0f, 1f)
        val newCol = blendArgb(curStop.color, neighbor.color, 0.5f)
        val newStop = GradientStop(newOff, newCol)
        stops.add(newStop)
        stops.sortBy { it.offset }
        selectedStopIdx = stops.indexOf(newStop).coerceAtLeast(0)
        syncAll(fireLive = true)
    })

    // "-" Remove stop
    actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_minus, "Remove Stop") {
        if (stops.size <= 2) {
            Toast.makeText(context, "At least 2 stops required", Toast.LENGTH_SHORT).show()
            return@makeBlueCircleIconBtn
        }
        stops.removeAt(selectedStopIdx)
        selectedStopIdx = selectedStopIdx.coerceIn(0, stops.lastIndex)
        syncAll(fireLive = true)
    })

    // "<" Move stop left
    actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_chevron_left, "Move Stop Left") {
        val idx = selectedStopIdx
        val moved = stops[idx].copy(offset = (stops[idx].offset - 0.03f).coerceIn(0f, 1f))
        stops[idx] = moved
        val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
        stops.clear()
        indexed.forEachIndexed { newPos, pair ->
            stops.add(pair.second)
            if (pair.first == idx) selectedStopIdx = newPos
        }
        syncAll(fireLive = true)
    })

    // "◉" Reverse stops
    val btnReverse = object : View(context) {
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blueBg }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 2).toFloat()
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            val r = min(width, height) / 2f
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r * 0.44f, ringPaint)
            canvas.drawCircle(cx, cy, r * 0.19f, dotPaint)
        }
    }.apply {
        val sz = dp(context, 38)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
            setMargins(dp(context, 4), 0, dp(context, 4), 0)
        }
        contentDescription = "Reverse Stops"
        ThemeManager.styleOutlineCircleView(this)
        setOnClickListener {
            val selectedObj = stops[selectedStopIdx]
            val flipped = stops.map { st ->
                GradientStop((1f - st.offset).coerceIn(0f, 1f), st.color)
            }.reversed()
            val targetIdx = stops.size - 1 - selectedStopIdx
            stops.clear()
            stops.addAll(flipped)
            selectedStopIdx = targetIdx.coerceIn(0, stops.lastIndex)
            if (stops[selectedStopIdx].color != selectedObj.color) {
                selectedStopIdx = stops.indexOfFirst { it.color == selectedObj.color }.coerceAtLeast(0)
            }
            syncAll(fireLive = true)
        }
    }
    actionsRow.addView(btnReverse)

    // ">" Move stop right
    actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_chevron_right, "Move Stop Right") {
        val idx = selectedStopIdx
        val moved = stops[idx].copy(offset = (stops[idx].offset + 0.03f).coerceIn(0f, 1f))
        stops[idx] = moved
        val indexed = stops.mapIndexed { i, st -> i to st }.sortedBy { it.second.offset }
        stops.clear()
        indexed.forEachIndexed { newPos, pair ->
            stops.add(pair.second)
            if (pair.first == idx) selectedStopIdx = newPos
        }
        syncAll(fireLive = true)
    })

    // Paint-bucket: edit selected stop color via Color Picker Dialog
    actionsRow.addView(makeBlueCircleIconBtn(R.drawable.ic_color_fill, "Edit Stop Color") {
        if (subDialogShowing) return@makeBlueCircleIconBtn
        subDialogShowing = true
        val editIdx = selectedStopIdx.coerceIn(0, stops.lastIndex)
        val prevCol = stops[editIdx].color
        showColorPickerDialog(
            context = context,
            initialColor = prevCol,
            project = project,
            onLiveChange = { c ->
                stops[editIdx] = stops[editIdx].copy(color = c)
                syncAll(fireLive = true)
            },
            onCancel = {
                subDialogShowing = false
                stops[editIdx] = stops[editIdx].copy(color = prevCol)
                syncAll(fireLive = true)
            },
            isNested = true,
            nestedMatchHeight = dialogH,
            onConfirm = { c ->
                subDialogShowing = false
                stops[editIdx] = stops[editIdx].copy(color = c)
                syncAll(fireLive = true)
            }
        )
    })
    card.addView(actionsRow)

    // 5. IMPORT / EXPORT (only for primary color tools) / CANCEL / OK
    contentCol.addView(
        makeFooterButtonsRow(
            context = context,
            onImportClick = if (allowImportExport) {
                {
                    Dialogs.showImportJsonSourceDialog(
                        context = context,
                        title = "Import Gradients JSON",
                        folderType = AppStorageManager.JsonFolderType.GRADIENTS,
                        isNested = true,
                        fixedHeight = dialogH
                    ) { raw ->
                        runCatching {
                            val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                            when {
                                imported.gradients.isNotEmpty() -> {
                                    val g = imported.gradients.first()
                                    curType = g.type
                                    stops.clear()
                                    stops.addAll(g.stops.map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }.sortedBy { it.offset })
                                    val coords = if (g.startX != null && g.startY != null && g.endX != null && g.endY != null) {
                                        floatArrayOf(g.startX, g.startY, g.endX, g.endY)
                                    } else {
                                        defaultCoordsFor(g.type, g.angle)
                                    }
                                    sx = coords[0]
                                    sy = coords[1]
                                    ex = coords[2]
                                    ey = coords[3]
                                    selectedStopIdx = 0
                                    activePresetIdx = -1
                                    syncAll(fireLive = true)
                                    Toast.makeText(context, "Imported ${imported.gradients.size} gradient(s)", Toast.LENGTH_SHORT).show()
                                }
                                imported.colors.size >= 2 -> {
                                    stops.clear()
                                    val n = (imported.colors.size - 1).coerceAtLeast(1)
                                    imported.colors.forEachIndexed { idx, col ->
                                        stops.add(GradientStop(idx.toFloat() / n.toFloat(), col))
                                    }
                                    selectedStopIdx = 0
                                    syncAll(fireLive = true)
                                    Toast.makeText(context, "Imported gradient from ${imported.colors.size} colors", Toast.LENGTH_SHORT).show()
                                }
                                else -> {
                                    Toast.makeText(context, "No gradients found in JSON file", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }.onFailure {
                            Toast.makeText(context, "Invalid JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } else null,
            onExportClick = if (allowImportExport) {
                {
                    Dialogs.showExportGradientsSelectionDialog(
                        context = context,
                        activeGradient = buildCurrentGradient(),
                        isNested = true,
                        fixedHeight = dialogH
                    )
                }
            } else null,
            onCancelClick = { dialog.dismiss() },
            onOkClick = {
                committed = true
                onConfirm(buildCurrentGradient())
                dialog.dismiss()
            }
        )
    )

    dialog.setOnDismissListener {
        if (!committed) {
            onCancel?.invoke()
        }
    }

    syncAll(fireLive = false)
    dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, dialogH))
    configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
    dialog.show()
    dialog.window?.setLayout(dialogW, dialogH)
}

