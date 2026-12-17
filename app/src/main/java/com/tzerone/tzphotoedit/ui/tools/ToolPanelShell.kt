package com.tzerone.tzphotoedit.ui.tools

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import java.util.WeakHashMap

internal data class PinnedSlotBinding(val slot: LinearLayout, val scroll: ConditionalScrollView)

internal val pinnedSlotMap = WeakHashMap<LinearLayout, PinnedSlotBinding>()

internal interface ToolPanelHost {
    val context: Context
    val canvasStage: CanvasStageView
    val activeToolId: String?
    val snapshotBeforeEdit: ProjectState?
    var lastEyedropperColor: Int
    var cropFeatureEnabled: Boolean
    var cropStraightenBarOpen: Boolean
    var warpControlMode: String
    var cutoutSubPanel: String
    var cutoutModifyTab: String
    var retouchControlMode: String
    var drawEraserMode: Boolean
    var cutoutOpSyncHook: (() -> Unit)?

    fun getProject(): ProjectState
    fun getSelectedLayer(): CanvasLayer?
    fun getSelectedLayerIds(): Set<String>
    fun getTargetLayers(): List<CanvasLayer>
    fun onSelectLayerIds(ids: Set<String>)
    fun onOpenAddArtboardDialog()
    fun pushHistory(state: ProjectState)
    fun updateProjectLive(state: ProjectState)
    fun updateSelectedLayerLive(layer: CanvasLayer)
    fun updateTargetLayersLive(transform: (CanvasLayer) -> CanvasLayer)
    fun addLayer(layer: CanvasLayer)
    fun addLayerKeepSelection(layer: CanvasLayer)
    fun onPickBgImage()
    fun onPickBgPresetImage()
    fun onPickTextureImage()
    fun onPickPaletteAnalyzeImage(onPicked: (String) -> Unit)
    fun onRestoreSelection(id: String?)
    fun openTool(
        toolId: String,
        title: String,
        snapshotOverride: ProjectState? = null,
        selectedIdOverride: String? = null
    )
    fun refreshActiveTool()
    fun commitCurrentTool()
    fun cancelCurrentTool()
    fun syncCutoutHudVisuals()
    fun cancelHideBrushPreview()
    fun scheduleHideBrushPreview()
    fun bindScrollMemory(key: String, hs: HorizontalScrollView)
    fun getPanelView(): View
    fun getCutoutMenuScroll(): ScrollView? = null
    fun getCutoutMenuCard(): LinearLayout? = null
    fun animateBodyFade()
}

internal class SliderControl(val setValue: (Int) -> Unit)

internal fun ToolPanelHost.isDark(): Boolean = ThemeManager.isDark(context)
internal fun ToolPanelHost.tealColor(): Int = ThemeManager.accentPrimary(isDark())
internal fun ToolPanelHost.accentBlue(): Int = ThemeManager.accentBlue(isDark())
internal fun ToolPanelHost.sheetBg(): Int = ThemeManager.sheetBg(isDark())
internal fun ToolPanelHost.sageColBg(): Int = ThemeManager.actionColBg(isDark())
internal fun ToolPanelHost.sageDivider(): Int = ThemeManager.actionColDivider(isDark())
internal fun ToolPanelHost.dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

internal class ConditionalScrollView(
    ctx: Context,
    private val preferCenter: Boolean = true
) : ScrollView(ctx) {
    var canScrollVerticallyNow: Boolean = false

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        return if (canScrollVerticallyNow) super.onInterceptTouchEvent(ev) else false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!canScrollVerticallyNow && ev.actionMasked == MotionEvent.ACTION_UP) {
            performClick()
        }
        return if (canScrollVerticallyNow) super.onTouchEvent(ev) else true
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        updateScrollability()
    }

    fun updateScrollability() {
        val child = getChildAt(0) as? LinearLayout ?: return
        val h = height
        if (h <= 0) return
        var contentH = child.paddingTop + child.paddingBottom
        for (i in 0 until child.childCount) {
            val c = child.getChildAt(i)
            if (c.visibility != View.GONE) {
                val lp = c.layoutParams as? LinearLayout.LayoutParams
                val ch = if (c.measuredHeight > 0) {
                    c.measuredHeight
                } else {
                    c.measure(
                        MeasureSpec.makeMeasureSpec((width - paddingLeft - paddingRight).coerceAtLeast(1), MeasureSpec.AT_MOST),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
                    )
                    c.measuredHeight
                }
                contentH += ch + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
            }
        }
        val overflow = contentH > h + 2
        val desiredGravity = if (overflow) Gravity.TOP else if (preferCenter) Gravity.CENTER_VERTICAL else Gravity.TOP
        if (child.gravity != desiredGravity) {
            child.gravity = desiredGravity
        }
        if (overflow != canScrollVerticallyNow) {
            canScrollVerticallyNow = overflow
            isVerticalScrollBarEnabled = overflow
            overScrollMode = if (overflow) View.OVER_SCROLL_IF_CONTENT_SCROLLS else View.OVER_SCROLL_NEVER
            if (!overflow && scrollY != 0) scrollTo(0, 0)
        }
    }
}

internal fun ToolPanelHost.refreshPanelScroll(anchor: View?) {
    var cur: View? = anchor
    while (cur != null) {
        val binding = (cur as? LinearLayout)?.let { pinnedSlotMap[it] }
        if (binding != null) {
            val sc = binding.scroll
            sc.post {
                sc.updateScrollability()
            }
            return
        }
        if (cur is ConditionalScrollView) {
            val sc = cur
            sc.post { sc.updateScrollability() }
            return
        }
        cur = cur.parent as? View
    }
}

internal fun ToolPanelHost.buildPopupShell(
    body: LinearLayout,
    centerVertically: Boolean = true,
    showActionCol: Boolean = true,
    onReset: (() -> Unit)? = null,
    buildLeft: (LinearLayout) -> Unit
) {
    val outer = object : LinearLayout(context) {
        override fun dispatchSetPressed(pressed: Boolean) {
            // Prevent empty-space taps in popup shell from flickering child card drawables
        }
    }.apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(sheetBg())
    }

    val leftPane = object : LinearLayout(context) {
        override fun dispatchSetPressed(pressed: Boolean) {}
    }.apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
    }

    val scroll = ConditionalScrollView(context, centerVertically).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }

    val leftCol = object : LinearLayout(context) {
        override fun dispatchSetPressed(pressed: Boolean) {}
    }.apply {
        orientation = LinearLayout.VERTICAL
        gravity = if (centerVertically) Gravity.CENTER_VERTICAL else Gravity.TOP
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        setPadding(dp(12), dp(6), dp(12), dp(6))
    }
    pinnedSlotMap[leftCol] = PinnedSlotBinding(leftCol, scroll)
    buildLeft(leftCol)
    scroll.addView(leftCol)

    val layoutListener = ViewTreeObserver.OnGlobalLayoutListener {
        scroll.updateScrollability()
    }
    scroll.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
    scroll.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            if (scroll.viewTreeObserver.isAlive) {
                scroll.viewTreeObserver.removeOnGlobalLayoutListener(layoutListener)
            }
            pinnedSlotMap.remove(leftCol)
        }
    })

    leftPane.addView(scroll)
    outer.addView(leftPane)

    if (showActionCol) {
        val actionCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(54), LinearLayout.LayoutParams.MATCH_PARENT)
            setBackgroundColor(sageColBg())
        }
        val iconPadV = if (onReset != null) dp(9) else dp(13)
        val iconPadH = if (onReset != null) dp(12) else dp(13)
        val whiteTint = ColorStateList.valueOf(Color.WHITE)
        val btnOk = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            background = null
            setImageResource(R.drawable.ic_check)
            imageTintList = whiteTint
            setColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
            setOnClickListener { commitCurrentTool() }
        }
        actionCol.addView(btnOk)
        actionCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(sageDivider())
        })
        if (onReset != null) {
            val btnReset = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                background = null
                setImageResource(R.drawable.ic_reset)
                imageTintList = whiteTint
                setColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
                setOnClickListener {
                    onReset()
                }
            }
            actionCol.addView(btnReset)
            actionCol.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                setBackgroundColor(sageDivider())
            })
        }
        val btnCancel = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            background = null
            setImageResource(R.drawable.ic_close)
            imageTintList = whiteTint
            setColorFilter(Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(iconPadH, iconPadV, iconPadH, iconPadV)
            setOnClickListener { cancelCurrentTool() }
        }
        actionCol.addView(btnCancel)
        outer.addView(actionCol)
    }
    body.addView(outer)
}

internal fun ToolPanelHost.pinHeaderRow(
    leftCol: LinearLayout,
    headerView: View,
    @Suppress("UNUSED_PARAMETER") horizontalPadDp: Int = 12,
    @Suppress("UNUSED_PARAMETER") topPadDp: Int = 6
) {
    (headerView.parent as? android.view.ViewGroup)?.removeView(headerView)
    val existingLp = headerView.layoutParams as? LinearLayout.LayoutParams
    val desiredH = existingLp?.height?.let {
        if (it > 0 || it == LinearLayout.LayoutParams.WRAP_CONTENT) it else dp(36)
    } ?: dp(36)
    headerView.layoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        desiredH
    ).apply {
        topMargin = existingLp?.topMargin ?: 0
        bottomMargin = existingLp?.bottomMargin ?: dp(4)
    }
    leftCol.addView(headerView)
}

internal fun ToolPanelHost.createProBoxyCard(
    iconRes: Int,
    label: String,
    active: Boolean = false,
    widthDp: Int = 82,
    heightDp: Int = 72,
    danger: Boolean = false,
    onClick: () -> Unit
): LinearLayout {
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(8), dp(9), dp(8), dp(8))
        layoutParams = LinearLayout.LayoutParams(dp(widthDp), dp(heightDp)).apply {
            setMargins(dp(4), dp(2), dp(4), dp(2))
        }
        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { bottomMargin = dp(5) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        addView(TextView(context).apply {
            text = label
            textSize = 11.2f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
        })
        setOnClickListener { onClick() }
    }
    styleProBoxyCard(card, active, danger)
    return card
}

internal fun ToolPanelHost.styleProBoxyCard(
    card: LinearLayout,
    active: Boolean,
    danger: Boolean = false
) {
    val d = isDark()
    val bgCol = when {
        d && active -> Color.parseColor("#3A3A40")
        d -> Color.parseColor("#262628")
        active -> Color.parseColor("#DCECE9")
        else -> ThemeManager.cardElevatedBg(false)
    }
    val strokeCol = when {
        active && danger -> ThemeManager.dangerColor(d)
        active && d -> Color.parseColor("#8A8A94")
        active -> Color.parseColor("#5FA399")
        d -> Color.parseColor("#37363B")
        else -> ThemeManager.borderColor(false)
    }
    val fg = when {
        active && danger -> ThemeManager.dangerColor(d)
        d -> Color.WHITE
        else -> ThemeManager.textPrimary(false)
    }
    val normalBg = GradientDrawable().apply {
        setColor(bgCol)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), strokeCol)
    }
    val pressedBg = GradientDrawable().apply {
        setColor(if (d) Color.parseColor("#46464E") else Color.parseColor("#CEE4E0"))
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), if (d) Color.parseColor("#9A9AA4") else Color.parseColor("#4E8F85"))
    }
    card.background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
        addState(intArrayOf(), normalBg)
    }
    (card.getChildAt(0) as? ImageView)?.setColorFilter(fg)
    (card.getChildAt(1) as? TextView)?.setTextColor(fg)
}

internal fun ToolPanelHost.createBoxyGridIconCard(
    iconRes: Int,
    active: Boolean = false,
    forceDarkCardWhiteIcon: Boolean = false,
    iconSizeDp: Int = 26,
    onClick: () -> Unit
): LinearLayout {
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(8), dp(8), dp(8), dp(8))
        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(iconSizeDp), dp(iconSizeDp))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        setOnClickListener { onClick() }
    }
    styleBoxyGridIconCard(card, active, forceDarkCardWhiteIcon)
    return card
}

internal fun ToolPanelHost.styleBoxyGridIconCard(
    card: LinearLayout,
    active: Boolean,
    forceDarkCardWhiteIcon: Boolean = false
) {
    val d = isDark() || forceDarkCardWhiteIcon
    val bgCol = when {
        d && active -> Color.parseColor("#3A3A40")
        d -> Color.parseColor("#262628")
        active -> Color.parseColor("#DCECE9")
        else -> ThemeManager.cardElevatedBg(false)
    }
    val strokeCol = when {
        active && d -> Color.parseColor("#8A8A94")
        active -> Color.parseColor("#5FA399")
        d -> Color.parseColor("#37363B")
        else -> ThemeManager.borderColor(false)
    }
    val fg = if (d) Color.WHITE else ThemeManager.textPrimary(false)
    val normalBg = GradientDrawable().apply {
        setColor(bgCol)
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), strokeCol)
    }
    val pressedBg = GradientDrawable().apply {
        setColor(if (d) Color.parseColor("#46464E") else Color.parseColor("#CEE4E0"))
        cornerRadius = dp(12).toFloat()
        setStroke(dp(1), if (d) Color.parseColor("#9A9AA4") else Color.parseColor("#4E8F85"))
    }
    card.background = android.graphics.drawable.StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), pressedBg)
        addState(intArrayOf(), normalBg)
    }
    (card.getChildAt(0) as? ImageView)?.setColorFilter(fg)
}

internal fun ToolPanelHost.addLightAngleControl(
    parent: LinearLayout,
    initialAngle: Int,
    initialSim: Boolean,
    showSimToggle: Boolean,
    initialLightIntensity: Int? = null,
    onSimToggle: ((Boolean) -> Unit)? = null,
    onAngleChanged: (Int) -> Unit,
    onIntensityChanged: ((Int) -> Unit)? = null
) {
    val d = isDark()
    if (showSimToggle && onSimToggle != null) {
        val simRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        simRow.addView(TextView(context).apply {
            text = "Simulate Lighting"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val swSim = SwitchMaterial(context).apply {
            isChecked = initialSim
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked -> onSimToggle(checked) }
        }
        simRow.addView(swSim)
        parent.addView(simRow)
    }

    val dialRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
    }
    val dial = LightAngleDialView(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply { marginEnd = dp(10) }
        angleDeg = initialAngle
    }
    val rightCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val angleCtrl = addPixelLabSlider(rightCol, "light angle", 0, 360, ((initialAngle % 360) + 360) % 360, { "${it}°" }) { v ->
        dial.angleDeg = v
        onAngleChanged(v)
    }
    dial.onAngleChanged = { deg ->
        angleCtrl.setValue(deg)
        onAngleChanged(deg)
    }
    if (initialLightIntensity != null && onIntensityChanged != null) {
        addPixelLabSlider(rightCol, "light intensity", 10, 100, initialLightIntensity.coerceIn(10, 100), { "$it%" }) { v ->
            onIntensityChanged(v)
        }
    }
    dialRow.addView(dial)
    dialRow.addView(rightCol)
    parent.addView(dialRow)
}

internal fun ToolPanelHost.addEnabledSection(
    parent: LinearLayout,
    initialEnabled: Boolean,
    onToggle: (Boolean) -> Unit
): LinearLayout {
    val d = isDark()
    val headerRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isSoundEffectsEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(36)
        ).apply { bottomMargin = dp(4) }
        setPadding(dp(2), 0, dp(2), 0)
    }
    val label = TextView(context).apply {
        text = "Enabled : "
        textSize = 13f
        setTextColor(ThemeManager.textSecondary(d))
    }
    val contentBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        visibility = View.VISIBLE
        alpha = if (initialEnabled) 1f else 0.58f
    }
    val sw = SwitchMaterial(context).apply {
        isChecked = initialEnabled
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(28)
        )
        ThemeManager.applySwitchTheme(this, d)
        setOnCheckedChangeListener { _, isChecked ->
            contentBox.visibility = View.VISIBLE
            contentBox.alpha = if (isChecked) 1f else 0.58f
            onToggle(isChecked)
            pinnedSlotMap[parent]?.scroll?.let { sc -> sc.post { sc.updateScrollability() } }
        }
    }
    headerRow.addView(label)
    headerRow.addView(sw)
    pinHeaderRow(parent, headerRow)
    parent.addView(contentBox)
    return contentBox
}

internal fun ToolPanelHost.addPixelLabSlider(
    parent: LinearLayout,
    label: String,
    min: Int,
    max: Int,
    current: Int,
    formatValue: (Int) -> String,
    valueTransform: ((Int) -> Int)? = null,
    onStopTracking: (() -> Unit)? = null,
    onChange: (Int) -> Unit
): SliderControl {
    val d = isDark()
    val block = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = false
        isSoundEffectsEnabled = false
        setPadding(0, dp(3), 0, dp(5))
    }

    val labelRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
        setPadding(dp(2), 0, dp(2), dp(2))
    }
    val tvLabel = TextView(context).apply {
        text = "$label : "
        textSize = 12.5f
        setTextColor(ThemeManager.textSecondary(d))
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = 12.5f
        setTextColor(accentBlue())
        typeface = Typeface.DEFAULT_BOLD
    }
    labelRow.addView(tvLabel)
    labelRow.addView(tvVal)
    block.addView(labelRow)

    val sliderRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        isSoundEffectsEnabled = false
    }

    val range = (max - min).coerceAtLeast(1)
    var valueState = current.coerceIn(min, max)
    var programmaticSync = false
    val coalescer = RenderCacheManager.VsyncCoalescer<Int> { emitted ->
        onChange(emitted)
    }

    block.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            coalescer.cancel()
        }
    })

    val seek = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        ThemeManager.applySeekBarTheme(this, d)
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (programmaticSync) return
                val raw = min + progress
                val v = if (fromUser && valueTransform != null) valueTransform(raw).coerceIn(min, max) else raw
                valueState = v
                tvVal.text = formatValue(v)
                if (fromUser) coalescer.post(v)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(true)
                RenderCacheManager.setInteractiveDrag(true)
            }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.parent?.requestDisallowInterceptTouchEvent(false)
                coalescer.flush()
                RenderCacheManager.setInteractiveDrag(false)
                onStopTracking?.invoke()
            }
        })
    }

    val btnMinus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_minus)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = (valueState - 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnPlus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_plus_simple)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = (valueState + 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onChange(next)
            onStopTracking?.invoke()
        }
    }

    sliderRow.addView(btnMinus)
    sliderRow.addView(seek)
    sliderRow.addView(btnPlus)
    block.addView(sliderRow)
    parent.addView(block)

    return SliderControl { newVal ->
        coalescer.cancel()
        val clamped = newVal.coerceIn(min, max)
        valueState = clamped
        programmaticSync = true
        seek.progress = clamped - min
        programmaticSync = false
        tvVal.text = formatValue(clamped)
    }
}

internal fun ToolPanelHost.createCircleIconButton(
    iconRes: Int,
    active: Boolean = false,
    onClick: () -> Unit
): ImageButton {
    val d = isDark()
    return ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(7), dp(2), dp(7), dp(2))
        }
        background = ThemeManager.circleButtonDrawable(context, d, active)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(iconRes)
        setColorFilter(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
        setPadding(dp(10), dp(10), dp(10), dp(10))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener { onClick() }
    }
}

internal fun ToolPanelHost.createCircleTextButton(
    label: String,
    active: Boolean,
    style: Int,
    onClick: () -> Unit
): TextView {
    val d = isDark()
    return TextView(context).apply {
        text = label
        textSize = 15.5f
        setTypeface(null, style)
        gravity = Gravity.CENTER
        setTextColor(if (active) ThemeManager.pillTextColor(d, true) else accentBlue())
        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
            setMargins(dp(7), dp(2), dp(7), dp(2))
        }
        background = ThemeManager.circleButtonDrawable(context, d, active)
        ThemeManager.styleOutlineCircleView(this)
        setOnClickListener { onClick() }
    }
}

internal fun ToolPanelHost.cardPillDrawable(active: Boolean): GradientDrawable {
    return ThemeManager.pillDrawable(context, isDark(), active, radiusDp = 12)
}

internal fun resolveOptionCardIcon(label: String): Int {
    val low = label.lowercase()
    return when {
        "undo" in low -> R.drawable.ic_undo
        "reset" in low -> R.drawable.ic_reset
        "clear" in low || "delete" in low || "remove" in low -> R.drawable.ic_delete
        "invert" in low || "mode: out" in low -> R.drawable.ic_invert
        "mode: in" in low || "mask" in low -> R.drawable.ic_mask
        "import" in low || "pick" in low || "select image" in low || "gallery" in low -> R.drawable.ic_import_image
        "export" in low || "save" in low -> R.drawable.ic_save
        "browse" in low || "style" in low -> R.drawable.ic_styles
        "texture" in low -> R.drawable.ic_texture
        "copy" in low || "duplicate" in low -> R.drawable.ic_copy
        "flip h" in low -> R.drawable.ic_flip_h
        "flip v" in low -> R.drawable.ic_flip_v
        "rotate" in low -> R.drawable.ic_rotate
        "erase" in low -> R.drawable.ic_eraser
        "draw" in low || "brush" in low || "restore" in low -> R.drawable.ic_draw
        "fit" in low -> R.drawable.ic_fit_screen
        "lock" in low -> R.drawable.ic_lock
        "3d" in low || "depth" in low -> R.drawable.ic_3d
        "perspective" in low -> R.drawable.ic_perspective
        else -> R.drawable.ic_effects
    }
}

internal fun ToolPanelHost.addPillButtonRow(parent: LinearLayout, items: List<Pair<String, () -> Unit>>) {
    val hs = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    bindScrollMemory("pills_${activeToolId}", hs)
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(3), 0, dp(4))
    }
    for ((title, action) in items) {
        val isDanger = title.contains("clear", ignoreCase = true) ||
            title.contains("delete", ignoreCase = true) ||
            title.contains("remove", ignoreCase = true)
        val widthDp = when {
            title.length >= 16 -> 112
            title.length >= 12 -> 96
            else -> 84
        }
        val card = createProBoxyCard(
            iconRes = resolveOptionCardIcon(title),
            label = title,
            active = false,
            widthDp = widthDp,
            heightDp = 70,
            danger = isDanger,
            onClick = action
        )
        row.addView(card)
    }
    hs.addView(row)
    parent.addView(hs)
}

