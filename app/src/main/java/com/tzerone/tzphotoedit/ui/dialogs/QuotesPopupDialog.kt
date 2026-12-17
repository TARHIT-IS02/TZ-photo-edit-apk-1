package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

internal object QuotesPopupDialog {

    fun showQuotesDialog(
        context: Context,
        onSelectQuote: (String) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return

        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        val cornerRad = dpPx(14).toFloat()
        val popupW = ThemeManager.standardPopupWidth(context)
        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)
        val accentTeal = ThemeManager.accentPrimary(dark)

        val appCtx = context.applicationContext
        val bengaliTypeface = AssetRepository.resolveTypeface(appCtx, "fonts/Bangla/NotoSansBengali-Regular.ttf")
        val bengaliBoldTypeface = AssetRepository.resolveTypeface(appCtx, "fonts/Bangla/NotoSansBengali-Bold.ttf")
        val dropdownTypefaceResolver: (CharSequence, Boolean) -> Typeface? = { text, bold ->
            var hasBn = false
            for (i in 0 until text.length) {
                if (text[i] in '\u0980'..'\u09FF') {
                    hasBn = true
                    break
                }
            }
            if (hasBn) {
                if (bold) bengaliBoldTypeface else bengaliTypeface
            } else {
                null
            }
        }

        var currentLang = 0 // 0 = English, 1 = Bengali
        var currentCategory = ""
        var quotesLoadGen = 0
        var dismissed = false
        var loadedQuotesMap: Map<String, List<String>> = emptyMap()
        var categoryDropdown: CompactDropdown.Controller? = null

        val root = FrameLayout(context).apply {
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
        root.addView(contentCol)

        // Header bar (matches StylesBrowserDialog height & styling)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(48)
            )
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
            setPadding(dpPx(14), 0, dpPx(12), 0)
        }
        val titleTv = TextView(context).apply {
            text = "QUOTES"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val langSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dpPx(6) }
        }
        val catSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        header.addView(titleTv)
        header.addView(langSlot)
        header.addView(catSlot)
        contentCol.addView(header)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        }
        scroll.addView(listContainer)
        contentCol.addView(scroll)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dpPx(54)
            )
            setBackgroundColor(ThemeManager.cardBg(dark))
            setPadding(dpPx(16), 0, dpPx(16), 0)
        }
        val footerSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val btnClose = TextView(context).apply {
            text = "CLOSE"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dpPx(14), dpPx(8), dpPx(8), dpPx(8))
        }
        footer.addView(footerSpacer)
        footer.addView(btnClose)
        contentCol.addView(footer)

        if (dark) {
            root.addView(View(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                isClickable = false
                isFocusable = false
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = cornerRad
                    setStroke(dpPx(1), ThemeManager.dividerColor(true))
                }
            })
        }

        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
        }

        fun renderQuotes(quotes: List<String>) {
            listContainer.removeAllViews()
            scroll.scrollTo(0, 0)
            for (q in quotes) {
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ThemeManager.dialogCardDrawable(context, dark, 10)
                    setPadding(dpPx(14), dpPx(12), dpPx(14), dpPx(12))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        bottomMargin = dpPx(8)
                    }
                    elevation = dpPx(1).toFloat()
                }
                val tv = TextView(context).apply {
                    text = q
                    textSize = 14.5f
                    if (currentLang == 1 || q.any { it in '\u0980'..'\u09FF' }) {
                        typeface = bengaliTypeface
                    }
                    setTextColor(ThemeManager.textPrimary(dark))
                }
                card.addView(tv)
                card.setOnClickListener {
                    onSelectQuote(q)
                    dialog.dismiss()
                }
                listContainer.addView(card)
            }
        }

        fun applyLoadedMap(map: Map<String, List<String>>) {
            loadedQuotesMap = map
            val categories = map.keys.toList()
            val items = categories.map { CompactDropdown.Item(it, it, it) }
            val firstCat = categories.firstOrNull() ?: ""
            currentCategory = firstCat
            val dd = categoryDropdown
            if (dd == null) {
                val maxCatWidthPx = (popupW - dpPx(170)).coerceAtLeast(dpPx(104))
                val ctrl = CompactDropdown.create(
                    context = context,
                    items = items,
                    initialId = firstCat,
                    align = CompactDropdown.PopupAlign.END,
                    wrapTriggerText = true,
                    maxTriggerWidthPx = maxCatWidthPx,
                    typefaceResolver = dropdownTypefaceResolver
                ) { picked ->
                    currentCategory = picked.id
                    renderQuotes(loadedQuotesMap[picked.id].orEmpty())
                }
                categoryDropdown = ctrl
                catSlot.removeAllViews()
                catSlot.addView(ctrl.trigger)
            } else {
                dd.setItems(items, firstCat)
            }
            if (categories.isNotEmpty()) {
                renderQuotes(map[firstCat].orEmpty())
            } else {
                renderQuotes(emptyList())
            }
        }

        fun populateCategories() {
            val langCode = if (currentLang == 0) "en" else "bn"
            val reqGen = ++quotesLoadGen
            RenderCacheManager.ioExecutor.execute {
                try {
                    val map = AssetRepository.loadQuotes(appCtx, langCode)
                    root.post {
                        if (dismissed || !dialog.isShowing || !isActAlive() || reqGen != quotesLoadGen) return@post
                        applyLoadedMap(map)
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }

        val langItems = listOf(
            CompactDropdown.Item("0", "English", "EN"),
            CompactDropdown.Item("1", "বাংলা", "BN")
        )
        val langCtrl = CompactDropdown.create(
            context = context,
            items = langItems,
            initialId = "0",
            align = CompactDropdown.PopupAlign.END,
            wrapTriggerText = true,
            typefaceResolver = dropdownTypefaceResolver
        ) { picked ->
            currentLang = picked.id.toIntOrNull() ?: 0
            populateCategories()
        }
        langSlot.addView(langCtrl.trigger)

        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.setOnDismissListener {
            dismissed = true
            quotesLoadGen++
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setGravity(Gravity.CENTER)
            setLayout(popupW, fixedDialogHeight)
        }
        dialog.show()
        populateCategories()
    }
}
