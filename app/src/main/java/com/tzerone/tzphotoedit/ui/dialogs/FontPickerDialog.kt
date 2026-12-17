package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Modular Fonts browser modal modeled directly on StylesBrowserDialog:
 * rounded card frame, top divider, scrollable/empty flex body, and fixed bottom footer with plain IMPORT / CANCEL actions.
 */
internal object FontPickerDialog {

    fun show(
        context: Context,
        currentFont: String,
        sampleText: String,
        onSelect: (String) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return
        val appCtx = context.applicationContext
        val dark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        fun dp(v: Int): Int = (v * dm.density).roundToInt()

        var allFonts: List<FontEntry> = emptyList()
        var selectedCategory = "All"
        var searchQuery = ""

        val popupW = ThemeManager.standardPopupWidth(context)
        val popupH = ThemeManager.standardPopupDialogHeight(context)
        val cornerRad = dp(14).toFloat()
        val accentTeal = ThemeManager.accentPrimary(dark)

        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId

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

        // Header
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
            setPadding(dp(16), dp(12), dp(16), dp(11))
        }
        val tvHeaderTitle = TextView(context).apply {
            text = "Fonts"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(tvHeaderTitle)
        contentCol.addView(headerRow)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        // Body
        val bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val searchInput = EditText(context).apply {
            hint = "Search fonts (e.g. Roboto, Poppins, Bangla)..."
            textSize = 13f
            maxLines = 1
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT
            DialogUiHelpers.styleEditText(context, this, dark)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, 0, 0, dp(6))
        }
        val catRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        catScroll.addView(catRow)

        val bodySlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val loadingView = TextView(context).apply {
            text = "Loading fonts…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val emptyView = TextView(context).apply {
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dp(16), dp(24), dp(16), dp(24))
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val recycler = RecyclerView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            layoutManager = LinearLayoutManager(context)
            setHasFixedSize(true)
            visibility = View.GONE
        }
        bodySlot.addView(loadingView)
        bodySlot.addView(emptyView)
        bodySlot.addView(recycler)

        bodyCol.addView(searchInput)
        bodyCol.addView(catScroll)
        bodyCol.addView(bodySlot)
        contentCol.addView(bodyCol)

        // Fixed footer divider + bar (identical pattern to StylesBrowserDialog)
        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
            setBackgroundColor(ThemeManager.cardBg(dark))
            setPadding(dp(16), 0, dp(16), 0)
        }

        val btnImportFonts = TextView(context).apply {
            text = "IMPORT"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accentTeal)
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setPadding(dp(8), dp(8), dp(14), dp(8))
        }
        val footerSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val btnCancel = TextView(context).apply {
            text = context.getString(R.string.cancel).uppercase(Locale.US)
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accentTeal)
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setPadding(dp(14), dp(8), dp(8), dp(8))
        }
        footerRow.addView(btnImportFonts)
        footerRow.addView(footerSpacer)
        footerRow.addView(btnCancel)
        contentCol.addView(footerRow)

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
                    setStroke(dp(1), ThemeManager.dividerColor(true))
                }
            })
        }

        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root, ViewGroup.LayoutParams(popupW, popupH))
        }
        var dismissed = false
        dialog.setOnDismissListener { dismissed = true }

        val previewLabel = sampleText.replace("\n", " ").take(24).ifBlank { "Abcdefg 123" }
        val hasBanglaSample = sampleText.any { it in '\u0980'..'\u09FF' }
        val banglaPreviewLabel = if (hasBanglaSample) previewLabel else "আমার সোনার বাংলা ১২৩"

        class FontVH(val row: LinearLayout, val title: TextView, val preview: TextView) :
            RecyclerView.ViewHolder(row)

        val fontAdapter = object : RecyclerView.Adapter<FontVH>() {
            private var items: List<FontEntry> = emptyList()

            fun submit(newItems: List<FontEntry>) {
                val oldItems = items
                val diff = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                    override fun getOldListSize(): Int = oldItems.size
                    override fun getNewListSize(): Int = newItems.size
                    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                        return oldItems[oldItemPosition].fontKey == newItems[newItemPosition].fontKey
                    }
                    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean {
                        val a = oldItems[oldItemPosition]
                        val b = newItems[newItemPosition]
                        return a.fontKey == b.fontKey && a.displayName == b.displayName && a.category == b.category
                    }
                })
                items = newItems
                diff.dispatchUpdatesTo(this)
            }

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FontVH {
                val wrapper = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = RecyclerView.LayoutParams(
                        RecyclerView.LayoutParams.MATCH_PARENT,
                        RecyclerView.LayoutParams.WRAP_CONTENT
                    )
                }
                val content = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                }
                val title = TextView(parent.context).apply {
                    textSize = 11f
                    setTextColor(ThemeManager.textSecondary(dark))
                }
                val preview = TextView(parent.context).apply {
                    textSize = 20f
                    setTextColor(ThemeManager.textPrimary(dark))
                }
                content.addView(title)
                content.addView(preview)
                wrapper.addView(content)
                wrapper.addView(View(parent.context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                    setBackgroundColor(ThemeManager.dividerColor(dark))
                })
                return FontVH(wrapper, title, preview)
            }

            override fun getItemCount(): Int = items.size

            override fun onBindViewHolder(holder: FontVH, position: Int) {
                val entry = items[position]
                val selected = entry.fontKey == currentFont || entry.displayName == currentFont
                holder.row.tag = entry.fontKey
                holder.row.getChildAt(0).setBackgroundColor(
                    if (selected) ThemeManager.accentSoftBg(dark) else ThemeManager.cardBg(dark)
                )
                holder.title.text = "${entry.displayName} (${entry.category})"
                holder.preview.text = if (entry.category.equals("Bangla", ignoreCase = true)) {
                    banglaPreviewLabel
                } else {
                    previewLabel
                }
                val cachedTf = entry.systemTypeface ?: AssetRepository.getCachedTypeface(entry.fontKey)
                if (cachedTf != null) {
                    holder.preview.typeface = cachedTf
                } else {
                    holder.preview.typeface = Typeface.SANS_SERIF
                    val boundKey = entry.fontKey
                    RenderCacheManager.ioExecutor.execute {
                        try {
                            if (dismissed) return@execute
                            val resolved = AssetRepository.resolveTypeface(appCtx, boundKey)
                            holder.preview.post {
                                if (!dismissed && isActAlive() && dialog.isShowing &&
                                    holder.row.tag == boundKey && holder.preview.isAttachedToWindow
                                ) {
                                    holder.preview.typeface = resolved
                                }
                            }
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                        } catch (_: Throwable) {}
                    }
                }
                holder.row.setOnClickListener {
                    AssetRepository.recordRecentFont(context, entry.fontKey)
                    onSelect(entry.fontKey)
                    dialog.dismiss()
                }
            }
        }
        recycler.adapter = fontAdapter

        fun applyFontFilter() {
            val q = searchQuery.trim().lowercase(Locale.ROOT)
            val baseList: List<FontEntry> = if (selectedCategory == "Recent Fonts") {
                val recentKeys = AssetRepository.getRecentFontKeys(context)
                val byKey = allFonts.associateBy { it.fontKey }
                recentKeys.mapNotNull { byKey[it] }
            } else {
                allFonts.filter { selectedCategory == "All" || it.category == selectedCategory }
            }
            val filtered = baseList.filter { entry ->
                q.isEmpty() ||
                    entry.displayName.lowercase(Locale.ROOT).contains(q) ||
                    entry.category.lowercase(Locale.ROOT).contains(q) ||
                    entry.fontKey.lowercase(Locale.ROOT).contains(q)
            }
            fontAdapter.submit(filtered)
            if (filtered.isEmpty()) {
                recycler.visibility = View.GONE
                emptyView.visibility = View.VISIBLE
                emptyView.text = when {
                    selectedCategory == "Recent Fonts" && q.isEmpty() ->
                        "No recent fonts yet.\nTap any font to add it to Recent Fonts."
                    selectedCategory == "My Fonts" && q.isEmpty() ->
                        "No custom fonts found in TZ Photo Edit/fonts/.\nTap \"Import\" below or copy .ttf / .otf / .ttc files into TZ Photo Edit/fonts/."
                    else ->
                        "No fonts match \"$searchQuery\"."
                }
            } else {
                emptyView.visibility = View.GONE
                recycler.visibility = View.VISIBLE
            }
        }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                applyFontFilter()
            }
        })

        fun populateFontCategories(loaded: List<FontEntry>) {
            allFonts = loaded
            tvHeaderTitle.text = "Fonts (${loaded.size})"
            val rawCats = loaded.map { it.category }.distinct()
                .filter { it != "Recent Fonts" && it != "My Fonts" && it != "All" }
            val categories = listOf("All", "Recent Fonts", "My Fonts") + rawCats
            val catButtons = ArrayList<Pair<String, TextView>>()
            fun refreshCatChips() {
                for ((cat, tv) in catButtons) {
                    val active = cat == selectedCategory
                    tv.background = ThemeManager.pillDrawable(context, dark, active = active, radiusDp = 8)
                    tv.setTextColor(if (active) accentTeal else ThemeManager.textPrimary(dark))
                }
            }
            catRow.removeAllViews()
            for (cat in categories) {
                val btn = TextView(context).apply {
                    text = cat
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        selectedCategory = cat
                        refreshCatChips()
                        applyFontFilter()
                    }
                }
                catButtons.add(cat to btn)
                catRow.addView(btn)
            }
            refreshCatChips()
            loadingView.visibility = View.GONE
            applyFontFilter()
        }

        btnImportFonts.setOnClickListener {
            val bridge = AppStorageManager.FontBridge.requestSystemImportFonts
            if (bridge == null) {
                Toast.makeText(context, "Font import is unavailable right now", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            bridge.invoke { imported ->
                if (dismissed || !dialog.isShowing || !isActAlive()) return@invoke
                if (imported.isNotEmpty()) {
                    RenderCacheManager.ioExecutor.execute {
                        try {
                            val refreshed = AssetRepository.loadFonts(appCtx)
                            root.post {
                                if (dismissed || !dialog.isShowing || !isActAlive()) return@post
                                selectedCategory = "My Fonts"
                                populateFontCategories(refreshed)
                                AssetRepository.prewarmFontsAsync(appCtx, 60)
                            }
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                        } catch (_: Throwable) {}
                    }
                }
            }
        }
        btnCancel.setOnClickListener { dialog.dismiss() }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(com.tzerone.tzphotoedit.R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setGravity(Gravity.CENTER)
            setLayout(popupW, popupH)
        }
        dialog.show()

        RenderCacheManager.ioExecutor.execute {
            try {
                AssetRepository.syncCustomFontsIfChanged(appCtx)
                val loaded = AssetRepository.loadFonts(appCtx)
                root.post {
                    if (dismissed || !dialog.isShowing || !isActAlive()) return@post
                    populateFontCategories(loaded)
                    AssetRepository.prewarmFontsAsync(appCtx, 60)
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
}
