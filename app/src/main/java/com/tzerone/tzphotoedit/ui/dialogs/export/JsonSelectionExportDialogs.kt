package com.tzerone.tzphotoedit.ui.dialogs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.AdvanceImageResampler
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.model.AdvanceSizeSettings
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ExportAndSizeDialogs.makeSelectionBadgeImpl(context: Context, dark: Boolean, selected: Boolean): TextView {
    val sz = DialogUiHelpers.dp(context, 24)
    return TextView(context).apply {
        text = if (selected) "✓" else ""
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
            marginStart = DialogUiHelpers.dp(context, 10)
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (selected) {
                setColor(ThemeManager.accentPrimary(dark))
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(DialogUiHelpers.dp(context, 2), ThemeManager.borderColor(dark))
            }
        }
    }
}

internal fun ExportAndSizeDialogs.updateSelectionBadgeImpl(context: Context, badge: TextView, dark: Boolean, selected: Boolean) {
    badge.text = if (selected) "✓" else ""
    badge.background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        if (selected) {
            setColor(ThemeManager.accentPrimary(dark))
        } else {
            setColor(Color.TRANSPARENT)
            setStroke(DialogUiHelpers.dp(context, 2), ThemeManager.borderColor(dark))
        }
    }
}

internal fun ExportAndSizeDialogs.styleSelectableCardImpl(context: Context, card: LinearLayout, dark: Boolean, selected: Boolean) {
    card.background = GradientDrawable().apply {
        setColor(if (selected) ThemeManager.accentSoftBg(dark) else ThemeManager.cardElevatedBg(dark))
        cornerRadius = DialogUiHelpers.dp(context, 10).toFloat()
        setStroke(
            DialogUiHelpers.dp(context, if (selected) 2 else 1),
            if (selected) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
        )
    }
}

internal fun ExportAndSizeDialogs.showExportColorsSelectionDialogImpl(
        context: Context,
        activeColor: Int?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val candidates = ArrayList<Int>().apply {
        if (activeColor != null) add(activeColor)
        for (c in JsonPresetCodec.loadCustomColors(context)) {
            if (!contains(c)) add(c)
        }
        if (isEmpty()) {
            addAll(AppDefaults.defaultColors.take(8))
        }
    }

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (candidates.isNotEmpty()) add(0)
    }

    val targetHeight = fixedHeight ?: ThemeManager.standardPopupDialogHeight(context)
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    topBar.addView(TextView(context).apply {
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.COLORS.folderName}/\nEach color saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == candidates.size) "NONE" else "ALL"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.accentPrimary(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
    }
    topBar.addView(btnToggleAll)
    root.addView(topBar)

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listCol)
    root.addView(scroll)

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(candidates.size)
    lateinit var syncSelectionUi: () -> Unit

    for ((idx, col) in candidates.withIndex()) {
        val isActive = (idx == 0 && activeColor != null && col == activeColor)
        val hex = JsonPresetCodec.colorToHex(col)
        val a = Color.alpha(col)
        val r = Color.red(col)
        val g = Color.green(col)
        val b = Color.blue(col)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val swatch = object : View(context) {
            private val checker = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(context) }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col }
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dpPx(1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            override fun onDraw(canvas: Canvas) {
                val rad = min(width, height) / 2f - stroke.strokeWidth
                val cx = width / 2f
                val cy = height / 2f
                canvas.drawCircle(cx, cy, rad, checker)
                canvas.drawCircle(cx, cy, rad, fill)
                canvas.drawCircle(cx, cy, rad, stroke)
            }
        }.apply {
            val sz = dpPx(36)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dpPx(10) }
        }
        card.addView(swatch)

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(context).apply {
            text = if (isActive) "$hex (Active)" else hex
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        infoCol.addView(TextView(context).apply {
            text = "RGBA($r, $g, $b, $a) • color_${hex.removePrefix("#")}.json"
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)

        val badge = makeSelectionBadge(context, dark, selectedIndices.contains(idx))
        card.addView(badge)
        styleSelectableCard(context, card, dark, selectedIndices.contains(idx))
        card.setOnClickListener {
            if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
            syncSelectionUi()
        }
        cardRefs.add(card to badge)
        listCol.addView(card)
    }

    val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
    val mainHandler = Handler(Looper.getMainLooper())
    val appCtx = context.applicationContext

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosen = selectedIndices.sorted().map { candidates[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 color first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val hexClean = JsonPresetCodec.colorToHex(single).removePrefix("#")
                val content = JsonPresetCodec.exportSingleColorJson(single)
                val base = "color_$hexClean"
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.COLORS,
                            base,
                            content
                        )
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
                safExporter("$base.json", content)
            })
        }
        add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
            d.dismiss()
        })
        add(ThemeManager.PopupFooterAction("EXPORT (${selectedIndices.size})", ThemeManager.accentPrimary(dark)) { d ->
            val chosen = selectedIndices.sorted().map { candidates[it] }
            if (chosen.isEmpty()) {
                Toast.makeText(context, "Select at least 1 color", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosen.map { col ->
                val hexClean = JsonPresetCodec.colorToHex(col).removePrefix("#")
                "color_$hexClean" to JsonPresetCodec.exportSingleColorJson(col)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.COLORS,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/Colors/",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) onExported?.invoke(saved)
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        })
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Colors JSON",
        isNested = isNested,
        fixedHeight = targetHeight,
        scrollableFixedBody = false,
        footerActions = actions
    ) { body, _ ->
        body.addView(root)
    }

    val exportBtn = (0 until scaffold.footerRow.childCount)
        .map { scaffold.footerRow.getChildAt(it) }
        .filterIsInstance<TextView>()
        .lastOrNull()

    syncSelectionUi = {
        cardRefs.forEachIndexed { idx, (card, badge) ->
            val sel = selectedIndices.contains(idx)
            styleSelectableCard(context, card, dark, sel)
            updateSelectionBadge(context, badge, dark, sel)
        }
        btnToggleAll.text = if (selectedIndices.size == candidates.size && candidates.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == candidates.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in candidates.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}

internal fun ExportAndSizeDialogs.showExportGradientsSelectionDialogImpl(
        context: Context,
        activeGradient: GradientFill?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val seenSignatures = HashSet<String>()
    val candidates = ArrayList<GradientFill>().apply {
        if (activeGradient != null) {
            seenSignatures.add(JsonPresetCodec.gradToWebJson(activeGradient).toString())
            add(activeGradient)
        }
        for (g in JsonPresetCodec.loadCustomGradients(context)) {
            val sig = JsonPresetCodec.gradToWebJson(g).toString()
            if (seenSignatures.add(sig)) add(g)
        }
        if (isEmpty()) {
            for (g in AppDefaults.defaultGradients.take(6)) {
                val sig = JsonPresetCodec.gradToWebJson(g).toString()
                if (seenSignatures.add(sig)) add(g)
            }
        }
    }

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (candidates.isNotEmpty()) add(0)
    }

    val targetHeight = fixedHeight ?: ThemeManager.standardPopupDialogHeight(context)
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    topBar.addView(TextView(context).apply {
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.GRADIENTS.folderName}/\nEach gradient saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == candidates.size) "NONE" else "ALL"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.accentPrimary(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
    }
    topBar.addView(btnToggleAll)
    root.addView(topBar)

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listCol)
    root.addView(scroll)

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(candidates.size)
    lateinit var syncSelectionUi: () -> Unit

    fun buildGradBaseName(grad: GradientFill, idx: Int): String {
        val firstHex = grad.stops.firstOrNull()?.color?.let { JsonPresetCodec.colorToHex(it).removePrefix("#") } ?: "000000"
        val lastHex = grad.stops.lastOrNull()?.color?.let { JsonPresetCodec.colorToHex(it).removePrefix("#") } ?: "FFFFFF"
        return "grad_${firstHex}_${lastHex}_${idx + 1}"
    }

    for ((idx, grad) in candidates.withIndex()) {
        val isActive = (idx == 0 && activeGradient != null)
        val sortedStops = grad.stops.sortedBy { it.offset }.ifEmpty { GradientFill().stops }
        val cols = if (sortedStops.size >= 2) sortedStops.map { it.color }.toIntArray() else intArrayOf(sortedStops[0].color, sortedStops[0].color)
        val pos = if (sortedStops.size >= 2) sortedStops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray() else floatArrayOf(0f, 1f)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val swatch = object : View(context) {
            private val checker = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(context) }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dpPx(1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat().coerceAtLeast(1f)
                val h = height.toFloat().coerceAtLeast(1f)
                val rad = min(w, h) / 2f - stroke.strokeWidth
                val cx = w / 2f
                val cy = h / 2f
                val sx = grad.startX
                val sy = grad.startY
                val ex = grad.endX
                val ey = grad.endY
                val x0: Float
                val y0: Float
                val x1: Float
                val y1: Float
                if (sx != null && sy != null && ex != null && ey != null) {
                    x0 = sx * w
                    y0 = sy * h
                    x1 = ex * w
                    y1 = ey * h
                } else if (grad.type == GradientDirection.RADIAL) {
                    x0 = cx; y0 = cy; x1 = cx + rad; y1 = cy
                } else {
                    val aRad = Math.toRadians(grad.angle.toDouble())
                    val dx = cos(aRad).toFloat()
                    val dy = sin(aRad).toFloat()
                    x0 = cx - dx * rad
                    y0 = cy - dy * rad
                    x1 = cx + dx * rad
                    y1 = cy + dy * rad
                }
                fill.shader = if (grad.type == GradientDirection.RADIAL) {
                    val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
                    RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
                } else {
                    LinearGradient(x0, y0, x1, y1, cols, pos, Shader.TileMode.CLAMP)
                }
                canvas.drawCircle(cx, cy, rad, checker)
                canvas.drawCircle(cx, cy, rad, fill)
                fill.shader = null
                canvas.drawCircle(cx, cy, rad, stroke)
            }
        }.apply {
            val sz = dpPx(36)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dpPx(10) }
        }
        card.addView(swatch)

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val typeTitle = if (grad.type == GradientDirection.RADIAL) "Radial Gradient" else "Linear Gradient (${grad.angle.roundToInt()}°)"
        infoCol.addView(TextView(context).apply {
            text = if (isActive) "$typeTitle (Active)" else typeTitle
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val stopsLabel = sortedStops.take(3).joinToString(" → ") { JsonPresetCodec.colorToHex(it.color) } +
            if (sortedStops.size > 3) " (+${sortedStops.size - 3})" else ""
        infoCol.addView(TextView(context).apply {
            text = "${sortedStops.size} stops • $stopsLabel"
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)

        val badge = makeSelectionBadge(context, dark, selectedIndices.contains(idx))
        card.addView(badge)
        styleSelectableCard(context, card, dark, selectedIndices.contains(idx))
        card.setOnClickListener {
            if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
            syncSelectionUi()
        }
        cardRefs.add(card to badge)
        listCol.addView(card)
    }

    val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
    val mainHandler = Handler(Looper.getMainLooper())
    val appCtx = context.applicationContext

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosenIdx = selectedIndices.sorted()
                if (chosenIdx.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosenIdx.isEmpty()) "Select 1 gradient first" else "Tap EXPORT to save ${chosenIdx.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val idx = chosenIdx.first()
                val single = candidates[idx]
                val content = JsonPresetCodec.exportSingleGradientJson(single)
                val base = buildGradBaseName(single, idx)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.GRADIENTS,
                            base,
                            content
                        )
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
                safExporter("$base.json", content)
            })
        }
        add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
            d.dismiss()
        })
        add(ThemeManager.PopupFooterAction("EXPORT (${selectedIndices.size})", ThemeManager.accentPrimary(dark)) { d ->
            val chosenIdx = selectedIndices.sorted()
            if (chosenIdx.isEmpty()) {
                Toast.makeText(context, "Select at least 1 gradient", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val grad = candidates[idx]
                buildGradBaseName(grad, idx) to JsonPresetCodec.exportSingleGradientJson(grad)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.GRADIENTS,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/Gradients/",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) onExported?.invoke(saved)
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        })
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Gradients JSON",
        isNested = isNested,
        fixedHeight = targetHeight,
        scrollableFixedBody = false,
        footerActions = actions
    ) { body, _ ->
        body.addView(root)
    }

    val exportBtn = (0 until scaffold.footerRow.childCount)
        .map { scaffold.footerRow.getChildAt(it) }
        .filterIsInstance<TextView>()
        .lastOrNull()

    syncSelectionUi = {
        cardRefs.forEachIndexed { idx, (card, badge) ->
            val sel = selectedIndices.contains(idx)
            styleSelectableCard(context, card, dark, sel)
            updateSelectionBadge(context, badge, dark, sel)
        }
        btnToggleAll.text = if (selectedIndices.size == candidates.size && candidates.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == candidates.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in candidates.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}

internal fun ExportAndSizeDialogs.showExportTextStylesSelectionDialogImpl(
        context: Context,
        styles: List<SavedTextStyle>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
    fixedHeight: Int? = null,
    onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    if (styles.isEmpty()) {
        Toast.makeText(context, "No styles in My Styles to export", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (preselectedIds.isNotEmpty()) {
            styles.forEachIndexed { idx, st ->
                if (preselectedIds.contains(st.id)) add(idx)
            }
        }
        if (isEmpty()) {
            for (i in styles.indices) add(i)
        }
    }

    val targetHeight = fixedHeight ?: ThemeManager.standardPopupDialogHeight(context)
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    topBar.addView(TextView(context).apply {
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.TEXT_STYLES.folderName}/\nEach style saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == styles.size) "NONE" else "ALL"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.accentPrimary(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
    }
    topBar.addView(btnToggleAll)
    root.addView(topBar)

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listCol)
    root.addView(scroll)

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(styles.size)
    val sampleCache = ConcurrentHashMap<String, Bitmap>()
    val dismissed = AtomicBoolean(false)
    lateinit var syncSelectionUi: () -> Unit

    val previewW = 160
    val previewH = 80
    val appCtx = context.applicationContext

    fun renderStyleMiniBitmap(key: String, st: SavedTextStyle): Bitmap? {
        sampleCache[key]?.let { if (!it.isRecycled) return it }
        if (dismissed.get()) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            var fitLayer = st.applyTo(
                TextLayer(
                    id = st.id,
                    name = "Aa",
                    x = previewW / 2f,
                    y = previewH / 2f,
                    text = "Aa",
                    fontSize = 36f
                )
            )
            var (nw, nh) = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
            val availW = (previewW - 20f).coerceAtLeast(48f)
            val availH = (previewH - 16f).coerceAtLeast(28f)
            if (nw > availW || nh > availH) {
                val fitScale = min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(14f))
                val measured = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                nw = measured.first
                nh = measured.second
            }
            val previewProj = ProjectState(
                id = "sty_exp_preview",
                width = previewW,
                height = previewH,
                effects = EffectsState(vignetteEnabled = false),
                layers = listOf(fitLayer.copy(width = nw, height = nh))
            )
            PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
            if (dismissed.get()) {
                if (!bmp.isRecycled) bmp.recycle()
                null
            } else {
                sampleCache[key] = bmp
                bmp
            }
        }.getOrNull()
    }

    for ((idx, st) in styles.withIndex()) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val previewFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(66), dpPx(38)).apply { marginEnd = dpPx(10) }
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dpPx(6).toFloat()
                setStroke(dpPx(1), ThemeManager.borderColor(dark))
            }
        }
        val cacheKey = "${st.id}_${idx}_${st.hashCode()}"
        val ivPreview = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            tag = cacheKey
        }
        previewFrame.addView(ivPreview)
        card.addView(previewFrame)

        RenderCacheManager.renderExecutor.execute {
            try {
                if (dismissed.get()) return@execute
                val bmp = renderStyleMiniBitmap(cacheKey, st) ?: return@execute
                ivPreview.post {
                    if (!dismissed.get() && ivPreview.tag == cacheKey && !bmp.isRecycled) {
                        ivPreview.setImageBitmap(bmp)
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val styleTitle = "Text Style ${idx + 1}"
        infoCol.addView(TextView(context).apply {
            text = styleTitle
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tags = ArrayList<String>(4).apply {
            if (st.fontName.isNotBlank()) add(st.fontName.substringAfterLast('/'))
            if (st.stroke.enabled) add("Stroke")
            if (st.shadow.enabled) add("Shadow")
            if (st.threeD.enabled) add("3D")
        }
        infoCol.addView(TextView(context).apply {
            text = tags.joinToString(" • ").ifBlank { "Custom style" }
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)

        val badge = makeSelectionBadge(context, dark, selectedIndices.contains(idx))
        card.addView(badge)
        styleSelectableCard(context, card, dark, selectedIndices.contains(idx))
        card.setOnClickListener {
            if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
            syncSelectionUi()
        }
        cardRefs.add(card to badge)
        listCol.addView(card)
    }

    val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
    val mainHandler = Handler(Looper.getMainLooper())

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosen = selectedIndices.sorted().map { styles[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 style first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val singleNum = (styles.indexOf(single).takeIf { it >= 0 } ?: 0) + 1
                val base = AppStorageManager.sanitizeFileName("tz_style_$singleNum", "tz_style")
                val content = JsonPresetCodec.exportSingleStyleJson(single)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.TEXT_STYLES,
                            base,
                            content
                        )
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
                safExporter("$base.json", content)
            })
        }
        add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
            d.dismiss()
        })
        add(ThemeManager.PopupFooterAction("EXPORT (${selectedIndices.size})", ThemeManager.accentPrimary(dark)) { d ->
            val chosenIdx = selectedIndices.sorted()
            if (chosenIdx.isEmpty()) {
                Toast.makeText(context, "Select at least 1 style", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val st = styles[idx]
                val rawBase = "tz_style_${idx + 1}"
                rawBase to JsonPresetCodec.exportSingleStyleJson(st)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.TEXT_STYLES,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/My Text Styles/",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) onExported?.invoke(saved)
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        })
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Text Styles JSON",
        isNested = isNested,
        fixedHeight = targetHeight,
        scrollableFixedBody = false,
        footerActions = actions
    ) { body, _ ->
        body.addView(root)
    }

    val exportBtn = (0 until scaffold.footerRow.childCount)
        .map { scaffold.footerRow.getChildAt(it) }
        .filterIsInstance<TextView>()
        .lastOrNull()

    syncSelectionUi = {
        cardRefs.forEachIndexed { idx, (card, badge) ->
            val sel = selectedIndices.contains(idx)
            styleSelectableCard(context, card, dark, sel)
            updateSelectionBadge(context, badge, dark, sel)
        }
        btnToggleAll.text = if (selectedIndices.size == styles.size && styles.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == styles.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in styles.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    scaffold.dialog.setOnDismissListener {
        dismissed.set(true)
        sampleCache.clear()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}

internal fun ExportAndSizeDialogs.showExportShapeTemplatesSelectionDialogImpl(
    context: Context,
    templates: List<com.tzerone.tzphotoedit.model.SavedShapeTemplate>,
    preselectedIds: Set<String> = emptySet(),
    isNested: Boolean = true,
    fixedHeight: Int? = null,
    onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    if (templates.isEmpty()) {
        Toast.makeText(context, "No shape templates in My Templates to export", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (preselectedIds.isNotEmpty()) {
            templates.forEachIndexed { idx, tpl ->
                if (preselectedIds.contains(tpl.id)) add(idx)
            }
        }
        if (isEmpty()) {
            for (i in templates.indices) add(i)
        }
    }

    val targetHeight = fixedHeight ?: ThemeManager.standardPopupDialogHeight(context)
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    topBar.addView(TextView(context).apply {
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.SHAPE_TEMPLATES.folderName}/\nEach template saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == templates.size) "NONE" else "ALL"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.accentPrimary(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
    }
    topBar.addView(btnToggleAll)
    root.addView(topBar)

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listCol)
    root.addView(scroll)

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(templates.size)
    val sampleCache = ConcurrentHashMap<String, Bitmap>()
    val dismissed = AtomicBoolean(false)
    lateinit var syncSelectionUi: () -> Unit

    val previewW = 160
    val previewH = 100
    val appCtx = context.applicationContext

    fun renderTemplateMiniBitmap(key: String, tpl: com.tzerone.tzphotoedit.model.SavedShapeTemplate): Bitmap? {
        sampleCache[key]?.let { if (!it.isRecycled) return it }
        if (dismissed.get()) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val availW = (previewW - 22f).coerceAtLeast(36f)
            val availH = (previewH - 18f).coerceAtLeast(36f)
            val fitScale = min(availW / tpl.width.coerceAtLeast(1f), availH / tpl.height.coerceAtLeast(1f))
            val previewLayers = if (tpl.isGroupedTemplate) {
                val cx = previewW / 2f
                val cy = previewH / 2f
                tpl.groupShapes.mapIndexed { idx, item ->
                    item.toNewShapeLayer(
                        x = cx + item.relX * fitScale,
                        y = cy + item.relY * fitScale,
                        id = "exp_${tpl.id}_$idx"
                    ).copy(
                        width = (item.width * fitScale).coerceAtLeast(8f),
                        height = (item.height * fitScale).coerceAtLeast(8f),
                        rotation = item.rotation
                    )
                }
            } else {
                val rawLayer = tpl.toNewShapeLayer(previewW / 2f, previewH / 2f, id = "exp_${tpl.id}")
                listOf(
                    rawLayer.copy(
                        width = (rawLayer.width * fitScale).coerceAtLeast(20f),
                        height = (rawLayer.height * fitScale).coerceAtLeast(20f),
                        rotation = 0f
                    )
                )
            }
            val previewProj = ProjectState(
                id = "shp_exp_preview",
                width = previewW,
                height = previewH,
                effects = EffectsState(vignetteEnabled = false),
                layers = previewLayers
            )
            PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
            if (dismissed.get()) {
                if (!bmp.isRecycled) bmp.recycle()
                null
            } else {
                sampleCache[key] = bmp
                bmp
            }
        }.getOrNull()
    }

    for ((idx, tpl) in templates.withIndex()) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val previewFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(66), dpPx(42)).apply { marginEnd = dpPx(10) }
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dpPx(6).toFloat()
                setStroke(dpPx(1), ThemeManager.borderColor(dark))
            }
        }
        val cacheKey = "${tpl.id}_${idx}_${tpl.hashCode()}"
        val ivPreview = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            tag = cacheKey
        }
        previewFrame.addView(ivPreview)
        card.addView(previewFrame)

        RenderCacheManager.renderExecutor.execute {
            try {
                if (dismissed.get()) return@execute
                val bmp = renderTemplateMiniBitmap(cacheKey, tpl) ?: return@execute
                ivPreview.post {
                    if (!dismissed.get() && ivPreview.tag == cacheKey && !bmp.isRecycled) {
                        ivPreview.setImageBitmap(bmp)
                    }
                }
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleText = tpl.name.ifBlank { "Shape Template ${idx + 1}" }
        infoCol.addView(TextView(context).apply {
            text = titleText
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tags = ArrayList<String>(4).apply {
            add(tpl.shapeLabel.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
            if (tpl.stroke.enabled) add("Stroke")
            if (tpl.shadow.enabled) add("Shadow")
            if (tpl.threeD.enabled) add("3D")
        }
        infoCol.addView(TextView(context).apply {
            text = tags.joinToString(" • ").ifBlank { "Custom shape" }
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)

        val badge = makeSelectionBadge(context, dark, selectedIndices.contains(idx))
        card.addView(badge)
        styleSelectableCard(context, card, dark, selectedIndices.contains(idx))
        card.setOnClickListener {
            if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
            syncSelectionUi()
        }
        cardRefs.add(card to badge)
        listCol.addView(card)
    }

    val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
    val mainHandler = Handler(Looper.getMainLooper())

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosen = selectedIndices.sorted().map { templates[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 template first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val singleNum = (templates.indexOf(single).takeIf { it >= 0 } ?: 0) + 1
                val base = AppStorageManager.sanitizeFileName("tz_shape_template_$singleNum", "tz_shape_template")
                val content = com.tzerone.tzphotoedit.model.ShapeTemplateCodec.exportSingleTemplateJson(single)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
                            base,
                            content
                        )
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
                safExporter("$base.json", content)
            })
        }
        add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
            d.dismiss()
        })
        add(ThemeManager.PopupFooterAction("EXPORT (${selectedIndices.size})", ThemeManager.accentPrimary(dark)) { d ->
            val chosenIdx = selectedIndices.sorted()
            if (chosenIdx.isEmpty()) {
                Toast.makeText(context, "Select at least 1 template", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val tpl = templates[idx]
                val rawBase = "tz_shape_template_${idx + 1}"
                rawBase to com.tzerone.tzphotoedit.model.ShapeTemplateCodec.exportSingleTemplateJson(tpl)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/My Shape Templates/",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) onExported?.invoke(saved)
                    }
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        })
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Shape Templates JSON",
        isNested = isNested,
        fixedHeight = targetHeight,
        scrollableFixedBody = false,
        footerActions = actions
    ) { body, _ ->
        body.addView(root)
    }

    val exportBtn = (0 until scaffold.footerRow.childCount)
        .map { scaffold.footerRow.getChildAt(it) }
        .filterIsInstance<TextView>()
        .lastOrNull()

    syncSelectionUi = {
        cardRefs.forEachIndexed { idx, (card, badge) ->
            val sel = selectedIndices.contains(idx)
            styleSelectableCard(context, card, dark, sel)
            updateSelectionBadge(context, badge, dark, sel)
        }
        btnToggleAll.text = if (selectedIndices.size == templates.size && templates.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == templates.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in templates.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    scaffold.dialog.setOnDismissListener {
        dismissed.set(true)
        sampleCache.clear()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}
