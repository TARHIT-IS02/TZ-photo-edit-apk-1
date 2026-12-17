package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.PopupWindowCompat
import com.tzerone.tzphotoedit.R
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Compact anchored scrollable dropdown menu with larger readable typography,
 * generous touch targets, optional leading preview icons, and configurable popup alignment.
 */
object CompactDropdown {

    enum class PopupAlign {
        START,
        END,
        CENTER
    }

    data class PopupPlacement(
        val widthPx: Int,
        val xOffsetPx: Int
    )

    data class Item(
        val id: String,
        val label: String,
        val displayLabel: String = label,
        val enabled: Boolean = true,
        val icon: Drawable? = null
    )

    fun computePopupPlacement(
        align: PopupAlign,
        triggerWidthPx: Int,
        triggerLeftInWindowPx: Int,
        screenWidthPx: Int,
        minStartWidthPx: Int,
        minCompactWidthPx: Int,
        contentNeededWidthPx: Int,
        maxWidthPx: Int,
        edgeMarginPx: Int
    ): PopupPlacement {
        val safeMaxW = maxWidthPx.coerceAtLeast(1)
        if (align == PopupAlign.START) {
            val popW = max(triggerWidthPx, minStartWidthPx).coerceAtMost(safeMaxW)
            return PopupPlacement(widthPx = popW, xOffsetPx = 0)
        }
        val naturalW = max(triggerWidthPx, max(minCompactWidthPx, contentNeededWidthPx))
        val popW = naturalW.coerceAtMost(safeMaxW)
        val desiredXOff = if (align == PopupAlign.CENTER) {
            ((triggerWidthPx - popW) / 2f).roundToInt()
        } else {
            triggerWidthPx - popW
        }
        val desiredLeft = triggerLeftInWindowPx + desiredXOff
        val minLeft = edgeMarginPx
        val maxLeft = (screenWidthPx - edgeMarginPx - popW).coerceAtLeast(minLeft)
        val clampedLeft = desiredLeft.coerceIn(minLeft, maxLeft)
        return PopupPlacement(
            widthPx = popW,
            xOffsetPx = clampedLeft - triggerLeftInWindowPx
        )
    }

    data class PopupVerticalPlacement(
        val showAbove: Boolean,
        val yOffsetPx: Int
    )

    fun computeBoundedPopupHeightPx(
        measuredCardHeightPx: Int,
        screenHeightPx: Int,
        maxHeightFrac: Float,
        maxCapPx: Int
    ): Int {
        val safeScreenH = screenHeightPx.coerceAtLeast(1)
        val fracCap = (safeScreenH * maxHeightFrac.coerceIn(0.1f, 0.95f)).roundToInt().coerceAtLeast(1)
        val maxAllowed = min(fracCap, maxCapPx.coerceAtLeast(1))
        return measuredCardHeightPx.coerceIn(1, maxAllowed)
    }

    fun computePopupVerticalPlacement(
        anchorTopOnScreenPx: Int,
        anchorHeightPx: Int,
        popupHeightPx: Int,
        screenHeightPx: Int,
        marginPx: Int,
        gapPx: Int
    ): PopupVerticalPlacement {
        val safeAnchorH = anchorHeightPx.coerceAtLeast(0)
        val spaceBelow = screenHeightPx - (anchorTopOnScreenPx + safeAnchorH + marginPx)
        val showAbove = spaceBelow < popupHeightPx && anchorTopOnScreenPx > popupHeightPx + marginPx
        val yOffsetPx = if (showAbove) -(safeAnchorH + popupHeightPx + gapPx) else gapPx
        return PopupVerticalPlacement(showAbove = showAbove, yOffsetPx = yOffsetPx)
    }

    class Controller(
        private val context: Context,
        items: List<Item>,
        initialId: String,
        private val align: PopupAlign = PopupAlign.START,
        private val triggerTextSizeSp: Float? = null,
        private val wrapTriggerText: Boolean = false,
        private val maxTriggerWidthPx: Int? = null,
        private val typefaceResolver: ((text: CharSequence, bold: Boolean) -> Typeface?)? = null,
        private val onSelected: (Item) -> Unit
    ) {
        private var currentItems: List<Item> = items
        var selectedId: String = initialId
            private set
        var isEnabled: Boolean = true
            set(value) {
                field = value
                trigger.isEnabled = value
                trigger.alpha = if (value) 1f else 0.45f
            }

        private val ivTriggerIcon: ImageView
        private val tvLabel: TextView
        private val ivChevron: ImageView
        val trigger: LinearLayout

        init {
            val dark = ThemeManager.isDark(context)
            val isCompactEnd = align == PopupAlign.END || triggerTextSizeSp != null
            val padStart = dp(context, if (isCompactEnd) 9 else 12)
            val padEnd = dp(context, if (isCompactEnd) 7 else 10)
            val chevronSize = dp(context, if (isCompactEnd) 16 else 18)
            val labelGap = dp(context, if (isCompactEnd) 4 else 6)
            trigger = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                minimumHeight = dp(context, if (triggerTextSizeSp != null) 42 else 44)
                setPadding(
                    padStart,
                    dp(context, if (triggerTextSizeSp != null) 6 else 8),
                    padEnd,
                    dp(context, if (triggerTextSizeSp != null) 6 else 8)
                )
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(dark))
                    cornerRadius = dp(context, 9).toFloat()
                    setStroke(dp(context, 1), ThemeManager.borderColor(dark))
                }
            }
            ivTriggerIcon = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)).apply {
                    marginEnd = dp(context, 8)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                visibility = View.GONE
            }
            tvLabel = TextView(context).apply {
                textSize = triggerTextSizeSp ?: if (isCompactEnd) 13.5f else 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                maxLines = 1
                if (wrapTriggerText) {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginEnd = labelGap
                    }
                    if (maxTriggerWidthPx != null) {
                        val iconChrome = if (items.any { it.icon != null }) dp(context, 24 + 8) else 0
                        val maxLabelW = (maxTriggerWidthPx - padStart - padEnd - chevronSize - labelGap - iconChrome)
                            .coerceAtLeast(dp(context, 48))
                        maxWidth = maxLabelW
                        ellipsize = TextUtils.TruncateAt.END
                    } else {
                        ellipsize = null
                    }
                } else {
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = labelGap
                    }
                }
            }
            ivChevron = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(chevronSize, chevronSize)
                setImageResource(R.drawable.ic_chevron_down)
                setColorFilter(ThemeManager.textSecondary(dark))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            trigger.addView(ivTriggerIcon)
            trigger.addView(tvLabel)
            trigger.addView(ivChevron)
            trigger.setOnClickListener {
                if (isEnabled) showPopup()
            }
            refreshLabel()
        }

        fun setItems(items: List<Item>, selectId: String = selectedId) {
            currentItems = items
            selectedId = items.firstOrNull { it.id == selectId }?.id ?: items.firstOrNull()?.id ?: ""
            refreshLabel()
        }

        fun selectById(id: String, notify: Boolean = false) {
            val found = currentItems.firstOrNull { it.id == id } ?: return
            selectedId = found.id
            refreshLabel()
            if (notify) onSelected(found)
        }

        fun selectByIndex(index: Int, notify: Boolean = false) {
            val found = currentItems.getOrNull(index) ?: return
            selectedId = found.id
            refreshLabel()
            if (notify) onSelected(found)
        }

        fun selectedIndex(): Int = currentItems.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)

        fun refreshTheme() {
            val dark = ThemeManager.isDark(context)
            trigger.background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 9).toFloat()
                setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
            tvLabel.setTextColor(ThemeManager.textPrimary(dark))
            ivChevron.setColorFilter(ThemeManager.textSecondary(dark))
        }

        private fun refreshLabel() {
            val cur = currentItems.firstOrNull { it.id == selectedId } ?: currentItems.firstOrNull()
            val labelText = cur?.displayLabel ?: ""
            tvLabel.typeface = typefaceResolver?.invoke(labelText, true) ?: Typeface.DEFAULT_BOLD
            tvLabel.text = labelText
            if (cur?.icon != null) {
                ivTriggerIcon.setImageDrawable(cur.icon)
                ivTriggerIcon.visibility = View.VISIBLE
            } else {
                ivTriggerIcon.setImageDrawable(null)
                ivTriggerIcon.visibility = View.GONE
            }
        }

        private fun measureCompactNeededWidthPx(hasIcons: Boolean): Int {
            val dm = context.resources.displayMetrics
            val tp = TextPaint().apply {
                textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14.5f, dm)
                typeface = Typeface.DEFAULT_BOLD
            }
            val maxLabelW = currentItems.maxOfOrNull { item ->
                tp.typeface = typefaceResolver?.invoke(item.label, true) ?: Typeface.DEFAULT_BOLD
                ceil(tp.measureText(item.label).toDouble()).toInt()
            } ?: 0
            val cardPad = dp(context, 12)
            val rowPad = dp(context, 22)
            val checkPlusGap = dp(context, 17 + 8)
            val iconPlusGap = if (hasIcons) dp(context, 28 + 10) else 0
            val safetyBuffer = dp(context, 10)
            return maxLabelW + cardPad + rowPad + checkPlusGap + iconPlusGap + safetyBuffer
        }

        private fun showPopup() {
            if (!trigger.isAttachedToWindow) return
            val dark = ThemeManager.isDark(context)
            val dm = context.resources.displayMetrics
            val hasIcons = currentItems.any { it.icon != null }
            val minStartW = dp(context, if (hasIcons) 236 else 184)
            val minCompactW = dp(context, if (hasIcons) 180 else 132)
            val maxPopW = min(dm.widthPixels - dp(context, 24), dp(context, 336))
            val loc = IntArray(2)
            trigger.getLocationOnScreen(loc)

            val neededW = if (align == PopupAlign.END) measureCompactNeededWidthPx(hasIcons) else 0
            val placement = computePopupPlacement(
                align = align,
                triggerWidthPx = trigger.width,
                triggerLeftInWindowPx = loc[0],
                screenWidthPx = dm.widthPixels,
                minStartWidthPx = minStartW,
                minCompactWidthPx = minCompactW,
                contentNeededWidthPx = neededW,
                maxWidthPx = maxPopW,
                edgeMarginPx = dp(context, 8)
            )
            val popW = placement.widthPx
            val maxCapH = dp(context, 340)
            val cornerRad = dp(context, 12).toFloat()

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = 0
                background = GradientDrawable().apply {
                    setColor(ThemeManager.cardBg(dark))
                    cornerRadius = cornerRad
                    setStroke(dp(context, 1), ThemeManager.borderColor(dark))
                }
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                    }
                }
                setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            }

            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = true
                isFillViewport = false
                minimumHeight = 0
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            }
            val listCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
            scroll.addView(listCol)
            card.addView(scroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))

            val popup = PopupWindow(
                card,
                popW,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                true
            ).apply {
                setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                isOutsideTouchable = true
                isClippingEnabled = true
                PopupWindowCompat.setOverlapAnchor(this, false)
                elevation = dp(context, 10).toFloat()
            }

            val accentSoft = ThemeManager.accentSoftBg(dark)
            val txtPri = ThemeManager.textPrimary(dark)
            val txtMuted = ThemeManager.textSecondary(dark)
            val selTint = if (dark) Color.parseColor("#E5E7EB") else Color.parseColor("#334155")

            for (item in currentItems) {
                val isSel = item.id == selectedId
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(context, 46)
                    setPadding(dp(context, 12), dp(context, 9), dp(context, 10), dp(context, 9))
                    if (isSel) {
                        background = GradientDrawable().apply {
                            setColor(accentSoft)
                            cornerRadius = dp(context, 8).toFloat()
                        }
                    }
                    alpha = if (item.enabled) 1f else 0.4f
                    isClickable = item.enabled
                }
                if (item.icon != null) {
                    row.addView(ImageView(context).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                            marginEnd = dp(context, 10)
                        }
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        setImageDrawable(item.icon)
                    })
                }
                val tv = TextView(context).apply {
                    text = item.label
                    textSize = 14.5f
                    typeface = typefaceResolver?.invoke(item.label, isSel)
                        ?: if (isSel) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setTextColor(
                        when {
                            !item.enabled -> txtMuted
                            isSel -> txtPri
                            else -> txtPri
                        }
                    )
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(context, 8)
                    }
                }
                val check = ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(context, 17), dp(context, 17))
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(selTint)
                    visibility = if (isSel) View.VISIBLE else View.INVISIBLE
                }
                row.addView(tv)
                row.addView(check)
                if (item.enabled) {
                    row.setOnClickListener {
                        if (selectedId != item.id) {
                            selectedId = item.id
                            refreshLabel()
                            onSelected(item)
                        }
                        popup.dismiss()
                    }
                }
                listCol.addView(row)
            }

            card.measure(
                View.MeasureSpec.makeMeasureSpec(popW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dm.heightPixels.coerceAtLeast(1), View.MeasureSpec.AT_MOST)
            )
            val desiredH = computeBoundedPopupHeightPx(
                measuredCardHeightPx = card.measuredHeight,
                screenHeightPx = dm.heightPixels,
                maxHeightFrac = 0.56f,
                maxCapPx = maxCapH
            )
            if (card.measuredHeight > desiredH) {
                val maxScrollH = (desiredH - card.paddingTop - card.paddingBottom).coerceAtLeast(1)
                (scroll.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                    lp.height = maxScrollH
                    scroll.layoutParams = lp
                }
            }
            popup.height = desiredH

            val triggerH = trigger.height.takeIf { it > 0 } ?: trigger.measuredHeight
            val vert = computePopupVerticalPlacement(
                anchorTopOnScreenPx = loc[1],
                anchorHeightPx = triggerH,
                popupHeightPx = popup.height,
                screenHeightPx = dm.heightPixels,
                marginPx = dp(context, 12),
                gapPx = dp(context, 4)
            )

            popup.animationStyle = if (vert.showAbove) {
                com.tzerone.tzphotoedit.R.style.TzPopupAboveWindowAnim
            } else {
                com.tzerone.tzphotoedit.R.style.TzPopupWindowAnim
            }
            popup.showAsDropDown(trigger, placement.xOffsetPx, vert.yOffsetPx)
        }
    }

    data class ActionItem(
        val id: String,
        val label: String,
        val isSwitch: Boolean = false,
        val isChecked: Boolean = false,
        val iconRes: Int = 0,
        val tintColor: Int? = null
    )

    fun showActionMenu(
        context: Context,
        anchor: View,
        items: List<ActionItem>,
        align: PopupAlign = PopupAlign.END,
        dismissOnSwitch: Boolean = false,
        onAction: (item: ActionItem, nextChecked: Boolean) -> Unit
    ): PopupWindow? {
        if (!anchor.isAttachedToWindow || items.isEmpty()) return null
        val dark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        val tp = TextPaint().apply {
            textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14.5f, dm)
            typeface = Typeface.DEFAULT_BOLD
        }
        val hasIcons = items.any { it.iconRes != 0 }
        val hasSwitch = items.any { it.isSwitch }
        val maxLabelW = items.maxOfOrNull { ceil(tp.measureText(it.label).toDouble()).toInt() } ?: 0
        val neededW = maxLabelW +
            dp(context, 12 + 24) +
            (if (hasIcons) dp(context, 28) else 0) +
            (if (hasSwitch) dp(context, 56) else dp(context, 12)) +
            dp(context, 12)
        val minW = dp(context, 176)
        val maxPopW = min(dm.widthPixels - dp(context, 24), dp(context, 310))

        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val placement = computePopupPlacement(
            align = align,
            triggerWidthPx = anchor.width,
            triggerLeftInWindowPx = loc[0],
            screenWidthPx = dm.widthPixels,
            minStartWidthPx = max(minW, neededW),
            minCompactWidthPx = minW,
            contentNeededWidthPx = neededW,
            maxWidthPx = maxPopW,
            edgeMarginPx = dp(context, 8)
        )
        val popW = placement.widthPx
        val maxCapH = dp(context, 520)
        val cornerRad = dp(context, 12).toFloat()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(dark))
                cornerRadius = cornerRad
                setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                }
            }
            setPadding(dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
        }

        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = false
            minimumHeight = 0
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        }
        val listCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listCol)
        card.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val popup = PopupWindow(
            card,
            popW,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            isOutsideTouchable = true
            isClippingEnabled = true
            PopupWindowCompat.setOverlapAnchor(this, false)
            elevation = dp(context, 10).toFloat()
        }

        val txtPri = ThemeManager.textPrimary(dark)
        val accent = ThemeManager.accentPrimary(dark)

        for (item in items) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, 44)
                setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
                isClickable = true
                isFocusable = true
            }
            if (item.iconRes != 0) {
                row.addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(context, 20), dp(context, 20)).apply {
                        marginEnd = dp(context, 10)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(item.iconRes)
                    setColorFilter(item.tintColor ?: ThemeManager.textSecondary(dark))
                })
            }
            val tv = TextView(context).apply {
                text = item.label
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(item.tintColor ?: txtPri)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (item.isSwitch) marginEnd = dp(context, 8)
                }
            }
            row.addView(tv)

            if (item.isSwitch) {
                var curChecked = item.isChecked
                val sw = com.google.android.material.switchmaterial.SwitchMaterial(context).apply {
                    isChecked = curChecked
                    isClickable = false
                    isFocusable = false
                    ThemeManager.applySwitchTheme(this, dark)
                }
                row.addView(sw)
                row.setOnClickListener {
                    curChecked = !curChecked
                    sw.isChecked = curChecked
                    onAction(item, curChecked)
                    if (dismissOnSwitch) {
                        popup.dismiss()
                    } else {
                        // Theme may have changed immediately; refresh menu card colors to stay consistent
                        val nowDark = ThemeManager.isDark(context)
                        ThemeManager.applySwitchTheme(sw, nowDark)
                        tv.setTextColor(ThemeManager.textPrimary(nowDark))
                        (card.background as? GradientDrawable)?.apply {
                            setColor(ThemeManager.cardBg(nowDark))
                            setStroke(dp(context, 1), ThemeManager.borderColor(nowDark))
                        }
                        for (i in 0 until listCol.childCount) {
                            val childRow = listCol.getChildAt(i) as? LinearLayout ?: continue
                            for (j in 0 until childRow.childCount) {
                                val v = childRow.getChildAt(j)
                                if (v is TextView && v !== tv) {
                                    v.setTextColor(ThemeManager.textPrimary(nowDark))
                                } else if (v is ImageView) {
                                    v.setColorFilter(ThemeManager.textSecondary(nowDark))
                                }
                            }
                        }
                    }
                }
            } else {
                val indicator = TextView(context).apply {
                    text = "›"
                    textSize = 15f
                    setTextColor(ThemeManager.textSecondary(dark))
                    alpha = 0f
                }
                row.addView(indicator)
                row.setOnClickListener {
                    popup.dismiss()
                    onAction(item, false)
                }
            }
            listCol.addView(row)
        }

        card.measure(
            View.MeasureSpec.makeMeasureSpec(popW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dm.heightPixels.coerceAtLeast(1), View.MeasureSpec.AT_MOST)
        )
        val desiredH = computeBoundedPopupHeightPx(
            measuredCardHeightPx = card.measuredHeight,
            screenHeightPx = dm.heightPixels,
            maxHeightFrac = 0.74f,
            maxCapPx = maxCapH
        )
        if (card.measuredHeight > desiredH) {
            val maxScrollH = (desiredH - card.paddingTop - card.paddingBottom).coerceAtLeast(1)
            (scroll.layoutParams as? LinearLayout.LayoutParams)?.let { lp ->
                lp.height = maxScrollH
                scroll.layoutParams = lp
            }
        }
        popup.height = desiredH

        val anchorH = anchor.height.takeIf { it > 0 } ?: anchor.measuredHeight
        val vert = computePopupVerticalPlacement(
            anchorTopOnScreenPx = loc[1],
            anchorHeightPx = anchorH,
            popupHeightPx = popup.height,
            screenHeightPx = dm.heightPixels,
            marginPx = dp(context, 12),
            gapPx = dp(context, 4)
        )

        popup.animationStyle = if (vert.showAbove) {
            com.tzerone.tzphotoedit.R.style.TzPopupAboveWindowAnim
        } else {
            com.tzerone.tzphotoedit.R.style.TzPopupWindowAnim
        }
        popup.showAsDropDown(anchor, placement.xOffsetPx, vert.yOffsetPx)
        return popup
    }

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()

    fun create(
        context: Context,
        items: List<Item>,
        initialId: String,
        align: PopupAlign = PopupAlign.START,
        triggerTextSizeSp: Float? = null,
        wrapTriggerText: Boolean = false,
        maxTriggerWidthPx: Int? = null,
        typefaceResolver: ((text: CharSequence, bold: Boolean) -> Typeface?)? = null,
        onSelected: (Item) -> Unit
    ): Controller = Controller(
        context = context,
        items = items,
        initialId = initialId,
        align = align,
        triggerTextSizeSp = triggerTextSizeSp,
        wrapTriggerText = wrapTriggerText,
        maxTriggerWidthPx = maxTriggerWidthPx,
        typefaceResolver = typefaceResolver,
        onSelected = onSelected
    )
}
