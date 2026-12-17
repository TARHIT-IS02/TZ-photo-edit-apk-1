package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.TextCaseFormatter
import com.tzerone.tzphotoedit.engine.TextCaseMode
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.util.Locale
import kotlin.math.roundToInt

internal object DialogUiHelpers {

    fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()

    fun styleEditText(context: Context, et: EditText, dark: Boolean) {
        et.setTextColor(ThemeManager.textPrimary(dark))
        et.setHintTextColor(ThemeManager.textSecondary(dark))
        et.background = ThemeManager.inputDrawable(context, dark, 8)
        et.setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
    }

    fun prepareDialogWindowPreShow(context: Context, dlg: AlertDialog, dark: Boolean = ThemeManager.isDark(context)) {
        dlg.window?.apply {
            setWindowAnimations(R.style.TzDialogWindowAnim)
            decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setBackgroundDrawable(ThemeManager.dialogCardDrawable(context, dark, 14))
        }
    }

    fun styleAlertDialog(context: Context, dlg: AlertDialog, dark: Boolean) {
        dlg.window?.apply {
            setWindowAnimations(R.style.TzDialogWindowAnim)
            decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setBackgroundDrawable(ThemeManager.dialogCardDrawable(context, dark, 14))
            setLayout(ThemeManager.standardPopupWidth(context), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dlg.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)
            ?.setTextColor(ThemeManager.textPrimary(dark))
        dlg.findViewById<TextView>(android.R.id.message)
            ?.setTextColor(ThemeManager.textSecondary(dark))
        val accent = ThemeManager.accentPrimary(dark)
        dlg.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(accent)
        dlg.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(accent)
        dlg.getButton(AlertDialog.BUTTON_NEUTRAL)?.setTextColor(ThemeManager.accentBlue(dark))
    }

    fun attachAdaptiveMaxHeightScroll(
        context: Context,
        scroll: ScrollView,
        maxHeightFrac: Float = 0.56f
    ) {
        val maxH = (context.resources.displayMetrics.heightPixels * maxHeightFrac).roundToInt()
        scroll.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val child = scroll.getChildAt(0) ?: return true
                val targetH = if (child.measuredHeight > maxH) maxH else ViewGroup.LayoutParams.WRAP_CONTENT
                val lp = scroll.layoutParams ?: return true
                if (lp.height != targetH) {
                    lp.height = targetH
                    scroll.layoutParams = lp
                    return false
                }
                return true
            }
        })
    }

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        isNested: Boolean = false,
        confirmLabel: String = "OK",
        cancelLabel: String = "CANCEL",
        destructive: Boolean = false,
        onConfirm: () -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val confirmColor = if (destructive) ThemeManager.dangerColor(dark) else ThemeManager.accentPrimary(dark)
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = isNested,
            footerActions = listOf(
                ThemeManager.PopupFooterAction(cancelLabel, ThemeManager.textSecondary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction(confirmLabel, confirmColor) { d ->
                    d.dismiss()
                    onConfirm()
                }
            )
        ) { body, _ ->
            body.addView(TextView(context).apply {
                text = message
                textSize = 13.5f
                setLineSpacing(0f, 1.28f)
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(dp(context, 4), dp(context, 6), dp(context, 4), dp(context, 6))
            })
        }
        scaffold.dialog.show()
    }

    fun showTextEditorDialog(
        context: Context,
        initialText: String,
        onConfirm: (String) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val edit = EditText(context).apply {
            setText(initialText)
            minLines = 3
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
            setSelection(text.length)
            styleEditText(context, this, dark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Edit Text",
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                    onConfirm(edit.text.toString().ifBlank { "New Text" })
                }
            )
        ) { body, _ ->
            val toolsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                weightSum = 4f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(context, 8) }
            }
            fun makeActionChip(label: String, isLast: Boolean = false, onClick: () -> Unit): TextView {
                return TextView(context).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    includeFontPadding = false
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    setTextColor(ThemeManager.textPrimary(dark))
                    gravity = Gravity.CENTER
                    background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
                    setPadding(dp(context, 4), dp(context, 9), dp(context, 4), dp(context, 9))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        marginStart = 0
                        marginEnd = if (!isLast) dp(context, 6) else 0
                    }
                    setOnClickListener { onClick() }
                }
            }
            fun applyCaseMode(mode: TextCaseMode) {
                val formatted = TextCaseFormatter.format(edit.text.toString(), mode)
                edit.setText(formatted)
                edit.setSelection(formatted.length)
            }
            toolsRow.addView(makeActionChip("UPPER") { applyCaseMode(TextCaseMode.UPPERCASE) })
            toolsRow.addView(makeActionChip("lower") { applyCaseMode(TextCaseMode.LOWERCASE) })
            toolsRow.addView(makeActionChip("Sentence") { applyCaseMode(TextCaseMode.SENTENCE) })
            toolsRow.addView(makeActionChip("Clear", isLast = true) { edit.setText("") })
            body.addView(edit)
            body.addView(toolsRow)
        }
        scaffold.dialog.show()
    }

    fun showFontPickerDialog(
        context: Context,
        currentFont: String,
        sampleText: String,
        onSelect: (String) -> Unit
    ) {
        FontPickerDialog.show(context, currentFont, sampleText, onSelect)
    }
}
