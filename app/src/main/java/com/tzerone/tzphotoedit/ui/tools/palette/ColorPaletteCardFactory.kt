package com.tzerone.tzphotoedit.ui.tools.palette

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

/**
 * Modular Grade-Crop-style large boxy card factory for Color Palette UI.
 */
internal object ColorPaletteCardFactory {

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()

    fun boxyActiveFill(dark: Boolean): Int = ThemeManager.accentSoftBg(dark)

    fun boxyActiveStroke(dark: Boolean): Int =
        if (dark) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")

    fun createModeTabCard(
        context: Context,
        dark: Boolean,
        label: String,
        iconRes: Int,
        active: Boolean,
        onClick: () -> Unit
    ): LinearLayout {
        val fg = if (active) ThemeManager.pillTextColor(dark, true) else ThemeManager.textSecondary(dark)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6))
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(context, 46),
                1f
            ).apply { setMargins(dp(context, 2), 0, dp(context, 2), 0) }
            background = GradientDrawable().apply {
                setColor(if (active) boxyActiveFill(dark) else ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 12).toFloat()
                setStroke(dp(context, if (active) 2 else 1), if (active) boxyActiveStroke(dark) else ThemeManager.borderColor(dark))
            }
            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                    marginEnd = dp(context, 5)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(iconRes)
                setColorFilter(fg)
            })
            addView(TextView(context).apply {
                text = label
                textSize = 11.8f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                setTextColor(fg)
            })
            setOnClickListener { onClick() }
        }
    }

    fun createBoxyActionTile(
        context: Context,
        dark: Boolean,
        label: String,
        active: Boolean,
        iconRes: Int? = null,
        onClick: () -> Unit
    ): LinearLayout {
        val fg = if (active) ThemeManager.pillTextColor(dark, true) else ThemeManager.textPrimary(dark)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(if (active) boxyActiveFill(dark) else ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 12).toFloat()
                setStroke(dp(context, if (active) 2 else 1), if (active) boxyActiveStroke(dark) else ThemeManager.borderColor(dark))
            }
            setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(context, 58),
                1f
            ).apply { setMargins(dp(context, 2), 0, dp(context, 2), 0) }
            if (iconRes != null) {
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                        bottomMargin = dp(context, 4)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(iconRes)
                    setColorFilter(fg)
                })
            }
            addView(TextView(context).apply {
                text = label
                textSize = 10.8f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setTextColor(fg)
            })
            setOnClickListener { onClick() }
        }
    }

    fun createBoxyChip(
        context: Context,
        dark: Boolean,
        label: String,
        active: Boolean = false,
        textColorOverride: Int? = null,
        bgColorOverride: Int? = null,
        onClick: () -> Unit
    ): TextView {
        val fg = textColorOverride ?: if (active) ThemeManager.pillTextColor(dark, true) else ThemeManager.textPrimary(dark)
        return TextView(context).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            gravity = Gravity.CENTER
            setTextColor(fg)
            background = GradientDrawable().apply {
                setColor(
                    bgColorOverride
                        ?: if (active) boxyActiveFill(dark) else ThemeManager.panelSecondaryBg(dark)
                )
                cornerRadius = dp(context, 12).toFloat()
                setStroke(
                    dp(context, 1),
                    if (active && bgColorOverride == null) boxyActiveStroke(dark) else ThemeManager.borderColor(dark)
                )
            }
            setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(context, 44)
            ).apply { marginEnd = dp(context, 6) }
            setOnClickListener { onClick() }
        }
    }

    fun createLargeSwatchView(
        context: Context,
        dark: Boolean,
        color: Int,
        selected: Boolean,
        onClick: () -> Unit
    ): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 44), dp(context, 44)).apply {
                setMargins(dp(context, 3), dp(context, 2), dp(context, 5), dp(context, 2))
            }
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 12).toFloat()
                setColor(color)
                setStroke(
                    dp(context, if (selected) 2 else 1),
                    if (selected) (if (dark) Color.WHITE else ThemeManager.textPrimary(false)) else ThemeManager.borderColor(dark)
                )
            }
            setOnClickListener { onClick() }
        }
    }
}
