package com.tzerone.tzphotoedit.ui

import com.tzerone.tzphotoedit.ui.ColorAndGradientDialogs.EyedropperSourceSpec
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

internal fun ColorAndGradientDialogs.showEyedropperDialogImpl(
        context: Context,
        project: ProjectState,
        initialColor: Int,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
    isNested: Boolean = false,
    nestedMatchHeight: Int? = null,
    onFinished: (() -> Unit)? = null,
    onConfirm: (Int) -> Unit
) {
    if (!isUiAlive(context)) {
        onFinished?.invoke()
        return
    }
    val bitmapsToRecycle = Collections.synchronizedSet(HashSet<Bitmap>())
    val appCtx = context.applicationContext
    val specs = ArrayList<EyedropperSourceSpec>()
    val visibleLayers = project.layers.filter { !it.hidden }

    if (visibleLayers.isNotEmpty()) {
        specs.add(
            EyedropperSourceSpec(
                thumbLoader = {
                    runCatching { PixelLabRenderer.renderProjectPreviewBitmap(appCtx, project, maxDim = 128) }
                        .getOrNull()?.also { bitmapsToRecycle.add(it) }
                },
                fullLoader = {
                    val compScale = min(1f, 2048f / max(project.width, project.height).coerceAtLeast(1))
                    val compW = (project.width * compScale).roundToInt().coerceAtLeast(64)
                    val compH = (project.height * compScale).roundToInt().coerceAtLeast(64)
                    runCatching {
                        PixelLabRenderer.exportToBitmap(appCtx, project, compW, compH, includeBackground = true)
                    }.recoverCatching {
                        val fbScale = min(1f, 1280f / max(project.width, project.height).coerceAtLeast(1))
                        val fw = (project.width * fbScale).roundToInt().coerceAtLeast(64)
                        val fh = (project.height * fbScale).roundToInt().coerceAtLeast(64)
                        PixelLabRenderer.exportToBitmap(appCtx, project, fw, fh, includeBackground = true)
                    }.getOrNull()?.also { bitmapsToRecycle.add(it) }
                }
            )
        )
    }

    specs.add(
        EyedropperSourceSpec(
            thumbLoader = {
                runCatching { PixelLabRenderer.renderProjectPreviewBitmap(appCtx, project.copy(layers = emptyList()), maxDim = 128) }
                    .getOrNull()?.also { bitmapsToRecycle.add(it) }
            },
            fullLoader = {
                runCatching {
                    PixelLabRenderer.renderBackgroundHighResBitmap(appCtx, project, 2048)
                }.recoverCatching {
                    PixelLabRenderer.renderBackgroundHighResBitmap(appCtx, project, 1280)
                }.getOrNull()?.also { bitmapsToRecycle.add(it) }
            }
        )
    )

    for (layer in visibleLayers) {
        specs.add(
            EyedropperSourceSpec(
                thumbLoader = {
                    runCatching { PixelLabRenderer.renderLayerPreviewBitmap(appCtx, layer, 128) }
                        .getOrNull()?.also { bitmapsToRecycle.add(it) }
                },
                fullLoader = {
                    runCatching { PixelLabRenderer.renderLayerHighResBitmap(appCtx, layer, 1600) }
                        .getOrNull()?.also { bitmapsToRecycle.add(it) }
                }
            )
        )
    }

    if (specs.isEmpty()) {
        onFinished?.invoke()
        Toast.makeText(context, "Nothing on canvas to sample", Toast.LENGTH_SHORT).show()
        return
    }

    val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
    val dialog = Dialog(context)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val dark = ThemeManager.isDark(context)
    val (dialogW, defaultH) = unifiedPopupSize(context)
    val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
    var sampledColor = initialColor
    val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
    contentCol.addView(makeUnifiedHeaderBar(context, "Eyedropper"), 0)

    // Top Sampled Color Preview Dot + Enable Toggle (matching tool enable switches)
    val previewDot = object : View(context) {
        private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = makeCheckerShader(context)
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 1).toFloat()
            color = ThemeManager.borderColor(dark)
        }
        override fun onDraw(canvas: Canvas) {
            val r = min(width, height) / 2f - strokePaint.strokeWidth
            val cx = width / 2f
            val cy = height / 2f
            canvas.drawCircle(cx, cy, r, checkerPaint)
            fillPaint.color = sampledColor
            canvas.drawCircle(cx, cy, r, fillPaint)
            canvas.drawCircle(cx, cy, r, strokePaint)
        }
    }.apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, 36), dp(context, 36)).apply {
            marginEnd = dp(context, 12)
        }
    }
    val swEyedropperEnable = SwitchMaterial(context).apply {
        isChecked = initialEnabled
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        ThemeManager.applySwitchTheme(this, dark)
    }
    val tvEnableStatus = TextView(context).apply {
        text = "Enabled : "
        textSize = 13f
        setTextColor(ThemeManager.textSecondary(dark))
    }
    val topPreviewHeader = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
        addView(previewDot)
        addView(tvEnableStatus)
        addView(swEyedropperEnable)
    }
    card.addView(topPreviewHeader)

    // Hex + Zoom Pill + Hand Tool Bar
    val infoBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            setColor(ThemeManager.panelSecondaryBg(dark))
            cornerRadius = dp(context, 6).toFloat()
            if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
        }
        setPadding(dp(context, 10), dp(context, 5), dp(context, 8), dp(context, 5))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 8) }
    }
    val tvSampledHex = TextView(context).apply {
        text = formatHexArgbText(sampledColor)
        textSize = 12f
        setTextColor(ThemeManager.textPrimary(dark))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(context, 6)
        }
    }
    val zoomPillBg = GradientDrawable().apply {
        setColor(ThemeManager.cardElevatedBg(dark))
        cornerRadius = dp(context, 14).toFloat()
        if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
    }
    val zoomPill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minimumWidth = dp(context, 32)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(context, 32)
        )
        setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
        background = zoomPillBg
    }
    val ivZoomIcon = ImageView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16))
        setImageResource(R.drawable.ic_zoom)
        setColorFilter(ThemeManager.textPrimary(dark))
    }
    val tvZoomPct = TextView(context).apply {
        text = "100%"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        setPadding(dp(context, 4), 0, 0, 0)
        visibility = View.GONE
    }
    zoomPill.addView(ivZoomIcon)
    zoomPill.addView(tvZoomPct)

    val handToolBg = GradientDrawable().apply {
        cornerRadius = dp(context, 10).toFloat()
    }
    val btnHandTool = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
            marginStart = dp(context, 6)
        }
        background = handToolBg
        setImageResource(R.drawable.ic_hand)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
        contentDescription = "Hand Tool"
    }

    infoBar.addView(tvSampledHex)
    infoBar.addView(zoomPill)
    infoBar.addView(btnHandTool)
    card.addView(infoBar)

    // Layer Thumbnails Strip
    val thumbStripBg = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        background = GradientDrawable().apply {
            setColor(if (dark) Color.parseColor("#141416") else Color.parseColor("#3B3B3B"))
            cornerRadius = dp(context, 6).toFloat()
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(context, 54)
        ).apply { bottomMargin = dp(context, 8) }
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(context, 6), dp(context, 5), dp(context, 6), dp(context, 5))
    }
    val thumbScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
    val thumbRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    thumbScroll.addView(thumbRow)
    thumbStripBg.addView(thumbScroll)
    card.addView(thumbStripBg)

    // Zoomable Canvas Sampling Box fills remaining vertical space in fixed container
    val canvasContainer = FrameLayout(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ).apply { bottomMargin = dp(context, 6) }
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#262626"))
            cornerRadius = dp(context, 6).toFloat()
            setStroke(dp(context, 1), ThemeManager.borderColor(dark))
        }
        clipToOutline = true
    }
    val canvasView = EyedropperCanvasView(context).apply {
        pickingEnabled = initialEnabled
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }
    canvasContainer.addView(canvasView)
    card.addView(canvasContainer)

    fun syncHandToolUi() {
        val active = canvasView.handToolEnabled
        if (active) {
            handToolBg.setColor(ThemeManager.accentPrimary(dark))
            handToolBg.setStroke(dp(context, 1), ThemeManager.accentBlue(dark))
            btnHandTool.setColorFilter(Color.WHITE)
            btnHandTool.alpha = 1f
        } else {
            handToolBg.setColor(ThemeManager.cardElevatedBg(dark))
            handToolBg.setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            btnHandTool.setColorFilter(ThemeManager.textPrimary(dark))
            btnHandTool.alpha = 0.85f
        }
        btnHandTool.invalidate()
    }
    fun syncEnableStatusUi(checked: Boolean) {
        previewDot.alpha = if (checked) 1f else 0.45f
        tvSampledHex.text = if (checked || onDisable == null) {
            formatHexArgbText(sampledColor)
        } else {
            "Disabled — tap OK to clear"
        }
    }
    syncHandToolUi()
    syncEnableStatusUi(initialEnabled)
    swEyedropperEnable.setOnCheckedChangeListener { _, checked ->
        canvasView.pickingEnabled = checked
        canvasView.invalidate()
        syncEnableStatusUi(checked)
    }
    btnHandTool.setOnClickListener {
        canvasView.handToolEnabled = !canvasView.handToolEnabled
        syncHandToolUi()
    }

    var selectedIdx = 0
    val thumbFrames = ArrayList<FrameLayout>()
    val thumbImageViews = ArrayList<ImageView>()

    fun refreshThumbBorders() {
        for (i in thumbFrames.indices) {
            val frame = thumbFrames[i]
            frame.background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B"))
                cornerRadius = dp(context, 4).toFloat()
                setStroke(
                    dp(context, if (i == selectedIdx) 2 else 1),
                    if (i == selectedIdx) Color.WHITE else Color.parseColor("#64748B")
                )
            }
        }
    }

    for (i in specs.indices) {
        val spec = specs[i]
        val frame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)).apply {
                marginEnd = dp(context, 6)
            }
            setPadding(dp(context, 2), dp(context, 2), dp(context, 2), dp(context, 2))
        }
        val iv = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        frame.addView(iv)
        thumbImageViews.add(iv)
        frame.setOnClickListener {
            if (i == selectedIdx) return@setOnClickListener
            selectedIdx = i
            refreshThumbBorders()
            val reqIdx = i
            RenderCacheManager.renderExecutor.execute {
                try {
                    if (dismissed.get()) return@execute
                    val full = spec.getOrLoadFull() ?: return@execute
                    canvasView.post {
                        if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && selectedIdx == reqIdx && !full.isRecycled) {
                            canvasView.setTargetBitmap(full)
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }
        thumbFrames.add(frame)
        thumbRow.addView(frame)

        RenderCacheManager.renderExecutor.execute {
            try {
                if (dismissed.get()) return@execute
                val tb = spec.thumbLoader()?.also { spec.thumbBmp = it } ?: return@execute
                iv.post {
                    if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && !tb.isRecycled) {
                        iv.setImageBitmap(tb)
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
    refreshThumbBorders()

    canvasView.onColorSampled = { col ->
        sampledColor = col
        previewDot.invalidate()
        if (swEyedropperEnable.isChecked || onDisable == null) {
            tvSampledHex.text = formatHexArgbText(col)
        }
    }
    canvasView.onSampleCommitted = { col ->
        sampledColor = col
        previewDot.invalidate()
        if (!swEyedropperEnable.isChecked) {
            swEyedropperEnable.isChecked = true
        }
        onConfirm(col)
        dialog.dismiss()
    }
    canvasView.onZoomStateChanged = { zoom ->
        val pct = (zoom * 100f).roundToInt()
        if (pct > 101) {
            tvZoomPct.text = "$pct%"
            tvZoomPct.visibility = View.VISIBLE
            zoomPillBg.setColor(ThemeManager.accentPrimary(dark))
            ivZoomIcon.setColorFilter(Color.WHITE)
            tvZoomPct.setTextColor(Color.WHITE)
        } else {
            tvZoomPct.text = "100%"
            tvZoomPct.visibility = View.GONE
            zoomPillBg.setColor(ThemeManager.cardElevatedBg(dark))
            ivZoomIcon.setColorFilter(ThemeManager.textPrimary(dark))
            tvZoomPct.setTextColor(ThemeManager.textPrimary(dark))
        }
        zoomPill.invalidate()
    }
    zoomPill.setOnClickListener {
        canvasView.cycleZoom()
    }
    zoomPill.setOnLongClickListener {
        canvasView.resetZoom()
        true
    }

    // Load initial full-res sampling bitmap asynchronously
    RenderCacheManager.renderExecutor.execute {
        try {
            if (dismissed.get()) return@execute
            val initBmp = specs[0].getOrLoadFull() ?: return@execute
            canvasView.post {
                if (!dismissed.get() && isUiAlive(context) && dialog.isShowing && selectedIdx == 0 && !initBmp.isRecycled) {
                    canvasView.setTargetBitmap(initBmp)
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }

    // Bottom CANCEL / OK row (matching Unified 54dp footer bar)
    contentCol.addView(
        makeFooterButtonsRow(
            context = context,
            onCancelClick = { dialog.dismiss() },
            onOkClick = {
                val effectiveEnabled = swEyedropperEnable.isChecked || onDisable == null
                EyedropperStateLogic.commitDialogChoice(
                    isEnabled = effectiveEnabled,
                    sampledColor = sampledColor,
                    onApplyColor = onConfirm,
                    onDisable = onDisable
                )
                dialog.dismiss()
            }
        )
    )

    lateinit var dialogRoot: FrameLayout
    val loupeOverlay = object : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvasView.drawExternalLoupeOverlay(canvas, dialogRoot)
        }
    }.apply {
        isClickable = false
        isFocusable = false
    }
    dialogRoot = FrameLayout(context).apply {
        clipChildren = false
        clipToPadding = false
    }
    dialogRoot.addView(
        rootFrame,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    )
    canvasView.onLoupeOverlayInvalidated = { loupeOverlay.invalidate() }
    dialogRoot.addView(
        loupeOverlay,
        FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    )

    dialog.setOnDismissListener {
        dismissed.set(true)
        canvasView.clearTargetBitmap()
        for (iv in thumbImageViews) {
            iv.setImageDrawable(null)
        }
        synchronized(bitmapsToRecycle) {
            for (b in bitmapsToRecycle) {
                if (!b.isRecycled) b.recycle()
            }
            bitmapsToRecycle.clear()
        }
        onFinished?.invoke()
    }

    dialog.setContentView(dialogRoot, ViewGroup.LayoutParams(dialogW, dialogH))
    configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
    dialog.show()
    dialog.window?.setLayout(dialogW, dialogH)
}

// =========================================================================
// 4. Visual Gradient Editor Dialog (Presets, Handles, Stops, 6 Action Buttons)
// =========================================================================

