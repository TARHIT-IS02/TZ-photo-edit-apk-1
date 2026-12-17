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

object ColorAndGradientDialogs {

    internal fun dp(ctx: Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).roundToInt()

    internal fun isUiAlive(context: Context): Boolean {
        val act = context as? android.app.Activity ?: return true
        return !act.isDestroyed && !act.isFinishing
    }

    internal fun formatHexArgbText(color: Int): String {
        val a = Color.alpha(color)
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return String.format(Locale.US, "#%02X%02X%02X - (%d,%d,%d,%d)", r, g, b, a, r, g, b)
    }

    internal fun unifiedPopupSize(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val w = ThemeManager.standardPopupWidth(context)
        val wheelSize = (w - dp(context, 64)).coerceIn(dp(context, 190), dp(context, 250))
        val naturalH = wheelSize + dp(context, 328)
        val maxSafeH = (dm.heightPixels * 0.86f).roundToInt()
        val h = min(naturalH, maxSafeH).coerceAtLeast(dp(context, 380))
        return w to h
    }

    internal fun configureUnifiedDialogWindow(
        dialog: Dialog,
        dialogW: Int,
        dialogH: Int,
        isNested: Boolean
    ) {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            setWindowAnimations(com.tzerone.tzphotoedit.R.style.TzDialogWindowAnim)
            if (isNested) {
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
            } else {
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(if (ThemeManager.isDark(dialog.context)) 0.62f else 0.45f)
            }
            setGravity(Gravity.CENTER)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
            setLayout(dialogW, dialogH)
        }
    }

    internal fun makeUnifiedCardContainer(context: Context): Triple<FrameLayout, LinearLayout, LinearLayout> {
        val dark = ThemeManager.isDark(context)
        val cornerRad = dp(context, 14).toFloat()
        val rootFrame = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardBg(dark))
                cornerRadius = cornerRad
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
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        contentCol.addView(bodyCol)
        rootFrame.addView(contentCol)
        if (dark) {
            rootFrame.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isClickable = false
                isFocusable = false
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dp(context, 1), ThemeManager.dividerColor(true))
                }
            })
        }
        return Triple(rootFrame, contentCol, bodyCol)
    }

    internal fun makeUnifiedHeaderBar(context: Context, title: String): LinearLayout {
        val dark = ThemeManager.isDark(context)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
                setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 11))
                addView(TextView(context).apply {
                    text = title
                    textSize = 16.5f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(ThemeManager.textPrimary(dark))
                })
            })
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
                setBackgroundColor(ThemeManager.dividerColor(dark))
            })
        }
    }

    internal fun makeFooterButtonsRow(
        context: Context,
        onImportClick: (() -> Unit)? = null,
        onExportClick: (() -> Unit)? = null,
        onCancelClick: () -> Unit,
        onOkClick: () -> Unit
    ): LinearLayout {
        val dark = ThemeManager.isDark(context)
        val teal = ThemeManager.accentPrimary(dark)
        val blue = ThemeManager.accentBlue(dark)
        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
                setBackgroundColor(ThemeManager.dividerColor(dark))
            })
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(ThemeManager.cardBg(dark))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(context, 54)
                )
                setPadding(dp(context, 12), 0, dp(context, 12), 0)
                if (onImportClick != null) {
                    addView(TextView(context).apply {
                        text = "IMPORT"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(blue)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 6), dp(context, 8), dp(context, 10), dp(context, 8))
                        setOnClickListener { onImportClick() }
                    })
                }
                if (onExportClick != null) {
                    addView(TextView(context).apply {
                        text = "EXPORT"
                        textSize = 13f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(teal)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 8), dp(context, 8), dp(context, 10), dp(context, 8))
                        setOnClickListener { onExportClick() }
                    })
                }
                val hasLeftIo = onImportClick != null || onExportClick != null
                if (!hasLeftIo) {
                    addView(TextView(context).apply {
                        text = "CANCEL"
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(teal)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 8), dp(context, 8), dp(context, 12), dp(context, 8))
                        setOnClickListener { onCancelClick() }
                    })
                }
                addView(View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
                if (hasLeftIo) {
                    addView(TextView(context).apply {
                        text = "CANCEL"
                        textSize = 13.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(teal)
                        if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                        setPadding(dp(context, 12), dp(context, 8), dp(context, 12), dp(context, 8))
                        setOnClickListener { onCancelClick() }
                    })
                }
                addView(TextView(context).apply {
                    text = "OK"
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(teal)
                    if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                    setPadding(dp(context, 12), dp(context, 8), dp(context, 8), dp(context, 8))
                    setOnClickListener { onOkClick() }
                })
            }
            addView(row)
        }
    }

    // =========================================================================
    // 1. HSV Color Wheel + 3 Sliders + Eyedropper + Manual Input Dialog
    // =========================================================================

    fun showColorPickerDialog(
        context: Context,
        initialColor: Int,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        onLiveChange: ((Int) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onConfirm: (Int) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val hsv = FloatArray(3)
        Color.colorToHSV(initialColor, hsv)
        var alpha = Color.alpha(initialColor)
        var committed = false
        var disabledViaEyedropper = false
        var subDialogShowing = false

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val (dialogW, defaultH) = unifiedPopupSize(context)
        val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH
        val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
        contentCol.addView(makeUnifiedHeaderBar(context, "Color Picker"), 0)

        fun currentColor(): Int = Color.HSVToColor(alpha, hsv)

        val dark = ThemeManager.isDark(context)
        val previewCircle = object : View(context) {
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
                fillPaint.color = currentColor()
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 38), dp(context, 38)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 8)
            }
        }
        card.addView(previewCircle)

        val hexBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(context, 6).toFloat()
                if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
            setPadding(dp(context, 10), dp(context, 5), dp(context, 8), dp(context, 5))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 8) }
        }

        val tvHexInfo = TextView(context).apply {
            text = formatHexArgbText(currentColor())
            textSize = 13f
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(context, 6)
            }
        }

        fun makeCircleToolBtn(iconRes: Int, desc: String): ImageButton {
            return ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 32), dp(context, 32)).apply {
                    marginStart = dp(context, 6)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (dark) ThemeManager.cardElevatedBg(true) else Color.parseColor("#9CA3AF"))
                    if (dark) setStroke(dp(context, 1), ThemeManager.borderColor(true))
                }
                setImageResource(iconRes)
                setColorFilter(if (dark) ThemeManager.textPrimary(true) else Color.WHITE)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dp(context, 7), dp(context, 7), dp(context, 7), dp(context, 7))
                contentDescription = desc
                ThemeManager.styleOutlineCircleView(this)
            }
        }

        val btnEyedropper = makeCircleToolBtn(R.drawable.ic_eyedropper, "Eyedropper")
        val btnPencil = makeCircleToolBtn(R.drawable.ic_edit, "Manual Color Input")
        hexBar.addView(tvHexInfo)
        hexBar.addView(btnEyedropper)
        hexBar.addView(btnPencil)
        card.addView(hexBar)

        lateinit var wheelView: ColorWheelView
        lateinit var satBar: GradientRangeBar
        lateinit var valBar: GradientRangeBar
        lateinit var alphaBar: GradientRangeBar

        fun syncAllControls(fireLive: Boolean) {
            val col = currentColor()
            previewCircle.invalidate()
            tvHexInfo.text = formatHexArgbText(col)
            wheelView.setHueSat(hsv[0], hsv[1])
            satBar.setProgress(hsv[1])
            valBar.setProgress(hsv[2])
            alphaBar.setProgress(alpha / 255f)
            satBar.invalidate()
            valBar.invalidate()
            alphaBar.invalidate()
            if (fireLive) {
                onLiveChange?.invoke(col)
            }
        }

        val wheelSize = (dialogW - dp(context, 64)).coerceIn(dp(context, 190), dp(context, 250))
        val wheelSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                bottomMargin = dp(context, 8)
            }
        }
        wheelView = ColorWheelView(context, wheelSize).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
            setHueSat(hsv[0], hsv[1])
            onChange = { h, s ->
                hsv[0] = h
                hsv[1] = s
                syncAllControls(fireLive = true)
            }
        }
        wheelSlot.addView(wheelView)
        card.addView(wheelSlot)

        val barH = dp(context, 24)
        val barLp = { bottomDp: Int ->
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, barH).apply {
                bottomMargin = dp(context, bottomDp)
            }
        }

        satBar = GradientRangeBar(context, useChecker = false) {
            val leftCol = Color.HSVToColor(floatArrayOf(hsv[0], 0f, hsv[2]))
            val rightCol = Color.HSVToColor(floatArrayOf(hsv[0], 1f, hsv[2]))
            leftCol to rightCol
        }.apply {
            layoutParams = barLp(8)
            onValueChange = { frac ->
                hsv[1] = frac
                syncAllControls(fireLive = true)
            }
        }

        valBar = GradientRangeBar(context, useChecker = false) {
            val rightCol = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f))
            Color.BLACK to rightCol
        }.apply {
            layoutParams = barLp(8)
            onValueChange = { frac ->
                hsv[2] = frac
                syncAllControls(fireLive = true)
            }
        }

        alphaBar = GradientRangeBar(context, useChecker = true) {
            val rgb = Color.HSVToColor(hsv) and 0x00FFFFFF
            rgb to (rgb or (0xFF shl 24))
        }.apply {
            layoutParams = barLp(6)
            onValueChange = { frac ->
                alpha = (frac * 255f).roundToInt().coerceIn(0, 255)
                syncAllControls(fireLive = true)
            }
        }

        card.addView(satBar)
        card.addView(valBar)
        card.addView(alphaBar)

        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onImportClick = if (allowImportExport) {
                    {
                        Dialogs.showImportJsonSourceDialog(
                            context = context,
                            title = "Import Colors JSON",
                            folderType = AppStorageManager.JsonFolderType.COLORS,
                            isNested = true,
                            fixedHeight = dialogH
                        ) { raw ->
                            runCatching {
                                val imported = JsonPresetCodec.importColorsAndGradientsJson(context, raw)
                                when {
                                    imported.colors.isNotEmpty() -> {
                                        val firstCol = imported.colors.first()
                                        Color.colorToHSV(firstCol, hsv)
                                        alpha = Color.alpha(firstCol)
                                        syncAllControls(fireLive = true)
                                        Toast.makeText(context, "Imported ${imported.colors.size} color(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    imported.gradients.isNotEmpty() -> {
                                        val c = imported.gradients.first().stops.firstOrNull()?.color ?: currentColor()
                                        Color.colorToHSV(c, hsv)
                                        alpha = Color.alpha(c)
                                        syncAllControls(fireLive = true)
                                        Toast.makeText(context, "Imported ${imported.gradients.size} gradient(s)", Toast.LENGTH_SHORT).show()
                                    }
                                    else -> {
                                        Toast.makeText(context, "No colors found in JSON file", Toast.LENGTH_SHORT).show()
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
                        Dialogs.showExportColorsSelectionDialog(
                            context = context,
                            activeColor = currentColor(),
                            isNested = true,
                            fixedHeight = dialogH
                        )
                    }
                } else null,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    committed = true
                    onConfirm(currentColor())
                    dialog.dismiss()
                }
            )
        )

        btnEyedropper.setOnClickListener {
            if (subDialogShowing) return@setOnClickListener
            if (project == null) {
                Toast.makeText(context, "Canvas unavailable for eyedropper", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            subDialogShowing = true
            showEyedropperDialog(
                context = context,
                project = project,
                initialColor = currentColor(),
                initialEnabled = initialEnabled,
                onDisable = if (onDisable != null) {
                    {
                        disabledViaEyedropper = true
                        committed = true
                        onDisable.invoke()
                        dialog.dismiss()
                    }
                } else null,
                isNested = true,
                nestedMatchHeight = dialogH,
                onFinished = { subDialogShowing = false }
            ) { picked ->
                Color.colorToHSV(picked, hsv)
                alpha = Color.alpha(picked)
                syncAllControls(fireLive = true)
            }
        }

        btnPencil.setOnClickListener {
            if (subDialogShowing) return@setOnClickListener
            subDialogShowing = true
            showManualColorInputDialog(
                context = context,
                initialColor = currentColor(),
                nestedMatchHeight = dialogH,
                onFinished = { subDialogShowing = false }
            ) { picked ->
                Color.colorToHSV(picked, hsv)
                alpha = Color.alpha(picked)
                syncAllControls(fireLive = true)
            }
        }

        dialog.setOnDismissListener {
            if (!committed && !disabledViaEyedropper) {
                onCancel?.invoke()
            }
        }

        syncAllControls(fireLive = false)
        dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, dialogH))
        configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = isNested)
        dialog.show()
        dialog.window?.setLayout(dialogW, dialogH)
    }

    // =========================================================================
    // 2. Manual Hex + R/G/B Input Modal
    // =========================================================================

    internal fun showManualColorInputDialog(
        context: Context,
        initialColor: Int,
        nestedMatchHeight: Int? = null,
        onFinished: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) {
        if (!isUiAlive(context)) {
            onFinished?.invoke()
            return
        }
        var r = Color.red(initialColor)
        var g = Color.green(initialColor)
        var b = Color.blue(initialColor)
        val a = Color.alpha(initialColor)
        var syncing = false

        val dark = ThemeManager.isDark(context)
        val (dialogW, defaultH) = unifiedPopupSize(context)
        val dialogH = nestedMatchHeight?.takeIf { it > 0 } ?: defaultH

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val (rootFrame, contentCol, card) = makeUnifiedCardContainer(context)
        contentCol.addView(makeUnifiedHeaderBar(context, "Color Input"), 0)

        val inputsScroll = android.widget.ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val innerCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(context, 4), dp(context, 10), dp(context, 4), dp(context, 10))
        }
        inputsScroll.addView(innerCard)
        card.addView(inputsScroll)

        val preview = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, 42), dp(context, 42)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(context, 14)
            }
        }
        fun updatePreview() {
            val col = Color.argb(a, r, g, b)
            preview.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(col)
                setStroke(dp(context, 1), ThemeManager.borderColor(dark))
            }
        }
        updatePreview()
        innerCard.addView(preview)

        lateinit var etHex: EditText
        lateinit var etR: EditText
        lateinit var etG: EditText
        lateinit var etB: EditText

        fun makeRow(label: String, prefix: String?, inputType: Int, initial: String): Pair<LinearLayout, EditText> {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                setPadding(0, dp(context, 6), 0, dp(context, 6))
            }
            row.addView(TextView(context).apply {
                text = label
                textSize = 13.5f
                setTextColor(ThemeManager.textSecondary(dark))
                layoutParams = LinearLayout.LayoutParams(dp(context, 62), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            if (prefix != null) {
                row.addView(TextView(context).apply {
                    text = prefix
                    textSize = 15f
                    setTextColor(ThemeManager.textPrimary(dark))
                    setPadding(dp(context, 4), 0, dp(context, 4), 0)
                })
            }
            val et = EditText(context).apply {
                setText(initial)
                this.inputType = inputType
                isSingleLine = true
                maxLines = 1
                textSize = 15f
                setTextColor(ThemeManager.textPrimary(dark))
                gravity = Gravity.CENTER_HORIZONTAL
                background = ThemeManager.inputDrawable(context, dark, 6)
                setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(et)
            return row to et
        }

        val hexInit = String.format(Locale.US, "%02X%02X%02X", r, g, b)
        val (rowHex, hexInput) = makeRow("Hex :", "#", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS, hexInit)
        etHex = hexInput
        etHex.filters = arrayOf(InputFilter.LengthFilter(8))

        val (rowR, rInput) = makeRow("red :", null, InputType.TYPE_CLASS_NUMBER, r.toString())
        val (rowG, gInput) = makeRow("green :", null, InputType.TYPE_CLASS_NUMBER, g.toString())
        val (rowB, bInput) = makeRow("blue :", null, InputType.TYPE_CLASS_NUMBER, b.toString())
        etR = rInput
        etG = gInput
        etB = bInput

        etHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val raw = s?.toString()?.trim()?.removePrefix("#") ?: return
                if (raw.length == 6 || raw.length == 8) {
                    val parsed = runCatching { Color.parseColor("#$raw") }.getOrNull() ?: return
                    syncing = true
                    r = Color.red(parsed)
                    g = Color.green(parsed)
                    b = Color.blue(parsed)
                    etR.setText(r.toString())
                    etG.setText(g.toString())
                    etB.setText(b.toString())
                    updatePreview()
                    syncing = false
                }
            }
        })

        fun attachChannelWatcher(et: EditText, setter: (Int) -> Unit) {
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (syncing) return
                    val v = s?.toString()?.toIntOrNull()?.coerceIn(0, 255) ?: return
                    syncing = true
                    setter(v)
                    if (s.toString().toIntOrNull() != v) {
                        et.setText(v.toString())
                        et.setSelection(et.text.length)
                    }
                    etHex.setText(String.format(Locale.US, "%02X%02X%02X", r, g, b))
                    updatePreview()
                    syncing = false
                }
            })
        }
        attachChannelWatcher(etR) { r = it }
        attachChannelWatcher(etG) { g = it }
        attachChannelWatcher(etB) { b = it }

        innerCard.addView(rowHex)
        innerCard.addView(rowR)
        innerCard.addView(rowG)
        innerCard.addView(rowB)

        contentCol.addView(
            makeFooterButtonsRow(
                context = context,
                onCancelClick = { dialog.dismiss() },
                onOkClick = {
                    onConfirm(Color.argb(a, r, g, b))
                    dialog.dismiss()
                }
            )
        )

        dialog.setOnDismissListener { onFinished?.invoke() }
        dialog.setContentView(rootFrame, ViewGroup.LayoutParams(dialogW, dialogH))
        configureUnifiedDialogWindow(dialog, dialogW, dialogH, isNested = true)
        dialog.show()
        dialog.window?.setLayout(dialogW, dialogH)
    }

    // =========================================================================
    // 3. Layer-by-Layer Eyedropper Popup Modal with Pinch Zoom
    // =========================================================================

    internal class EyedropperSourceSpec(
        val thumbLoader: () -> Bitmap?,
        val fullLoader: () -> Bitmap?
    ) {
        @Volatile var thumbBmp: Bitmap? = null
        @Volatile var fullBmp: Bitmap? = null
        fun getOrLoadFull(): Bitmap? {
            fullBmp?.let { if (!it.isRecycled) return it }
            return (fullLoader() ?: thumbBmp)?.also { fullBmp = it }
        }
    }

    internal fun showEyedropperDialog(
        context: Context,
        project: ProjectState,
        initialColor: Int,
        initialEnabled: Boolean = true,
        onDisable: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onFinished: (() -> Unit)? = null,
        onConfirm: (Int) -> Unit
    ) = showEyedropperDialogImpl(
        context, project, initialColor, initialEnabled, onDisable,
        isNested, nestedMatchHeight, onFinished, onConfirm
    )
    fun showGradientMakerDialog(
        context: Context,
        initial: GradientFill,
        project: ProjectState? = null,
        allowImportExport: Boolean = false,
        onLiveChange: ((GradientFill) -> Unit)? = null,
        onCancel: (() -> Unit)? = null,
        isNested: Boolean = false,
        nestedMatchHeight: Int? = null,
        onConfirm: (GradientFill) -> Unit
    ) = showGradientMakerDialogImpl(
        context, initial, project, allowImportExport, onLiveChange,
        onCancel, isNested, nestedMatchHeight, onConfirm
    )
    internal fun blendArgb(c1: Int, c2: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).roundToInt()
        val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).roundToInt()
        val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).roundToInt()
        val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).roundToInt()
        return Color.argb(a, r, g, b)
    }

}
