package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import kotlin.math.min
import kotlin.math.roundToInt

object ThemeManager {

    enum class ThemeMode {
        LIGHT,
        DARK,
        SYSTEM
    }

    private const val PREFS = "tz_photo_edit_prefs"
    private const val KEY_DARK_THEME = "dark_theme"
    private const val KEY_THEME_MODE = "theme_mode"

    @Volatile
    private var cachedThemeMode: ThemeMode? = null

    fun isSystemNight(context: Context): Boolean {
        val nightMask = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    fun getThemeMode(context: Context): ThemeMode {
        cachedThemeMode?.let { return it }
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_THEME_MODE, null)
        val resolved = when {
            raw != null -> runCatching { ThemeMode.valueOf(raw) }.getOrDefault(ThemeMode.SYSTEM)
            prefs.contains(KEY_DARK_THEME) -> {
                if (prefs.getBoolean(KEY_DARK_THEME, false)) ThemeMode.DARK else ThemeMode.LIGHT
            }
            else -> ThemeMode.SYSTEM
        }
        cachedThemeMode = resolved
        return resolved
    }

    fun setThemeMode(context: Context, mode: ThemeMode) {
        cachedThemeMode = mode
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val editor = prefs.edit().putString(KEY_THEME_MODE, mode.name)
        when (mode) {
            ThemeMode.DARK -> editor.putBoolean(KEY_DARK_THEME, true)
            ThemeMode.LIGHT -> editor.putBoolean(KEY_DARK_THEME, false)
            ThemeMode.SYSTEM -> editor.remove(KEY_DARK_THEME)
        }
        editor.apply()
    }

    fun resetToDefault(context: Context) {
        setThemeMode(context, ThemeMode.SYSTEM)
    }

    fun isDark(context: Context): Boolean {
        return when (getThemeMode(context)) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            ThemeMode.SYSTEM -> isSystemNight(context)
        }
    }

    fun setDark(context: Context, dark: Boolean) {
        setThemeMode(context, if (dark) ThemeMode.DARK else ThemeMode.LIGHT)
    }

    fun toggleDark(context: Context): Boolean {
        val nextDark = !isDark(context)
        setDark(context, nextDark)
        return nextDark
    }

    // HTML [data-theme="dark"] exact tokens vs polished Light tokens
    fun workspaceBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#121212") else Color.parseColor("#E5E7EB")

    fun headerBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#1E1E1E") else Color.parseColor("#1966C2")

    fun headerDividerColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#2F7AD4")

    fun zoomPillBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#262628") else Color.parseColor("#2A7BE0")

    fun zoomPillBorderColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#5CA5F8")

    fun zoomPillTextColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#F2F2F4") else Color.WHITE

    fun zoomPillDividerColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#4DFFFFFF")

    fun zoomPillHandInactiveTint(dark: Boolean): Int =
        if (dark) Color.parseColor("#B0B0B8") else Color.WHITE

    fun zoomPillHandActiveTint(dark: Boolean): Int =
        if (dark) Color.parseColor("#4E8CFF") else Color.parseColor("#1966C2")

    fun zoomPillHandActiveBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#2E2F6BFF") else Color.WHITE

    fun panelBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#1E1E1E") else Color.parseColor("#F8FAFC")

    fun sheetBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#1E1E1E") else Color.parseColor("#F1F5F9")

    fun panelSecondaryBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#262628") else Color.parseColor("#E8EEF5")

    fun tabsBarBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#18181B") else Color.parseColor("#FFFFFF")

    fun cardBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#1E1E1E") else Color.WHITE

    fun cardElevatedBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#262628") else Color.parseColor("#F8FAFC")

    fun textPrimary(dark: Boolean): Int =
        if (dark) Color.parseColor("#F2F2F4") else Color.parseColor("#0F172A")

    fun textSecondary(dark: Boolean): Int =
        if (dark) Color.parseColor("#9A9AA2") else Color.parseColor("#475569")

    fun iconInactive(dark: Boolean): Int =
        if (dark) Color.parseColor("#B0B0B8") else Color.parseColor("#475569")

    fun iconActive(dark: Boolean): Int =
        if (dark) Color.parseColor("#FFFFFF") else Color.parseColor("#1E293B")

    fun selectedStripBubble(dark: Boolean): Int =
        if (dark) Color.parseColor("#2B2E34") else Color.parseColor("#E5E7EB")

    fun tabActiveColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#4E8CFF") else Color.parseColor("#1677E8")

    fun tabInactiveColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#767680") else Color.parseColor("#525C6A")

    fun accentPrimary(dark: Boolean): Int =
        if (dark) Color.parseColor("#2F6BFF") else Color.parseColor("#0D9488")

    fun accentBlue(dark: Boolean): Int =
        if (dark) Color.parseColor("#4E8CFF") else Color.parseColor("#1677E8")

    fun accentSoftBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")

    fun dividerColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#D4DCE6")

    fun borderColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#CBD5E1")

    fun seekTrackColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#DCE3EC")

    fun dangerColor(dark: Boolean): Int =
        if (dark) Color.parseColor("#FF4D4F") else Color.parseColor("#DC2626")

    fun actionColBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#262628") else Color.parseColor("#2A7B76")

    fun actionColDivider(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else Color.parseColor("#20635F")

    fun floatingBarBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#EB1E1E22") else Color.parseColor("#F5FFFFFF")

    fun statusBarBg(dark: Boolean): Int =
        if (dark) Color.parseColor("#141416") else Color.BLACK

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()

    fun applySeekBarTheme(sb: SeekBar, dark: Boolean) {
        val accent = accentPrimary(dark)
        sb.thumbTintList = ColorStateList.valueOf(accent)
        sb.progressTintList = ColorStateList.valueOf(accent)
        sb.progressBackgroundTintList = ColorStateList.valueOf(seekTrackColor(dark))
    }

    fun applySwitchTheme(sw: SwitchMaterial, dark: Boolean) {
        val accent = accentPrimary(dark)
        sw.thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(Color.WHITE, if (dark) Color.parseColor("#D4D4D8") else Color.WHITE)
        )
        sw.trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, if (dark) Color.parseColor("#3F3F46") else Color.parseColor("#B0BEC5"))
        )
    }

    fun dialogCardDrawable(context: Context, dark: Boolean, radiusDp: Int = 12): GradientDrawable {
        return GradientDrawable().apply {
            setColor(cardBg(dark))
            cornerRadius = dp(context, radiusDp).toFloat()
            if (dark) {
                setStroke(dp(context, 1), dividerColor(true))
            }
        }
    }

    fun inputDrawable(context: Context, dark: Boolean, radiusDp: Int = 8): GradientDrawable {
        return GradientDrawable().apply {
            setColor(panelSecondaryBg(dark))
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), borderColor(dark))
        }
    }

    fun pillDrawable(context: Context, dark: Boolean, active: Boolean, radiusDp: Int = 999): GradientDrawable {
        return GradientDrawable().apply {
            setColor(
                if (dark) {
                    if (active) accentSoftBg(true) else Color.parseColor("#262628")
                } else {
                    if (active) accentSoftBg(false) else cardElevatedBg(false)
                }
            )
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(
                dp(context, 1),
                if (active) {
                    if (dark) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                } else {
                    borderColor(dark)
                }
            )
        }
    }

    fun pillTextColor(dark: Boolean, active: Boolean): Int {
        return if (dark) {
            if (active) Color.WHITE else Color.parseColor("#CBD5E1")
        } else {
            if (active) Color.parseColor("#0F172A") else Color.parseColor("#334155")
        }
    }

    fun floatingBarDrawable(context: Context, dark: Boolean, radiusDp: Int = 14): GradientDrawable {
        return GradientDrawable().apply {
            setColor(floatingBarBg(dark))
            cornerRadius = dp(context, radiusDp).toFloat()
            setStroke(dp(context, 1), borderColor(dark))
        }
    }

    fun standardPopupWidth(context: Context, maxWidthDp: Int = 372): Int {
        val dm = context.resources.displayMetrics
        return kotlin.math.min(dm.widthPixels - dp(context, 28), dp(context, maxWidthDp))
    }

    fun standardPopupBodyHeight(context: Context): Int {
        val dm = context.resources.displayMetrics
        return (dm.heightPixels * 0.45f).roundToInt().coerceIn(dp(context, 260), dp(context, 380))
    }

    fun standardPopupDialogHeight(context: Context): Int {
        val dm = context.resources.displayMetrics
        val target = standardPopupBodyHeight(context) + dp(context, 144)
        return kotlin.math.min(target, (dm.heightPixels * 0.72f).roundToInt())
    }

    fun styleOutlineCircleView(view: View) {
        view.elevation = 0f
        view.translationZ = 0f
        view.stateListAnimator = null
        view.outlineProvider = null
        view.clipToOutline = false
        view.foreground = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.outlineSpotShadowColor = Color.TRANSPARENT
            view.outlineAmbientShadowColor = Color.TRANSPARENT
        }
    }

    fun circleButtonDrawable(context: Context, dark: Boolean, active: Boolean = false): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (active) {
                setColor(accentSoftBg(dark))
            } else {
                setColor(if (dark) Color.parseColor("#262628") else Color.TRANSPARENT)
            }
            setStroke(
                dp(context, 1),
                if (active) {
                    if (dark) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                } else {
                    borderColor(dark)
                }
            )
        }
    }

    data class PopupFooterAction(
        val label: String,
        val color: Int? = null,
        val alignLeft: Boolean = false,
        val onClick: (Dialog) -> Unit
    )

    data class UnifiedPopupScaffold(
        val dialog: Dialog,
        val rootCard: FrameLayout,
        val contentCol: LinearLayout,
        val bodyContainer: LinearLayout,
        val footerRow: LinearLayout
    )

    data class ScrollableScaffoldHeights(
        val remainingScrollHeightPx: Int,
        val totalHeightPx: Int
    )

    fun computeBoundedDialogMaxHeightPx(
        screenHeightPx: Int,
        maxHeightFrac: Float,
        incomingSpecSize: Int,
        hasIncomingBound: Boolean
    ): Int {
        val safeScreenH = screenHeightPx.coerceAtLeast(1)
        val fracCap = (safeScreenH * maxHeightFrac.coerceIn(0.1f, 0.98f)).roundToInt().coerceAtLeast(1)
        return if (hasIncomingBound && incomingSpecSize > 0) {
            min(incomingSpecSize, fracCap)
        } else {
            fracCap
        }
    }

    fun computeScrollableScaffoldHeights(
        availHeightPx: Int,
        nonScrollHeightPx: Int,
        measuredScrollHeightPx: Int,
        minScrollHeightPx: Int
    ): ScrollableScaffoldHeights {
        val safeAvail = availHeightPx.coerceAtLeast(1)
        val safeNonScroll = nonScrollHeightPx.coerceAtLeast(0)
        val rawRemaining = (safeAvail - safeNonScroll).coerceAtLeast(0)
        val minAllowed = min(minScrollHeightPx.coerceAtLeast(0), safeAvail)
        val remaining = maxOf(rawRemaining, minAllowed)
        val total = (safeNonScroll + measuredScrollHeightPx.coerceAtLeast(0)).coerceAtMost(safeAvail)
        return ScrollableScaffoldHeights(
            remainingScrollHeightPx = remaining,
            totalHeightPx = total
        )
    }

    fun createUnifiedPopupDialog(
        context: Context,
        fixedHeight: Int? = null,
        maxHeightFrac: Float = 0.86f,
        maxWidthDp: Int = 372,
        isNested: Boolean = false,
        softInputMode: Int = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    ): Triple<Dialog, FrameLayout, LinearLayout> {
        val dark = isDark(context)
        val dm = context.resources.displayMetrics
        val popupW = standardPopupWidth(context, maxWidthDp)
        val cornerRad = dp(context, 14).toFloat()

        val rootCard = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (fixedHeight != null) {
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                    return
                }
                val hMode = MeasureSpec.getMode(heightMeasureSpec)
                val hSize = MeasureSpec.getSize(heightMeasureSpec)
                val maxAllowed = computeBoundedDialogMaxHeightPx(
                    screenHeightPx = dm.heightPixels,
                    maxHeightFrac = maxHeightFrac,
                    incomingSpecSize = hSize,
                    hasIncomingBound = (hMode != MeasureSpec.UNSPECIFIED)
                )
                // Always measure with AT_MOST when wrap-content so window/theme/IME relayout
                // passes can never stretch the card to maxH via MeasureSpec.EXACTLY.
                super.onMeasure(
                    widthMeasureSpec,
                    MeasureSpec.makeMeasureSpec(maxAllowed, MeasureSpec.AT_MOST)
                )
                if (measuredHeight > maxAllowed) {
                    setMeasuredDimension(measuredWidth, maxAllowed)
                }
            }
        }.apply {
            minimumHeight = 0
            background = GradientDrawable().apply {
                setColor(cardBg(dark))
                cornerRadius = cornerRad
            }
            if (dark) {
                // Draw border as foreground rather than a MATCH_PARENT child View so
                // FrameLayout.onMeasure never expands wrap-content dialogs to maxH.
                foreground = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dp(context, 1), dividerColor(true))
                }
            }
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
                }
            }
        }

        val contentCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                if (fixedHeight != null) FrameLayout.LayoutParams.MATCH_PARENT else FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        rootCard.addView(contentCol)

        val dialog = Dialog(context, R.style.TzFloatingDialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(
                rootCard,
                ViewGroup.LayoutParams(
                    popupW,
                    fixedHeight ?: ViewGroup.LayoutParams.WRAP_CONTENT
                )
            )
            setCanceledOnTouchOutside(true)
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            decorView.minimumHeight = 0
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            if (isNested) {
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
            } else {
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (dark) 0.62f else 0.45f)
            }
            setGravity(Gravity.CENTER)
            @Suppress("DEPRECATION")
            setSoftInputMode(softInputMode)
            setLayout(popupW, fixedHeight ?: ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dialog.setOnShowListener {
            dialog.window?.apply {
                setGravity(Gravity.CENTER)
                decorView.setPadding(0, 0, 0, 0)
                decorView.minimumHeight = 0
                findViewById<View>(android.R.id.content)?.minimumHeight = 0
                setLayout(popupW, fixedHeight ?: ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            rootCard.post {
                val act = context as? Activity
                val alive = act == null || (!act.isDestroyed && !act.isFinishing)
                if (alive && dialog.isShowing && rootCard.isAttachedToWindow) {
                    dialog.window?.setLayout(popupW, fixedHeight ?: ViewGroup.LayoutParams.WRAP_CONTENT)
                    rootCard.requestLayout()
                }
            }
        }
        return Triple(dialog, rootCard, contentCol)
    }

    fun buildUnifiedPopupScaffold(
        context: Context,
        title: String,
        subtitle: String? = null,
        headerBgSecondary: Boolean = true,
        trailingHeaderView: View? = null,
        fixedHeight: Int? = null,
        maxHeightFrac: Float = 0.86f,
        maxWidthDp: Int = 372,
        compact: Boolean = false,
        isNested: Boolean = false,
        scrollableBody: Boolean = false,
        scrollableFixedBody: Boolean = true,
        softInputMode: Int = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
        footerActions: List<PopupFooterAction> = emptyList(),
        buildBody: (LinearLayout, Dialog) -> Unit
    ): UnifiedPopupScaffold {
        val dark = isDark(context)
        val (dialog, rootCard, contentCol) = createUnifiedPopupDialog(
            context = context,
            fixedHeight = fixedHeight,
            maxHeightFrac = maxHeightFrac,
            maxWidthDp = maxWidthDp,
            isNested = isNested,
            softInputMode = softInputMode
        )

        var scrollViewRef: ScrollView? = null
        val contentColLayout = if (fixedHeight == null && scrollableBody) {
            object : LinearLayout(context) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val availH = MeasureSpec.getSize(heightMeasureSpec)
                    val hMode = MeasureSpec.getMode(heightMeasureSpec)
                    val sv = scrollViewRef
                    if (hMode != MeasureSpec.UNSPECIFIED && availH > 0 && sv != null) {
                        var nonScrollH = paddingTop + paddingBottom
                        for (i in 0 until childCount) {
                            val child = getChildAt(i)
                            if (child !== sv && child.visibility != View.GONE) {
                                measureChildWithMargins(
                                    child,
                                    widthMeasureSpec,
                                    0,
                                    MeasureSpec.makeMeasureSpec(availH, MeasureSpec.AT_MOST),
                                    0
                                )
                                val lp = child.layoutParams as? MarginLayoutParams
                                nonScrollH += child.measuredHeight + (lp?.topMargin ?: 0) + (lp?.bottomMargin ?: 0)
                            }
                        }
                        val minBodyH = dp(context, 96)
                        val remainingPre = computeScrollableScaffoldHeights(
                            availHeightPx = availH,
                            nonScrollHeightPx = nonScrollH,
                            measuredScrollHeightPx = 0,
                            minScrollHeightPx = minBodyH
                        ).remainingScrollHeightPx
                        measureChildWithMargins(
                            sv,
                            widthMeasureSpec,
                            0,
                            MeasureSpec.makeMeasureSpec(remainingPre, MeasureSpec.AT_MOST),
                            0
                        )
                        val svLp = sv.layoutParams as? MarginLayoutParams
                        val totalH = computeScrollableScaffoldHeights(
                            availHeightPx = availH,
                            nonScrollHeightPx = nonScrollH,
                            measuredScrollHeightPx = sv.measuredHeight + (svLp?.topMargin ?: 0) + (svLp?.bottomMargin ?: 0),
                            minScrollHeightPx = minBodyH
                        ).totalHeightPx
                        setMeasuredDimension(
                            resolveSize(MeasureSpec.getSize(widthMeasureSpec), widthMeasureSpec),
                            totalH
                        )
                        return
                    }
                    super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                }
            }.apply {
                orientation = LinearLayout.VERTICAL
                minimumHeight = 0
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }
        } else null

        if (contentColLayout != null) {
            rootCard.removeView(contentCol)
            rootCard.addView(contentColLayout, 0)
        }
        val activeContentCol = contentColLayout ?: contentCol

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (headerBgSecondary) {
                setBackgroundColor(panelSecondaryBg(dark))
            } else {
                setBackgroundColor(cardBg(dark))
            }
            if (compact) {
                setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 9))
            } else {
                setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 11))
            }
        }
        val titleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = title
                textSize = 16.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(textPrimary(dark))
            })
            if (!subtitle.isNullOrBlank()) {
                addView(TextView(context).apply {
                    text = subtitle
                    textSize = 11.5f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(textSecondary(dark))
                    setPadding(0, dp(context, 2), 0, 0)
                })
            }
        }
        headerRow.addView(titleCol)
        if (trailingHeaderView != null) {
            headerRow.addView(trailingHeaderView)
        }
        activeContentCol.addView(headerRow)

        activeContentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
            setBackgroundColor(dividerColor(dark))
        })

        val bodyContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (compact) {
                setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
            } else {
                setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            }
        }

        if (fixedHeight != null) {
            if (scrollableFixedBody) {
                val scroll = ScrollView(context).apply {
                    isVerticalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
                    addView(bodyContainer)
                }
                activeContentCol.addView(scroll)
            } else {
                bodyContainer.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
                activeContentCol.addView(bodyContainer)
            }
        } else if (scrollableBody) {
            val scroll = ScrollView(context).apply {
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                addView(bodyContainer)
            }
            scrollViewRef = scroll
            activeContentCol.addView(scroll)
        } else {
            bodyContainer.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            activeContentCol.addView(bodyContainer)
        }

        buildBody(bodyContainer, dialog)

        activeContentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
            setBackgroundColor(dividerColor(dark))
        })

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(cardBg(dark))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, if (compact) 46 else 54)
            )
            setPadding(dp(context, 10), 0, dp(context, 10), 0)
        }

        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId
        val leftActions = footerActions.filter { it.alignLeft }
        val rightActions = footerActions.filter { !it.alignLeft }
        val btnHorizPad = dp(context, if (footerActions.size >= 3) 10 else 12)

        fun makeActionBtn(act: PopupFooterAction): TextView = TextView(context).apply {
            text = act.label
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setTextColor(act.color ?: accentPrimary(dark))
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setPadding(btnHorizPad, dp(context, 8), btnHorizPad, dp(context, 8))
            setOnClickListener { act.onClick(dialog) }
        }

        for (act in leftActions) {
            footerRow.addView(makeActionBtn(act))
        }
        footerRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        for (act in rightActions) {
            footerRow.addView(makeActionBtn(act))
        }
        activeContentCol.addView(footerRow)

        return UnifiedPopupScaffold(dialog, rootCard, activeContentCol, bodyContainer, footerRow)
    }
}
