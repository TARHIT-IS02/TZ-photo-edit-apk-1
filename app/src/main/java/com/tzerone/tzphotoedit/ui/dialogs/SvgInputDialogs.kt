package com.tzerone.tzphotoedit.ui.dialogs

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.ui.ThemeManager

/**
 * Popups for:
 * - Pasting raw `<svg>` markup into editable vector layers
 * - Showing SVG raster-only export warnings matching the app's unified modal system
 */
internal object SvgInputDialogs {

    fun showPasteSvgDialog(
        context: Context,
        onSvgConfirmed: (String) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        fun dp(v: Int) = DialogUiHelpers.dp(context, v)

        val edit = EditText(context).apply {
            hint = "<svg viewBox=\"0 0 24 24\">...</svg>"
            minLines = 6
            maxLines = 11
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 12f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            DialogUiHelpers.styleEditText(context, this, dark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val statusTv = TextView(context).apply {
            text = "Paste SVG or <path> code to import as editable vector shape(s)."
            textSize = 11.5f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dp(2), dp(8), dp(2), dp(2))
        }

        fun updateStatus(txt: String) {
            val trimmed = txt.trim()
            when {
                trimmed.isEmpty() -> {
                    statusTv.text = "Paste <svg> or <path> code above."
                    statusTv.setTextColor(ThemeManager.textSecondary(dark))
                }
                !trimmed.contains("<svg", ignoreCase = true) && !trimmed.contains("<path", ignoreCase = true) -> {
                    statusTv.text = "Markup must contain an <svg> or <path> element."
                    statusTv.setTextColor(ThemeManager.dangerColor(dark))
                }
                else -> {
                    val count = runCatching {
                        SvgVectorCodec.parseSvgToShapeLayers(trimmed, 0f, 0f, 300f).size
                    }.getOrDefault(0)
                    if (count > 0) {
                        statusTv.text = "Valid vector detected: $count editable shape layer(s)."
                        statusTv.setTextColor(ThemeManager.accentPrimary(dark))
                    } else {
                        statusTv.text = "No renderable vector paths found yet."
                        statusTv.setTextColor(ThemeManager.dangerColor(dark))
                    }
                }
            }
        }

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                updateStatus(s?.toString().orEmpty())
            }
        })

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Paste SVG Code",
            subtitle = "Imports editable vector shapes directly onto the canvas",
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("IMPORT SVG", ThemeManager.accentPrimary(dark)) { d ->
                    val code = edit.text?.toString().orEmpty().trim()
                    val parsed = runCatching {
                        SvgVectorCodec.parseSvgToShapeLayers(code, 0f, 0f, 300f)
                    }.getOrDefault(emptyList())
                    if (parsed.isEmpty()) {
                        Toast.makeText(context, "Invalid or empty SVG markup", Toast.LENGTH_SHORT).show()
                        return@PopupFooterAction
                    }
                    d.dismiss()
                    onSvgConfirmed(code)
                }
            )
        ) { body, _ ->
            body.addView(edit)

            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                weightSum = 2f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }

            fun makeActionBtn(label: String, isLast: Boolean = false, onClick: () -> Unit): TextView {
                return TextView(context).apply {
                    text = label
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textPrimary(dark))
                    background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 10)
                    minHeight = dp(44)
                    setPadding(dp(12), dp(11), dp(12), dp(11))
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (!isLast) marginEnd = dp(10)
                    }
                    setOnClickListener { onClick() }
                }
            }

            actionsRow.addView(makeActionBtn("Paste") {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clip = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
                if (!clip.isNullOrBlank()) {
                    edit.setText(clip)
                    edit.setSelection(clip.length)
                } else {
                    Toast.makeText(context, "Clipboard is empty", Toast.LENGTH_SHORT).show()
                }
            })
            actionsRow.addView(makeActionBtn("Clear", isLast = true) {
                edit.setText("")
            })

            body.addView(actionsRow)
            body.addView(statusTv)
        }
        scaffold.dialog.show()
    }

    fun showSvgExportWarningDialog(
        context: Context,
        title: String,
        message: String,
        isNested: Boolean = true,
        onSwitchToPng: (() -> Unit)? = null
    ) {
        val dark = ThemeManager.isDark(context)
        val actions = mutableListOf<ThemeManager.PopupFooterAction>()
        if (onSwitchToPng != null) {
            actions.add(
                ThemeManager.PopupFooterAction("SWITCH TO PNG", ThemeManager.accentBlue(dark)) { d ->
                    d.dismiss()
                    onSwitchToPng()
                }
            )
        }
        actions.add(
            ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            }
        )
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = isNested,
            footerActions = actions
        ) { body, _ ->
            body.addView(TextView(context).apply {
                text = message
                textSize = 13.5f
                setLineSpacing(0f, 1.28f)
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(
                    DialogUiHelpers.dp(context, 2),
                    DialogUiHelpers.dp(context, 4),
                    DialogUiHelpers.dp(context, 2),
                    DialogUiHelpers.dp(context, 4)
                )
            })
        }
        scaffold.dialog.show()
    }
}
