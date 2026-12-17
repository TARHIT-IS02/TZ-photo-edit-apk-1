package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.ComponentCallbacks2
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

internal object StylesBrowserDialog {

    private const val SAMPLE_TILE_W = 320
    private const val SAMPLE_TILE_H = 128

    @Volatile private var cachedDefaultStylesList: List<SavedTextStyle>? = null
    @Volatile private var cachedAssetStylesList: List<AssetTextStyle>? = null
    @Volatile private var cachedMyStylesList: List<SavedTextStyle>? = null
    private val persistentSampleCache = ConcurrentHashMap<String, Bitmap>()
    private val persistentBgCache = ConcurrentHashMap<String, Bitmap>()
    private val prewarmInProgress = java.util.concurrent.atomic.AtomicBoolean(false)

    fun invalidateMyStylesCache() {
        cachedMyStylesList = null
        val it = persistentSampleCache.keys.iterator()
        while (it.hasNext()) {
            val k = it.next()
            if (k.startsWith("my_")) {
                it.remove()
            }
        }
    }

    private fun getOrCreateNeutralBg(appCtx: Context, dark: Boolean): Bitmap? {
        val bgKey = if (dark) "neutral_dark" else "neutral_light"
        persistentBgCache[bgKey]?.let { if (!it.isRecycled) return it }
        return synchronized(persistentBgCache) {
            persistentBgCache[bgKey]?.let { if (!it.isRecycled) return@synchronized it }
            try {
                val bmp = Bitmap.createBitmap(SAMPLE_TILE_W, SAMPLE_TILE_H, Bitmap.Config.ARGB_8888)
                val bgCanvas = Canvas(bmp)
                bgCanvas.drawColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                persistentBgCache[bgKey] = bmp
                bmp
            } catch (_: Throwable) {
                null
            }
        }
    }

    private fun renderSampleIntoCache(appCtx: Context, baseBg: Bitmap, cacheKey: String, sampleLayer: TextLayer): Bitmap? {
        persistentSampleCache[cacheKey]?.let { if (!it.isRecycled) return it }
        if (baseBg.isRecycled) return null
        var bmp: Bitmap? = null
        return try {
            bmp = baseBg.copy(Bitmap.Config.ARGB_8888, true) ?: return null
            val c = Canvas(bmp)
            var fitLayer = sampleLayer
            var (nw, nh) = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
            val extraW = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetX) + fitLayer.shadow.blur * 1.2f else 0f) +
                (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f)
            val extraH = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetY) + fitLayer.shadow.blur * 1.2f else 0f) +
                (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f) +
                (if (fitLayer.reflection.enabled) 16f else 0f)
            val availW = (SAMPLE_TILE_W - 28f - extraW).coerceAtLeast(80f)
            val availH = (SAMPLE_TILE_H - 22f - extraH).coerceAtLeast(36f)
            if (nw > availW || nh > availH) {
                val fitScale = kotlin.math.min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(16f))
                val measured = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                nw = measured.first
                nh = measured.second
            }
            val previewProj = ProjectState(
                id = "sty_preview",
                width = SAMPLE_TILE_W,
                height = SAMPLE_TILE_H,
                effects = EffectsState(vignetteEnabled = false),
                layers = listOf(fitLayer.copy(width = nw, height = nh))
            )
            PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
            persistentSampleCache[cacheKey] = bmp
            bmp
        } catch (_: OutOfMemoryError) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            PixelLabRenderer.trimMemoryCritical()
            null
        } catch (_: Throwable) {
            bmp?.let { if (!it.isRecycled) it.recycle() }
            null
        }
    }

    fun prewarmAll(context: Context) {
        if (!prewarmInProgress.compareAndSet(false, true)) return
        val appCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val dark = ThemeManager.isDark(appCtx)
                val themeTag = if (dark) "d" else "l"
                val defList = cachedDefaultStylesList ?: JsonPresetCodec.referenceDefaultStyles.also {
                    cachedDefaultStylesList = it
                }
                val assetList = cachedAssetStylesList ?: AssetRepository.loadTextStyles(appCtx).also {
                    cachedAssetStylesList = it
                }
                val myList = cachedMyStylesList ?: JsonPresetCodec.loadMyStyles(appCtx).also {
                    cachedMyStylesList = it
                }
                val bg = getOrCreateNeutralBg(appCtx, dark) ?: return@execute
                for (st in defList) {
                    val key = "def_${themeTag}_${st.id}"
                    if (persistentSampleCache[key] == null) {
                        val sample = st.applyTo(
                            TextLayer(
                                id = st.id,
                                name = "SAMPLE",
                                x = SAMPLE_TILE_W / 2f,
                                y = SAMPLE_TILE_H / 2f,
                                text = "SAMPLE",
                                fontSize = 46f
                            )
                        )
                        renderSampleIntoCache(appCtx, bg, key, sample)
                    }
                }
                for (ast in assetList) {
                    val key = "ast_${themeTag}_${ast.id}"
                    if (persistentSampleCache[key] == null) {
                        val thumb = ast.thumbUri?.let { PixelLabRenderer.loadBitmap(appCtx, it) }
                        if (thumb != null && !thumb.isRecycled) {
                            persistentSampleCache[key] = thumb
                        } else {
                            renderSampleIntoCache(
                                appCtx,
                                bg,
                                key,
                                ast.template.copy(
                                    x = SAMPLE_TILE_W / 2f,
                                    y = SAMPLE_TILE_H / 2f,
                                    text = "SAMPLE",
                                    fontSize = 44f
                                )
                            )
                        }
                    }
                }
                for (st in myList) {
                    val key = "my_${themeTag}_${st.id}_${st.hashCode()}"
                    if (persistentSampleCache[key] == null) {
                        val sample = st.applyTo(
                            TextLayer(
                                id = st.id,
                                name = "SAMPLE",
                                x = SAMPLE_TILE_W / 2f,
                                y = SAMPLE_TILE_H / 2f,
                                text = "SAMPLE",
                                fontSize = 46f
                            )
                        )
                        renderSampleIntoCache(appCtx, bg, key, sample)
                    }
                }
            } finally {
                prewarmInProgress.set(false)
            }
        }
    }

    fun showStylesDialog(
        context: Context,
        project: ProjectState,
        onApplySavedStyle: (SavedTextStyle) -> Unit,
        onApplyAssetStyle: (AssetTextStyle) -> Unit,
        onRequestImportStyles: (fixedDialogHeight: Int, onImported: (List<SavedTextStyle>) -> Unit) -> Unit,
        onRequestExportStyles: (allMyStyles: List<SavedTextStyle>, preselectedIds: Set<String>, fixedDialogHeight: Int) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        var activeTab = 0 // 0 = DEFAULT, 1 = MY STYLES
        val selectedIds = LinkedHashSet<String>()
        var cachedMyStyles: List<SavedTextStyle> = emptyList()

        val tileW = SAMPLE_TILE_W
        val tileH = SAMPLE_TILE_H
        val themeTag = if (dark) "d" else "l"
        val bgSig = "${themeTag}_${project.background.type.name}_${project.background.color}_${project.background.imageUri ?: ""}"
        val cachedBgBmp = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
        val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
        var renderGen = 0
        val generatedSampleCache = persistentSampleCache

        fun ensureBgBitmap(appCtx: Context): Bitmap? {
            cachedBgBmp.get()?.let { if (!it.isRecycled) return it }
            return synchronized(cachedBgBmp) {
                cachedBgBmp.get()?.let { if (!it.isRecycled) return@synchronized it }
                try {
                    val bmp = Bitmap.createBitmap(tileW, tileH, Bitmap.Config.ARGB_8888)
                    val bgCanvas = Canvas(bmp)
                    if (project.background.type == BackgroundType.TRANSPARENT) {
                        bgCanvas.drawColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                    } else {
                        PixelLabRenderer.renderBackground(appCtx, bgCanvas, project, tileW.toFloat(), tileH.toFloat())
                    }
                    cachedBgBmp.set(bmp)
                    bmp
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                    null
                } catch (_: Throwable) {
                    null
                }
            }
        }

        fun getOrRenderSampleBitmap(appCtx: Context, cacheKey: String, sampleLayer: TextLayer): Bitmap? {
            generatedSampleCache[cacheKey]?.let { if (!it.isRecycled) return it }
            if (dismissed.get()) return null
            val baseBg = ensureBgBitmap(appCtx) ?: return null
            if (baseBg.isRecycled || dismissed.get()) return null
            var bmp: Bitmap? = null
            return try {
                bmp = baseBg.copy(Bitmap.Config.ARGB_8888, true) ?: return null
                val c = Canvas(bmp)
                var fitLayer = sampleLayer
                var (nw, nh) = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                val extraW = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                    (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetX) + fitLayer.shadow.blur * 1.2f else 0f) +
                    (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f)
                val extraH = (if (fitLayer.stroke.enabled) fitLayer.stroke.width * 2f else 0f) +
                    (if (fitLayer.shadow.enabled) kotlin.math.abs(fitLayer.shadow.offsetY) + fitLayer.shadow.blur * 1.2f else 0f) +
                    (if (fitLayer.threeD.enabled) fitLayer.threeD.depth.toFloat() else 0f) +
                    (if (fitLayer.reflection.enabled) 16f else 0f)
                val availW = (tileW - 28f - extraW).coerceAtLeast(80f)
                val availH = (tileH - 22f - extraH).coerceAtLeast(36f)
                if (nw > availW || nh > availH) {
                    val fitScale = kotlin.math.min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                    fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(16f))
                    val measured = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                    nw = measured.first
                    nh = measured.second
                }
                val previewProj = ProjectState(
                    id = "sty_preview",
                    width = tileW,
                    height = tileH,
                    effects = EffectsState(vignetteEnabled = false),
                    layers = listOf(fitLayer.copy(width = nw, height = nh))
                )
                PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
                if (dismissed.get()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    null
                } else {
                    generatedSampleCache[cacheKey] = bmp
                    bmp
                }
            } catch (_: OutOfMemoryError) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                PixelLabRenderer.trimMemoryCritical()
                null
            } catch (_: Throwable) {
                bmp?.let { if (!it.isRecycled) it.recycle() }
                null
            }
        }

        val cornerRad = dpPx(14).toFloat()
        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)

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

        val tabsHeaderHost = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(48))
        }

        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
        }

        val accentBlue = ThemeManager.accentBlue(dark)
        val accentTeal = ThemeManager.accentPrimary(dark)

        fun buildTabView(label: String): Triple<LinearLayout, TextView, View> {
            val tab = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            val tv = TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val line = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(3))
                setBackgroundColor(accentBlue)
            }
            tab.addView(tv)
            tab.addView(line)
            return Triple(tab, tv, line)
        }

        val (tabDefault, tvDefault, lineDefault) = buildTabView("DEFAULT")
        val (tabMine, tvMine, lineMine) = buildTabView("MY STYLES")
        tabsRow.addView(tabDefault)
        tabsRow.addView(tabMine)
        tabsHeaderHost.addView(tabsRow)

        val selectionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(ThemeManager.accentSoftBg(dark))
            setPadding(dpPx(12), 0, dpPx(12), 0)
            visibility = View.GONE
        }
        val tvSelectionCount = TextView(context).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue)
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnSelectAll = TextView(context).apply {
            text = "ALL"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
        }
        val btnDeleteSelected = TextView(context).apply {
            text = "DELETE"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.dangerColor(dark))
            setPadding(dpPx(10), dpPx(4), dpPx(10), dpPx(4))
        }
        val btnClearSelection = TextView(context).apply {
            text = "CANCEL"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dpPx(10), dpPx(4), dpPx(4), dpPx(4))
        }
        selectionBar.addView(tvSelectionCount)
        selectionBar.addView(btnSelectAll)
        selectionBar.addView(btnDeleteSelected)
        selectionBar.addView(btnClearSelection)
        tabsHeaderHost.addView(selectionBar)
        contentCol.addView(tabsHeaderHost)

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
        val grid = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(12), dpPx(12), dpPx(12), dpPx(12))
        }
        scroll.addView(grid)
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
        val btnImport = TextView(context).apply {
            text = "IMPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(8), dpPx(8), dpPx(14), dpPx(8))
        }
        val btnExport = TextView(context).apply {
            text = "EXPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dpPx(14), dpPx(8), dpPx(14), dpPx(8))
        }
        val footerSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val btnOk = TextView(context).apply {
            text = "OK"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dpPx(14), dpPx(8), dpPx(8), dpPx(8))
        }
        footer.addView(btnImport)
        footer.addView(btnExport)
        footer.addView(footerSpacer)
        footer.addView(btnOk)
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

        val popupW = ThemeManager.standardPopupWidth(context)
        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
        }

        lateinit var renderGrid: () -> Unit

        fun buildAsyncTile(
            cacheKey: String,
            isSelected: Boolean,
            showDeleteBadge: Boolean,
            loadBitmapAsync: (Context) -> Bitmap?,
            onTap: () -> Unit,
            onLongPress: (() -> Unit)? = null,
            onDelete: (() -> Unit)? = null
        ): FrameLayout {
            val frame = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                    setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                }
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(dark))
                    setStroke(
                        dpPx(if (isSelected) 3 else 1),
                        if (isSelected) accentBlue else ThemeManager.borderColor(dark)
                    )
                }
                setPadding(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
            }
            val iv = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.FIT_CENTER
                tag = cacheKey
            }
            val skeletonTv = TextView(context).apply {
                text = "SAMPLE"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                alpha = 0.45f
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val cached = generatedSampleCache[cacheKey]
            if (cached != null && !cached.isRecycled) {
                skeletonTv.visibility = View.GONE
                iv.setImageBitmap(cached)
            } else {
                frame.addView(skeletonTv)
                val appCtx = context.applicationContext
                val myGen = renderGen
                RenderCacheManager.renderExecutor.execute {
                    try {
                        if (dismissed.get() || myGen != renderGen) return@execute
                        val bmp = loadBitmapAsync(appCtx) ?: return@execute
                        iv.post {
                            if (!dismissed.get() && myGen == renderGen && dialog.isShowing && iv.tag == cacheKey && !bmp.isRecycled) {
                                skeletonTv.visibility = View.GONE
                                iv.setImageBitmap(bmp)
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
            frame.addView(iv)

            if (isSelected) {
                val badge = TextView(context).apply {
                    text = "✓"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setBackgroundColor(accentBlue)
                    layoutParams = FrameLayout.LayoutParams(dpPx(22), dpPx(22), Gravity.TOP or Gravity.END)
                }
                frame.addView(badge)
            }

            if (showDeleteBadge && onDelete != null) {
                val delBtn = TextView(context).apply {
                    text = "×"
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    setBackgroundColor(Color.parseColor("#CC111111"))
                    layoutParams = FrameLayout.LayoutParams(dpPx(24), dpPx(24), Gravity.BOTTOM or Gravity.END)
                    setOnClickListener { onDelete() }
                }
                frame.addView(delBtn)
            }

            frame.setOnClickListener { onTap() }
            if (onLongPress != null) {
                frame.setOnLongClickListener {
                    onLongPress()
                    true
                }
            }
            return frame
        }

        renderGrid = renderGridBlock@{
val gen = ++renderGen
            lineDefault.visibility = if (activeTab == 0) View.VISIBLE else View.INVISIBLE
            lineMine.visibility = if (activeTab == 1) View.VISIBLE else View.INVISIBLE
            tvDefault.setTextColor(if (activeTab == 0) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark))
            tvMine.setTextColor(if (activeTab == 1) ThemeManager.textPrimary(dark) else ThemeManager.textSecondary(dark))

            val isMine = activeTab == 1
            btnImport.visibility = if (isMine) View.VISIBLE else View.GONE
            btnExport.visibility = if (isMine) View.VISIBLE else View.GONE
            if (!isMine) selectedIds.clear()

            val showSelBar = isMine && selectedIds.isNotEmpty()
            selectionBar.visibility = if (showSelBar) View.VISIBLE else View.GONE
            tabsRow.visibility = if (showSelBar) View.INVISIBLE else View.VISIBLE
            if (showSelBar) {
                tvSelectionCount.text = "${selectedIds.size} selected"
            }

            grid.removeAllViews()
            val appCtx = context.applicationContext

            fun populateDefaultGrid(defaultStyles: List<SavedTextStyle>, assetStyles: List<AssetTextStyle>) {
                        if (dismissed.get() || gen != renderGen || !isActAlive()) return
                        grid.removeAllViews()
                        val tileSpecs = mutableListOf<Triple<String, (Context) -> Bitmap?, () -> Unit>>()
                        for (st in defaultStyles) {
                            val sample = st.applyTo(
                                TextLayer(
                                    id = st.id,
                                    name = "SAMPLE",
                                    x = tileW / 2f,
                                    y = tileH / 2f,
                                    text = "SAMPLE",
                                    fontSize = 46f
                                )
                            )
                            val key = "def_${themeTag}_${st.id}"
                            tileSpecs.add(Triple(key, { c -> getOrRenderSampleBitmap(c, key, sample) }) {
                                onApplySavedStyle(st)
                                dialog.dismiss()
                            })
                        }
                        for (ast in assetStyles) {
                            val key = "ast_${themeTag}_${ast.id}"
                            tileSpecs.add(Triple(key, { c ->
                                val thumb = ast.thumbUri?.let { PixelLabRenderer.loadBitmap(c, it) }
                                thumb?.also { if (!it.isRecycled) generatedSampleCache[key] = it } ?: getOrRenderSampleBitmap(
                                    c,
                                    key,
                                    ast.template.copy(
                                        x = tileW / 2f,
                                        y = tileH / 2f,
                                        text = "SAMPLE",
                                        fontSize = 44f
                                    )
                                )
                            }) {
                                onApplyAssetStyle(ast)
                                dialog.dismiss()
                            })
                        }
                        for (i in tileSpecs.indices step 2) {
                            val row = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                )
                            }
                            val first = tileSpecs[i]
                            row.addView(buildAsyncTile(first.first, isSelected = false, showDeleteBadge = false, loadBitmapAsync = first.second, onTap = first.third))
                            if (i + 1 < tileSpecs.size) {
                                val second = tileSpecs[i + 1]
                                row.addView(buildAsyncTile(second.first, isSelected = false, showDeleteBadge = false, loadBitmapAsync = second.second, onTap = second.third))
                            } else {
                                row.addView(View(context).apply {
                                    layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                                        setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                                    }
                                })
                            }
                            grid.addView(row)
                        }
            }

            fun populateMyStylesGrid(myStyles: List<SavedTextStyle>) {
                        if (dismissed.get() || gen != renderGen || !isActAlive()) return
                        cachedMyStyles = myStyles
                        cachedMyStylesList = myStyles
                        grid.removeAllViews()
                        if (myStyles.isEmpty()) {
                            grid.addView(TextView(context).apply {
                                text = "No saved styles yet.\nUse Styles -> save to save a style or tap IMPORT to load a .json file."
                                textSize = 13f
                                gravity = Gravity.CENTER
                                setTextColor(ThemeManager.textSecondary(dark))
                                setPadding(dpPx(16), dpPx(40), dpPx(16), dpPx(40))
                            })
                        } else {
                            for (i in myStyles.indices step 2) {
                                val row = LinearLayout(context).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    layoutParams = LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    )
                                }
                                for (col in 0..1) {
                                    val idx = i + col
                                    if (idx < myStyles.size) {
                                        val st = myStyles[idx]
                                        val sample = st.applyTo(
                                            TextLayer(
                                                id = st.id,
                                                name = "SAMPLE",
                                                x = tileW / 2f,
                                                y = tileH / 2f,
                                                text = "SAMPLE",
                                                fontSize = 46f
                                            )
                                        )
                                        val key = "my_${themeTag}_${st.id}_${st.hashCode()}"
                                        val isSel = selectedIds.contains(st.id)
                                        row.addView(
                                            buildAsyncTile(
                                                cacheKey = key,
                                                isSelected = isSel,
                                                showDeleteBadge = true,
                                                loadBitmapAsync = { c -> getOrRenderSampleBitmap(c, key, sample) },
                                                onTap = {
                                                    if (selectedIds.isNotEmpty()) {
                                                        if (!selectedIds.add(st.id)) selectedIds.remove(st.id)
                                                        renderGrid()
                                                    } else {
                                                        onApplySavedStyle(st)
                                                        dialog.dismiss()
                                                    }
                                                },
                                                onLongPress = {
                                                    if (!selectedIds.add(st.id)) selectedIds.remove(st.id)
                                                    renderGrid()
                                                },
                                                onDelete = {
                                                    selectedIds.remove(st.id)
                                                    RenderCacheManager.ioExecutor.execute {
                                                        try {
                                                            val remaining = JsonPresetCodec.loadMyStyles(appCtx).filterNot { it.id == st.id }
                                                            JsonPresetCodec.saveMyStyles(appCtx, remaining)
                                                            cachedMyStylesList = remaining
                                                            root.post {
                                                                if (!dismissed.get() && dialog.isShowing && isActAlive()) renderGrid()
                                                            }
                                                    
                                                        } catch (_: OutOfMemoryError) {
                                                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                            )
                                        )
                                    } else {
                                        row.addView(View(context).apply {
                                            layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                                                setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                                            }
                                        })
                                    }
                                }
                                grid.addView(row)
                            }
                        }
            }

            if (!isMine) {
                val cDef = cachedDefaultStylesList
                val cAst = cachedAssetStylesList
                if (cDef != null && cAst != null) {
                    populateDefaultGrid(cDef, cAst)
                    return@renderGridBlock
                }
            } else {
                val cMy = cachedMyStylesList
                if (cMy != null) {
                    populateMyStylesGrid(cMy)
                    return@renderGridBlock
                }
            }

            // Instant skeleton rows while loading from disk on first cold run
            for (r in 0..2) {
                val skRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                for (c in 0..1) {
                    skRow.addView(TextView(context).apply {
                        text = "SAMPLE"
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(ThemeManager.textSecondary(dark))
                        alpha = 0.35f
                        background = GradientDrawable().apply {
                            setColor(ThemeManager.panelSecondaryBg(dark))
                            setStroke(dpPx(1), ThemeManager.borderColor(dark))
                        }
                        layoutParams = LinearLayout.LayoutParams(0, dpPx(68), 1f).apply {
                            setMargins(dpPx(4), dpPx(4), dpPx(4), dpPx(4))
                        }
                    })
                }
                grid.addView(skRow)
            }

            RenderCacheManager.ioExecutor.execute {
                try {
                    if (dismissed.get() || gen != renderGen) return@execute
                    if (!isMine) {
                        val defaultStyles = JsonPresetCodec.referenceDefaultStyles.also { cachedDefaultStylesList = it }
                        val assetStyles = AssetRepository.loadTextStyles(appCtx).also { cachedAssetStylesList = it }
                        root.post {
                            if (!dialog.isShowing) return@post
                            populateDefaultGrid(defaultStyles, assetStyles)
                        }
                    } else {
                        val myStyles = JsonPresetCodec.loadMyStyles(appCtx).also { cachedMyStylesList = it }
                        root.post {
                            if (!dialog.isShowing) return@post
                            populateMyStylesGrid(myStyles)
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        }

        tabDefault.setOnClickListener {
            if (activeTab == 0) return@setOnClickListener
            activeTab = 0
            renderGrid()
        }
        tabMine.setOnClickListener {
            if (activeTab == 1) return@setOnClickListener
            activeTab = 1
            renderGrid()
        }
        btnSelectAll.setOnClickListener {
            val cur = cachedMyStyles
            if (cur.isNotEmpty()) {
                selectedIds.clear()
                selectedIds.addAll(cur.map { it.id })
                renderGrid()
            } else {
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val all = JsonPresetCodec.loadMyStyles(appCtx)
                        root.post {
                            if (dismissed.get() || !dialog.isShowing || !isActAlive()) return@post
                            cachedMyStyles = all
                            selectedIds.clear()
                            selectedIds.addAll(all.map { it.id })
                            renderGrid()
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
        }
        btnDeleteSelected.setOnClickListener {
            if (selectedIds.isNotEmpty()) {
                val appCtx = context.applicationContext
                val toDelete = selectedIds.toSet()
                selectedIds.clear()
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val remaining = JsonPresetCodec.loadMyStyles(appCtx).filterNot { toDelete.contains(it.id) }
                        JsonPresetCodec.saveMyStyles(appCtx, remaining)
                        root.post {
                            if (!dismissed.get() && dialog.isShowing && isActAlive()) {
                                cachedMyStyles = remaining
                                renderGrid()
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
        }
        btnClearSelection.setOnClickListener {
            selectedIds.clear()
            renderGrid()
        }
        btnImport.setOnClickListener {
            onRequestImportStyles(fixedDialogHeight) { imported ->
                if (imported.isNotEmpty()) {
                    val appCtx = context.applicationContext
                    RenderCacheManager.ioExecutor.execute {
                        try {
                            val merged = JsonPresetCodec.loadMyStyles(appCtx) + imported
                            JsonPresetCodec.saveMyStyles(appCtx, merged)
                            root.post {
                                if (dismissed.get() || !dialog.isShowing || !isActAlive()) return@post
                                cachedMyStyles = merged
                                activeTab = 1
                                renderGrid()
                                Toast.makeText(context, "Imported ${imported.size} style(s)", Toast.LENGTH_SHORT).show()
                            }
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                        } catch (_: Throwable) {}
                    }
                }
            }
        }
        btnExport.setOnClickListener {
            val openExport: (List<SavedTextStyle>) -> Unit = { styles ->
                if (styles.isEmpty()) {
                    Toast.makeText(context, "No styles in My Styles to export", Toast.LENGTH_SHORT).show()
                } else {
                    onRequestExportStyles(styles, LinkedHashSet(selectedIds), fixedDialogHeight)
                }
            }
            val snapshot = cachedMyStyles
            if (snapshot.isNotEmpty()) {
                openExport(snapshot)
            } else {
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val loaded = JsonPresetCodec.loadMyStyles(appCtx)
                        root.post {
                            if (!dismissed.get() && dialog.isShowing && isActAlive()) {
                                cachedMyStyles = loaded
                                openExport(loaded)
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            }
        }
        btnOk.setOnClickListener { dialog.dismiss() }

        dialog.setOnDismissListener {
            dismissed.set(true)
            renderGen++
            cachedBgBmp.set(null)
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(com.tzerone.tzphotoedit.R.style.TzDialogWindowAnim)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setGravity(Gravity.CENTER)
            setLayout(popupW, fixedDialogHeight)
        }
        // Open immediately and render style thumbnails on background threads
        dialog.show()
        renderGrid()
    }
}
