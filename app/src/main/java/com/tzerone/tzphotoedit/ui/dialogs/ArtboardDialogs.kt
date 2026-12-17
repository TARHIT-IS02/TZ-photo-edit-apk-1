package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Popups for creating new artboards matching the app's preset card grid visual language.
 */
internal object ArtboardDialogs {

    private data class ArtboardPreset(
        val id: String,
        val title: String,
        val subtitle: String,
        val width: Int,
        val height: Int,
        val previewW: Int,
        val previewH: Int
    )

    fun showNewTabDialog(
        context: Context,
        defaultName: String,
        fitWidth: Int,
        fitHeight: Int,
        onConfirm: (name: String, width: Int, height: Int) -> Unit
    ) {
        showArtboardStyleDialog(
            context = context,
            title = "New Tab",
            confirmLabel = "Create Tab",
            defaultName = defaultName,
            showNameField = true,
            fitWidth = fitWidth,
            fitHeight = fitHeight
        ) { name, w, h ->
            onConfirm(name, w, h)
        }
    }

    fun showAddArtboardDialog(
        context: Context,
        fitWidth: Int,
        fitHeight: Int,
        onConfirm: (width: Int, height: Int) -> Unit
    ) {
        showArtboardStyleDialog(
            context = context,
            title = "Add Artboard",
            confirmLabel = "Add Artboard",
            defaultName = "",
            showNameField = false,
            fitWidth = fitWidth,
            fitHeight = fitHeight
        ) { _, w, h ->
            onConfirm(w, h)
        }
    }

    private fun showArtboardStyleDialog(
        context: Context,
        title: String,
        confirmLabel: String,
        defaultName: String,
        showNameField: Boolean,
        fitWidth: Int,
        fitHeight: Int,
        onConfirm: (name: String, width: Int, height: Int) -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        fun dp(v: Int) = (v * context.resources.displayMetrics.density).roundToInt()

        val fitW = fitWidth.coerceIn(64, 8192)
        val fitH = fitHeight.coerceIn(64, 8192)

        val presets = listOf(
            ArtboardPreset("square", "Square", "1:1", 1080, 1080, 32, 32),
            ArtboardPreset("portrait", "Portrait", "4:5", 1080, 1350, 26, 33),
            ArtboardPreset("landscape", "Landscape", "16:9", 1920, 1080, 36, 20),
            ArtboardPreset("story", "Story", "9:16", 1080, 1920, 20, 35),
            ArtboardPreset("a4", "A4", "2480×3508", 2480, 3508, 24, 34),
            ArtboardPreset("uhd4k", "4K UHD", "3840×2160", 3840, 2160, 36, 21),
            ArtboardPreset("fit", "Fit Image", "Auto", fitW, fitH, 32, 32),
            ArtboardPreset("custom", "Custom", "Set below", fitW, fitH, 32, 32)
        )

        var selectedId = "square"
        var syncingInputs = false

        val etW = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText("1080")
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        val etH = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText("1080")
            DialogUiHelpers.styleEditText(context, this, dark)
        }

        val etName = if (showNameField) {
            EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT
                isSingleLine = true
                maxLines = 1
                minimumHeight = dp(42)
                gravity = Gravity.CENTER_VERTICAL
                hint = "Tab name"
                setText(defaultName)
                DialogUiHelpers.styleEditText(context, this, dark)
            }
        } else null

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        if (etName != null) {
            root.addView(TextView(context).apply {
                text = "Document Name"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                setPadding(dp(2), 0, 0, dp(4))
            })
            root.addView(etName, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }

        val grid = GridLayout(context).apply {
            columnCount = 4
            rowCount = 2
            useDefaultMargins = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val cardViews = LinkedHashMap<String, LinearLayout>()
        val activeStroke = Color.parseColor("#2563EB")
        val inactiveBg = ThemeManager.cardElevatedBg(dark)
        val activeBg = if (dark) Color.parseColor("#1D2A44") else Color.parseColor("#EFF6FF")
        val inactiveBorder = ThemeManager.borderColor(dark)

        fun updateCardSelectionUi() {
            for ((id, card) in cardViews) {
                val isSel = id == selectedId
                card.background = GradientDrawable().apply {
                    setColor(if (isSel) activeBg else inactiveBg)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(if (isSel) 2 else 1), if (isSel) activeStroke else inactiveBorder)
                }
            }
        }

        for (i in presets.indices) {
            val preset = presets[i]
            val col = i % 4
            val row = i / 4

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(10), dp(4), dp(9))
                layoutParams = GridLayout.LayoutParams(
                    GridLayout.spec(row, 1f),
                    GridLayout.spec(col, 1f)
                ).apply {
                    width = 0
                    height = LinearLayout.LayoutParams.WRAP_CONTENT
                    setMargins(dp(3), dp(3), dp(3), dp(4))
                }
            }

            val previewContainer = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(36)).apply {
                    bottomMargin = dp(6)
                }
            }

            val pW = preset.previewW
            val pH = preset.previewH
            val previewBox = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(pW), dp(pH))
                background = GradientDrawable().apply {
                    setColor(Color.WHITE)
                    cornerRadius = dp(4).toFloat()
                    setStroke(dp(1), if (dark) Color.parseColor("#CBD5E1") else Color.parseColor("#94A3B8"))
                }
                elevation = dp(1).toFloat()
            }
            previewContainer.addView(previewBox)

            val tvTitle = TextView(context).apply {
                text = preset.title
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textPrimary(dark))
            }

            val tvSub = TextView(context).apply {
                text = preset.subtitle
                textSize = 9.5f
                isSingleLine = true
                maxLines = 1
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, dp(1), 0, 0)
            }

            card.addView(previewContainer)
            card.addView(tvTitle)
            card.addView(tvSub)
            card.setOnClickListener {
                selectedId = preset.id
                updateCardSelectionUi()
                if (preset.id != "custom") {
                    syncingInputs = true
                    etW.setText(preset.width.toString())
                    etH.setText(preset.height.toString())
                    syncingInputs = false
                }
            }
            cardViews[preset.id] = card
            grid.addView(card)
        }
        updateCardSelectionUi()
        root.addView(grid)

        val dimWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncingInputs) return
                val curW = etW.text.toString().toIntOrNull()
                val curH = etH.text.toString().toIntOrNull()
                val matchedPreset = presets.firstOrNull {
                    it.id != "custom" && it.width == curW && it.height == curH
                }
                val nextId = matchedPreset?.id ?: "custom"
                if (selectedId != nextId) {
                    selectedId = nextId
                    updateCardSelectionUi()
                }
            }
        }
        etW.addTextChangedListener(dimWatcher)
        etH.addTextChangedListener(dimWatcher)

        fun makeDimCol(label: String, input: EditText, endMarginDp: Int): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(endMarginDp)
                }
                addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textPrimary(dark))
                    setPadding(dp(2), 0, 0, dp(4))
                })
                addView(input)
            }
        }

        val dimsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(12))
            addView(makeDimCol("Width (px)", etW, 10))
            addView(makeDimCol("Height (px)", etH, 0))
        }
        root.addView(dimsRow)

        lateinit var dismissDlg: () -> Unit
        val btnAddArtboard = TextView(context).apply {
            text = confirmLabel
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D6DF0"))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                val w = etW.text.toString().toIntOrNull()?.coerceIn(64, 8192) ?: fitW.coerceIn(64, 8192)
                val h = etH.text.toString().toIntOrNull()?.coerceIn(64, 8192) ?: fitH.coerceIn(64, 8192)
                val nm = etName?.text?.toString()?.trim()?.takeIf { it.isNotBlank() } ?: defaultName
                dismissDlg()
                onConfirm(nm, w, h)
            }
        }
        root.addView(btnAddArtboard)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            scrollableBody = true,
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.textSecondary(dark)) { d ->
                    d.dismiss()
                }
            )
        ) { body, _ ->
            body.addView(root)
        }
        dismissDlg = { scaffold.dialog.dismiss() }
        scaffold.dialog.show()
    }
}
