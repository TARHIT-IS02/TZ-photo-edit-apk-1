package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.model.EmojiCategory
import com.tzerone.tzphotoedit.model.RecentStickerItem
import com.tzerone.tzphotoedit.model.StickerRepository
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.roundToInt

object StickerDialog {

    private val bgExecutor = Executors.newFixedThreadPool(2)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastActiveTab = 1 // Default to My Stickers on first open
    private var lastSelectedEmojiCatId = "all"

    private sealed class StickerEntry(val viewType: Int) {
        abstract val stableKey: String
        abstract val spanSize: Int

        data class Header(val title: String) : StickerEntry(VIEW_HEADER) {
            override val stableKey: String get() = "hdr:$title"
            override val spanSize: Int get() = 20
        }

        data class Empty(val message: String) : StickerEntry(VIEW_EMPTY) {
            override val stableKey: String get() = "empty:$message"
            override val spanSize: Int get() = 20
        }

        data class EmojiTile(
            val emoji: String,
            val tileHeightDp: Int,
            override val spanSize: Int
        ) : StickerEntry(VIEW_EMOJI) {
            override val stableKey: String get() = "em:$emoji:$spanSize"
        }

        data class FileTile(
            val file: File,
            val showDelete: Boolean,
            val tileHeightDp: Int,
            override val spanSize: Int
        ) : StickerEntry(VIEW_FILE) {
            override val stableKey: String
                get() = "file:${file.absolutePath}:${file.lastModified()}:$showDelete:$spanSize"
        }

        companion object {
            const val VIEW_HEADER = 0
            const val VIEW_EMPTY = 1
            const val VIEW_EMOJI = 2
            const val VIEW_FILE = 3
        }
    }

    fun show(
        context: Context,
        onRequestAddStickers: (onAdded: () -> Unit) -> Unit,
        onStickerSelected: (file: File, label: String) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return
        val appCtx = context.applicationContext
        val dark = ThemeManager.isDark(context)
        fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).roundToInt()

        var activeTab = lastActiveTab
        var selectedEmojiCatId = lastSelectedEmojiCatId

        val fixedDialogH = ThemeManager.standardPopupDialogHeight(context)
        val (dlg, _, cardCol) = ThemeManager.createUnifiedPopupDialog(
            context = context,
            fixedHeight = fixedDialogH
        )

        // Top Header (matches StylesBrowserDialog)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
            setPadding(dp(16), dp(12), dp(16), dp(11))
        }
        val titleTv = TextView(context).apply {
            text = "Stickers"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textPrimary(dark))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titleTv)
        cardCol.addView(header)

        cardCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        cardCol.addView(root)

        // 3 Unified Tabs: Recent | My Stickers | Emoji Stickers
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(dark))
            }
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(8) }
        }

        val tabTitles = listOf("Recent", "My Stickers", "Emoji Stickers")
        val tabButtons = ArrayList<TextView>(3)

        // Fixed-height subheader slot keeps content grid viewport height completely permanent across all tabs
        val subHeaderSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { bottomMargin = dp(8) }
        }

        val recentHintBar = TextView(context).apply {
            text = "Recently used stickers"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardElevatedBg(dark))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(dark))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(40),
                Gravity.CENTER_VERTICAL
            )
        }

        // Add sticker top action bar (only visible in My Stickers tab)
        val myStickersActionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(42),
                Gravity.CENTER_VERTICAL
            )
        }
        val btnAddYourSticker = TextView(context).apply {
            text = "+ Add Your Sticker"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(ThemeManager.accentPrimary(dark))
                cornerRadius = dp(9).toFloat()
            }
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(42)
            )
        }
        myStickersActionBar.addView(btnAddYourSticker)

        // Category pills container (only visible in Emoji Stickers tab)
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(40),
                Gravity.CENTER_VERTICAL
            )
        }
        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        catScroll.addView(catRow)

        subHeaderSlot.addView(recentHintBar)
        subHeaderSlot.addView(myStickersActionBar)
        subHeaderSlot.addView(catScroll)

        val checkerDrawable = createSubtleCheckerDrawable(context, dark)

        var pickingEmoji = false
        fun pickEmoji(emoji: String) {
            if (pickingEmoji) return
            pickingEmoji = true
            bgExecutor.execute {
                try {
                    StickerRepository.recordRecentEmoji(appCtx, emoji)
                    val file = StickerRepository.ensureEmojiStickerPng(appCtx, emoji)
                    mainHandler.post {
                        pickingEmoji = false
                        if (!isActAlive()) return@post
                        runCatching { dlg.dismiss() }
                        onStickerSelected(file, "Emoji $emoji")
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }

        fun pickCustomFile(file: File) {
            if (!file.exists()) {
                Toast.makeText(context, "Sticker file not found", Toast.LENGTH_SHORT).show()
                return
            }
            StickerRepository.recordRecentCustomFile(context, file)
            dlg.dismiss()
            onStickerSelected(file, file.nameWithoutExtension.ifBlank { "Sticker" })
        }

        lateinit var renderContent: (Boolean) -> Unit

        val entries = ArrayList<StickerEntry>()
        val stableIdMap = HashMap<String, Long>()
        var nextStableId = 1L

        class HeaderVH(val tv: TextView) : RecyclerView.ViewHolder(tv)
        class EmptyVH(val tv: TextView) : RecyclerView.ViewHolder(tv)
        class EmojiVH(
            val cell: FrameLayout,
            val fallbackTv: TextView,
            val img: ImageView
        ) : RecyclerView.ViewHolder(cell) {
            var boundKey: String? = null
        }

        class FileVH(
            val cell: FrameLayout,
            val img: ImageView,
            val delBtn: TextView
        ) : RecyclerView.ViewHolder(cell) {
            var boundKey: String? = null
        }

        val gridAdapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            init {
                setHasStableIds(true)
            }

            override fun getItemViewType(position: Int): Int = entries[position].viewType

            override fun getItemId(position: Int): Long {
                return stableIdMap.getOrPut(entries[position].stableKey) { nextStableId++ }
            }

            override fun getItemCount(): Int = entries.size

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                return when (viewType) {
                    StickerEntry.VIEW_HEADER -> {
                        val tv = TextView(context).apply {
                            textSize = 13f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(ThemeManager.textSecondary(dark))
                            setPadding(dp(4), dp(8), dp(4), dp(4))
                            layoutParams = RecyclerView.LayoutParams(
                                RecyclerView.LayoutParams.MATCH_PARENT,
                                RecyclerView.LayoutParams.WRAP_CONTENT
                            )
                        }
                        HeaderVH(tv)
                    }

                    StickerEntry.VIEW_EMPTY -> {
                        val tv = TextView(context).apply {
                            textSize = 13.5f
                            gravity = Gravity.CENTER
                            setTextColor(ThemeManager.textSecondary(dark))
                            setPadding(dp(16), dp(48), dp(16), dp(48))
                            layoutParams = RecyclerView.LayoutParams(
                                RecyclerView.LayoutParams.MATCH_PARENT,
                                RecyclerView.LayoutParams.WRAP_CONTENT
                            )
                        }
                        EmptyVH(tv)
                    }

                    StickerEntry.VIEW_EMOJI -> {
                        val cell = FrameLayout(context).apply {
                            background = GradientDrawable().apply {
                                setColor(ThemeManager.cardElevatedBg(dark))
                                cornerRadius = dp(10).toFloat()
                                setStroke(dp(1), ThemeManager.borderColor(dark))
                            }
                            clipToOutline = true
                        }
                        val fallbackTv = TextView(context).apply {
                            textSize = 26f
                            gravity = Gravity.CENTER
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        }
                        val img = ImageView(context).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setPadding(dp(8), dp(8), dp(8), dp(8))
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        }
                        cell.addView(fallbackTv)
                        cell.addView(img)
                        EmojiVH(cell, fallbackTv, img)
                    }

                    else -> {
                        val cell = FrameLayout(context).apply {
                            background = GradientDrawable().apply {
                                setColor(ThemeManager.cardElevatedBg(dark))
                                cornerRadius = dp(10).toFloat()
                                setStroke(dp(1), ThemeManager.borderColor(dark))
                            }
                            clipToOutline = true
                        }
                        val checkerView = View(context).apply {
                            background = checkerDrawable
                            alpha = if (dark) 0.35f else 0.65f
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        }
                        val img = ImageView(context).apply {
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setPadding(dp(6), dp(6), dp(6), dp(6))
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                        }
                        val delBtn = TextView(context).apply {
                            text = "✕"
                            textSize = 10f
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            setTextColor(Color.WHITE)
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(Color.argb(190, 220, 38, 38))
                            }
                            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20)).apply {
                                gravity = Gravity.TOP or Gravity.END
                                topMargin = dp(4)
                                marginEnd = dp(4)
                            }
                            ThemeManager.styleOutlineCircleView(this)
                        }
                        cell.addView(checkerView)
                        cell.addView(img)
                        cell.addView(delBtn)
                        FileVH(cell, img, delBtn)
                    }
                }
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val entry = entries[position]
                when {
                    holder is HeaderVH && entry is StickerEntry.Header -> {
                        holder.tv.text = entry.title
                    }

                    holder is EmptyVH && entry is StickerEntry.Empty -> {
                        holder.tv.text = entry.message
                    }

                    holder is EmojiVH && entry is StickerEntry.EmojiTile -> {
                        val targetH = dp(entry.tileHeightDp)
                        val curLp = (holder.cell.layoutParams as? ViewGroup.MarginLayoutParams)
                            ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, targetH)
                        if (curLp.height != targetH) {
                            curLp.height = targetH
                        }
                        val m = dp(3)
                        if (curLp.leftMargin != m || curLp.topMargin != m || curLp.rightMargin != m || curLp.bottomMargin != m) {
                            curLp.setMargins(m, m, m, m)
                        }
                        holder.cell.layoutParams = curLp
                        holder.cell.setOnClickListener { pickEmoji(entry.emoji) }

                        if (holder.boundKey != entry.emoji) {
                            holder.boundKey = entry.emoji
                            holder.cell.tag = entry.emoji
                            holder.fallbackTv.text = entry.emoji
                            holder.fallbackTv.visibility = View.VISIBLE
                            holder.img.setImageDrawable(null)

                            bgExecutor.execute {
                                try {
                                    val bmp = try {
                                        StickerRepository.getEmojiThumbnail(appCtx, entry.emoji)
                                    } catch (_: OutOfMemoryError) {
                                        PixelLabRenderer.trimMemoryCritical()
                                        null
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (bmp != null) {
                                        mainHandler.post {
                                            if (isActAlive() && holder.cell.tag == entry.emoji && !bmp.isRecycled && dlg.isShowing) {
                                                holder.img.setImageBitmap(bmp)
                                                holder.fallbackTv.visibility = View.INVISIBLE
                                            }
                                        }
                                    }
                            
                                } catch (_: OutOfMemoryError) {
                                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                } catch (_: Throwable) {}
                            }
                        }
                    }

                    holder is FileVH && entry is StickerEntry.FileTile -> {
                        val targetH = dp(entry.tileHeightDp)
                        val curLp = (holder.cell.layoutParams as? ViewGroup.MarginLayoutParams)
                            ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, targetH)
                        if (curLp.height != targetH) {
                            curLp.height = targetH
                        }
                        val m = dp(3)
                        if (curLp.leftMargin != m || curLp.topMargin != m || curLp.rightMargin != m || curLp.bottomMargin != m) {
                            curLp.setMargins(m, m, m, m)
                        }
                        holder.cell.layoutParams = curLp
                        holder.cell.setOnClickListener { pickCustomFile(entry.file) }

                        holder.delBtn.visibility = if (entry.showDelete) View.VISIBLE else View.GONE
                        if (entry.showDelete) {
                            holder.delBtn.setOnClickListener {
                                StickerRepository.deleteCustomSticker(context, entry.file)
                                renderContent(false)
                            }
                        } else {
                            holder.delBtn.setOnClickListener(null)
                        }

                        val tagKey = "${entry.file.absolutePath}:${entry.file.lastModified()}"
                        if (holder.boundKey != tagKey) {
                            holder.boundKey = tagKey
                            holder.cell.tag = tagKey
                            holder.img.setImageDrawable(null)
                            bgExecutor.execute {
                                try {
                                    val bmp = try {
                                        StickerRepository.getCustomStickerThumbnail(entry.file)
                                    } catch (_: OutOfMemoryError) {
                                        PixelLabRenderer.trimMemoryCritical()
                                        null
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (bmp != null) {
                                        mainHandler.post {
                                            if (isActAlive() && holder.cell.tag == tagKey && !bmp.isRecycled && dlg.isShowing) {
                                                holder.img.setImageBitmap(bmp)
                                            }
                                        }
                                    }
                            
                                } catch (_: OutOfMemoryError) {
                                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                }
            }
        }

        val gridLayoutManager = GridLayoutManager(context, 20).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int {
                    return entries.getOrNull(position)?.spanSize ?: 20
                }
            }
        }

        val contentRecycler = RecyclerView(context).apply {
            layoutManager = gridLayoutManager
            adapter = gridAdapter
            itemAnimator = null
            overScrollMode = View.OVER_SCROLL_NEVER
            setHasFixedSize(false)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        root.addView(tabsRow)
        root.addView(subHeaderSlot)
        root.addView(contentRecycler)

        fun styleTabs() {
            tabButtons.forEachIndexed { idx, tv ->
                val active = idx == activeTab
                tv.setTextColor(if (active) Color.WHITE else ThemeManager.textSecondary(dark))
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tv.background = if (active) {
                    GradientDrawable().apply {
                        setColor(ThemeManager.accentPrimary(dark))
                        cornerRadius = dp(7).toFloat()
                    }
                } else {
                    null
                }
            }
        }

        val catChipViews = LinkedHashMap<String, TextView>()
        fun styleCategoryChips() {
            for ((catId, chip) in catChipViews) {
                val active = catId == selectedEmojiCatId
                chip.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.setTextColor(ThemeManager.pillTextColor(dark, active))
                chip.background = ThemeManager.pillDrawable(context, dark, active = active, radiusDp = 8)
            }
        }

        run {
            val items = mutableListOf("all" to "All")
            StickerRepository.emojiCategories.forEach { items.add(it.id to it.title) }
            for ((catId, label) in items) {
                val chip = TextView(context).apply {
                    text = label
                    textSize = 12f
                    isSoundEffectsEnabled = false
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    setOnClickListener {
                        if (selectedEmojiCatId == catId) return@setOnClickListener
                        selectedEmojiCatId = catId
                        lastSelectedEmojiCatId = catId
                        styleCategoryChips()
                        renderContent(true)
                    }
                }
                catChipViews[catId] = chip
                catRow.addView(chip)
            }
            styleCategoryChips()
        }

        @Suppress("NotifyDataSetChanged")
        renderContent = { resetScroll ->
            styleTabs()
            styleCategoryChips()
            recentHintBar.visibility = if (activeTab == 0) View.VISIBLE else View.GONE
            myStickersActionBar.visibility = if (activeTab == 1) View.VISIBLE else View.GONE
            catScroll.visibility = if (activeTab == 2) View.VISIBLE else View.GONE

            entries.clear()
            when (activeTab) {
                0 -> {
                    val recents = StickerRepository.getRecentStickers(context)
                    if (recents.isEmpty()) {
                        entries.add(
                            StickerEntry.Empty("No recent stickers yet.\nPick any Emoji or My Sticker to see it here.")
                        )
                    } else {
                        for (item in recents) {
                            when (item) {
                                is RecentStickerItem.Emoji -> entries.add(StickerEntry.EmojiTile(item.emoji, 74, 5))
                                is RecentStickerItem.CustomFile -> entries.add(
                                    StickerEntry.FileTile(File(item.filePath), showDelete = false, tileHeightDp = 74, spanSize = 5)
                                )
                            }
                        }
                    }
                }

                1 -> {
                    val files = StickerRepository.listMyStickers(context)
                    if (files.isEmpty()) {
                        entries.add(
                            StickerEntry.Empty("No custom stickers yet.\nTap \"+ Add Your Sticker\" to import PNG or image stickers.")
                        )
                    } else {
                        for (f in files) {
                            entries.add(StickerEntry.FileTile(f, showDelete = true, tileHeightDp = 78, spanSize = 5))
                        }
                    }
                }

                else -> {
                    val categoriesToShow: List<EmojiCategory> = if (selectedEmojiCatId == "all") {
                        StickerRepository.emojiCategories
                    } else {
                        StickerRepository.emojiCategories.filter { it.id == selectedEmojiCatId }
                    }
                    for (cat in categoriesToShow) {
                        entries.add(StickerEntry.Header(cat.title))
                        for (emoji in cat.emojis) {
                            entries.add(StickerEntry.EmojiTile(emoji, 60, 4))
                        }
                    }
                }
            }

            if (contentRecycler.isComputingLayout) {
                contentRecycler.post {
                    gridAdapter.notifyDataSetChanged()
                    if (resetScroll) contentRecycler.scrollToPosition(0)
                }
            } else {
                gridAdapter.notifyDataSetChanged()
                if (resetScroll) {
                    contentRecycler.scrollToPosition(0)
                }
            }
        }

        tabTitles.forEachIndexed { idx, label ->
            val btn = TextView(context).apply {
                text = label
                textSize = 12.5f
                gravity = Gravity.CENTER
                isSoundEffectsEnabled = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    if (activeTab == idx) return@setOnClickListener
                    activeTab = idx
                    lastActiveTab = idx
                    renderContent(true)
                }
            }
            tabButtons.add(btn)
            tabsRow.addView(btn)
        }

        btnAddYourSticker.setOnClickListener {
            onRequestAddStickers {
                mainHandler.post {
                    if (isActAlive() && dlg.isShowing) {
                        activeTab = 1
                        lastActiveTab = 1
                        renderContent(true)
                    }
                }
            }
        }

        cardCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })
        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setBackgroundColor(ThemeManager.cardBg(dark))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54))
            setPadding(dp(16), 0, dp(16), 0)
            addView(TextView(context).apply {
                text = "CLOSE"
                textSize = 13.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.accentPrimary(dark))
                if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
                setPadding(dp(14), dp(8), dp(8), dp(8))
                setOnClickListener { dlg.dismiss() }
            })
        }
        cardCol.addView(footer)

        dlg.show()
        renderContent(true)
    }

    private fun createSubtleCheckerDrawable(context: Context, dark: Boolean): BitmapDrawable? {
        return try {
            val cell = (8 * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(8)
            val bmp = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val p = Paint()
            val c1 = if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#EFEFEF")
            val c2 = if (dark) Color.parseColor("#202026") else Color.parseColor("#DCDCDC")
            p.color = c1
            c.drawRect(0f, 0f, (cell * 2).toFloat(), (cell * 2).toFloat(), p)
            p.color = c2
            c.drawRect(cell.toFloat(), 0f, (cell * 2).toFloat(), cell.toFloat(), p)
            c.drawRect(0f, cell.toFloat(), cell.toFloat(), (cell * 2).toFloat(), p)
            BitmapDrawable(context.resources, bmp).apply {
                setTileModeXY(android.graphics.Shader.TileMode.REPEAT, android.graphics.Shader.TileMode.REPEAT)
            }
        } catch (_: Throwable) {
            null
        }
    }
}
