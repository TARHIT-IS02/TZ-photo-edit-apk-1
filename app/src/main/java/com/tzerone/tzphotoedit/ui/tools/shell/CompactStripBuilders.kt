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

internal fun ToolPanelHost.buildCompactSliderBar(
    label: String,
    min: Int,
    max: Int,
    current: Int,
    defaultVal: Int,
    formatValue: (Int) -> String,
    onLiveChange: (Int) -> Unit,
    onStopTracking: (() -> Unit)? = null,
    compactInline: Boolean = false
): LinearLayout {
    val d = isDark()
    val accent = Color.parseColor("#2F6BFF")
    val row = LinearLayout(context).apply {
        orientation = if (compactInline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(if (compactInline) 0 else 2), dp(4), dp(if (compactInline) 0 else 2))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val tvLabel = TextView(context).apply {
        text = label
        textSize = if (compactInline) 11f else 11.5f
        setTextColor(ThemeManager.textSecondary(d))
        if (!compactInline) {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            setPadding(dp(2), 0, dp(6), 0)
        }
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = if (compactInline) 11.5f else 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        if (compactInline) {
            setPadding(dp(4), 0, dp(2), 0)
        }
    }
    if (!compactInline) {
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(2))
        }
        headerRow.addView(tvLabel)
        headerRow.addView(tvVal)
        row.addView(headerRow)
    }

    val ctrlRow = if (compactInline) row else LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val range = (max - min).coerceAtLeast(1)
    var valueState = current.coerceIn(min, max)
    val coalescer = RenderCacheManager.VsyncCoalescer<Int> { emitted ->
        onLiveChange(emitted)
    }

    row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            coalescer.cancel()
        }
    })

    val seek = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        thumbTintList = ColorStateList.valueOf(accent)
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(ThemeManager.seekTrackColor(d))
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
    }

    val btnMinus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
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
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnPlus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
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
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnResetVal = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = defaultVal.coerceIn(min, max)
            valueState = next
            seek.progress = next - min
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
            val v = min + progress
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

    if (compactInline) {
        ctrlRow.addView(tvLabel)
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(tvVal)
        ctrlRow.addView(btnResetVal)
    } else {
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(btnResetVal)
        row.addView(ctrlRow)
    }
    return row
}

internal fun ToolPanelHost.styleStripTile(tile: LinearLayout, active: Boolean, enabled: Boolean = true) {
    val d = isDark()
    val accent = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1677E8")
    val inactiveTint = ThemeManager.iconInactive(d)
    val activeTint = if (d) Color.WHITE else accent
    tile.alpha = if (enabled) 1f else 0.4f
    tile.isEnabled = enabled
    tile.isClickable = enabled
    tile.background = if (active) {
        GradientDrawable().apply {
            setColor(ThemeManager.selectedStripBubble(d))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), accent)
        }
    } else null
    (tile.getChildAt(0) as? ImageView)?.setColorFilter(if (active) activeTint else inactiveTint)
    (tile.getChildAt(1) as? TextView)?.setTextColor(if (active) activeTint else inactiveTint)
}

internal fun ToolPanelHost.buildStripTile(
    iconRes: Int,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
): LinearLayout {
    val tile = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(70)
        setPadding(dp(10), dp(7), dp(10), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(64)
        ).apply { marginEnd = dp(5) }

        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        addView(TextView(context).apply {
            text = label
            textSize = 10.5f
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        setOnClickListener {
            if (isEnabled) onClick()
        }
    }
    styleStripTile(tile, active, enabled)
    return tile
}
