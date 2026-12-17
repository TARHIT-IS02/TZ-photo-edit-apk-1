package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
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
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.ShapeTemplateCodec
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.min
import kotlin.math.roundToInt

internal object ShapeTemplateBrowserDialog {

    private const val TILE_W = 240
    private const val TILE_H = 170
    private val persistentCache = ConcurrentHashMap<String, Bitmap>()

    fun invalidateCache() {
        val it = persistentCache.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (e.key.startsWith("shp_my_")) {
                it.remove()
            }
        }
    }

    fun showShapeTemplatesDialog(
        context: Context,
        project: ProjectState,
        onApplyTemplate: (SavedShapeTemplate) -> Unit,
        onRequestImportTemplates: (fixedDialogHeight: Int, onImported: (List<SavedShapeTemplate>) -> Unit) -> Unit,
        onRequestExportTemplates: (allMyTemplates: List<SavedShapeTemplate>, preselectedIds: Set<String>, fixedDialogHeight: Int) -> Unit
    ) {
        fun isActAlive(): Boolean = (context as? Activity)?.let { !it.isDestroyed && !it.isFinishing } ?: true
        if (!isActAlive()) return

        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        var activeTab = 0 // 0 = DEFAULT, 1 = MY TEMPLATES
        val selectedIds = LinkedHashSet<String>()
        var cachedMyTemplates: List<SavedShapeTemplate> = emptyList()

        val themeTag = if (dark) "d" else "l"
        val bgSig = "${themeTag}_${project.background.type.name}_${project.background.color}_${project.background.imageUri ?: ""}"
        val cachedBgBmp = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
        val dismissed = java.util.concurrent.atomic.AtomicBoolean(false)
        var renderGen = 0

        fun ensureBgBitmap(appCtx: Context): Bitmap? {
            cachedBgBmp.get()?.let { if (!it.isRecycled) return it }
            return synchronized(cachedBgBmp) {
                cachedBgBmp.get()?.let { if (!it.isRecycled) return@synchronized it }
                try {
                    val bmp = Bitmap.createBitmap(TILE_W, TILE_H, Bitmap.Config.ARGB_8888)
                    val bgCanvas = Canvas(bmp)
                    if (project.background.type == BackgroundType.TRANSPARENT) {
                        bgCanvas.drawColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                    } else {
                        PixelLabRenderer.renderBackground(appCtx, bgCanvas, project, TILE_W.toFloat(), TILE_H.toFloat())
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

        fun getOrRenderTemplateBitmap(appCtx: Context, cacheKey: String, template: SavedShapeTemplate): Bitmap? {
            persistentCache[cacheKey]?.let { if (!it.isRecycled) return it }
            if (dismissed.get()) return null
            val baseBg = ensureBgBitmap(appCtx) ?: return null
            if (baseBg.isRecycled || dismissed.get()) return null
            var bmp: Bitmap? = null
            return try {
                bmp = baseBg.copy(Bitmap.Config.ARGB_8888, true) ?: return null
                val c = Canvas(bmp)
                val maxPreviewW = TILE_W - 44f
                val maxPreviewH = TILE_H - 36f
                val scale = min(
                    maxPreviewW / template.width.coerceAtLeast(24f),
                    maxPreviewH / template.height.coerceAtLeast(24f)
                ).coerceAtMost(1.25f)
                val previewLayers = if (template.isGroupedTemplate) {
                    val cx = TILE_W * 0.5f
                    val cy = TILE_H * 0.5f
                    template.groupShapes.mapIndexed { idx, item ->
                        val scaledStroke = if (item.stroke.enabled) {
                            item.stroke.copy(width = (item.stroke.width * scale).coerceAtLeast(1f))
                        } else {
                            item.stroke
                        }
                        item.toNewShapeLayer(
                            x = cx + item.relX * scale,
                            y = cy + item.relY * scale,
                            id = "shp_prev_${template.id}_$idx"
                        ).copy(
                            width = (item.width * scale).coerceAtLeast(8f),
                            height = (item.height * scale).coerceAtLeast(8f),
                            rotation = item.rotation,
                            stroke = scaledStroke
                        )
                    }
                } else {
                    val pw = (template.width * scale).coerceAtLeast(24f)
                    val ph = (template.height * scale).coerceAtLeast(24f)
                    val scaledStroke = if (template.stroke.enabled) {
                        template.stroke.copy(width = (template.stroke.width * scale).coerceAtLeast(1f))
                    } else {
                        template.stroke
                    }
                    listOf(
                        template.toNewShapeLayer(
                            x = TILE_W * 0.5f,
                            y = TILE_H * 0.5f,
                            id = "shp_prev_${template.id}"
                        ).copy(
                            width = pw,
                            height = ph,
                            stroke = scaledStroke
                        )
                    )
                }
                val previewProj = ProjectState(
                    id = "shp_tpl_preview",
                    width = TILE_W,
                    height = TILE_H,
                    effects = EffectsState(vignetteEnabled = false),
                    layers = previewLayers
                )
                PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
                if (dismissed.get()) {
                    if (!bmp.isRecycled) bmp.recycle()
                    null
                } else {
                    persistentCache[cacheKey] = bmp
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
        val (tabMine, tvMine, lineMine) = buildTabView("MY TEMPLATES")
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
        val dialog = Dialog(context, R.style.TzFloatingDialog).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root)
            setCancelable(true)
            setCanceledOnTouchOutside(true)
            window?.let { win ->
                win.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                win.setLayout(popupW, fixedDialogHeight)
                win.setGravity(Gravity.CENTER)
                win.setWindowAnimations(R.style.TzDialogWindowAnim)
            }
            setOnDismissListener {
                dismissed.set(true)
                renderGen++
                cachedBgBmp.getAndSet(null)?.let {
                    if (!it.isRecycled) it.recycle()
                }
            }
        }
        btnOk.setOnClickListener { dialog.dismiss() }

        fun syncTabChrome() {
            val isDefault = activeTab == 0
            tvDefault.setTextColor(if (isDefault) accentBlue else ThemeManager.textSecondary(dark))
            lineDefault.visibility = if (isDefault) View.VISIBLE else View.INVISIBLE
            tvMine.setTextColor(if (!isDefault) accentBlue else ThemeManager.textSecondary(dark))
            lineMine.visibility = if (!isDefault) View.VISIBLE else View.INVISIBLE

            val hasSelection = activeTab == 1 && selectedIds.isNotEmpty()
            selectionBar.visibility = if (hasSelection) View.VISIBLE else View.GONE
            tabsRow.visibility = if (hasSelection) View.GONE else View.VISIBLE
            tvSelectionCount.text = "${selectedIds.size} selected"
            btnSelectAll.text = if (cachedMyTemplates.isNotEmpty() && selectedIds.size == cachedMyTemplates.size) "NONE" else "ALL"
            btnImport.visibility = if (activeTab == 1) View.VISIBLE else View.GONE
            btnExport.visibility = if (activeTab == 1) View.VISIBLE else View.GONE
        }

        fun renderTab() {
            syncTabChrome()
            grid.removeAllViews()
            val gen = ++renderGen
            val appCtx = context.applicationContext

            if (activeTab == 0) {
                val templates = ShapeTemplateCodec.referenceDefaultTemplates
                val pending = ArrayList<Triple<ImageView, String, SavedShapeTemplate>>()
                val cardH = dpPx(104)
                val cardRad = dpPx(10).toFloat()
                for (i in templates.indices step 2) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(8) }
                    }
                    for (j in 0..1) {
                        val idx = i + j
                        if (idx >= templates.size) {
                            row.addView(View(context).apply {
                                layoutParams = LinearLayout.LayoutParams(0, cardH, 1f).apply {
                                    if (j == 0) marginEnd = dpPx(4) else marginStart = dpPx(4)
                                }
                            })
                            continue
                        }
                        val tpl = templates[idx]
                        val card = FrameLayout(context).apply {
                            layoutParams = LinearLayout.LayoutParams(0, cardH, 1f).apply {
                                if (j == 0) marginEnd = dpPx(4) else marginStart = dpPx(4)
                            }
                            background = GradientDrawable().apply {
                                setColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                                cornerRadius = cardRad
                                setStroke(dpPx(1), ThemeManager.borderColor(dark))
                            }
                            clipToOutline = true
                            outlineProvider = object : ViewOutlineProvider() {
                                override fun getOutline(view: View, outline: Outline) {
                                    outline.setRoundRect(0, 0, view.width, view.height, cardRad)
                                }
                            }
                        }
                        val iv = ImageView(context).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                            scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                        val key = "shp_def_${tpl.id}_$bgSig"
                        val cached = persistentCache[key]?.takeIf { !it.isRecycled }
                        if (cached != null) iv.setImageBitmap(cached) else pending.add(Triple(iv, key, tpl))
                        card.addView(iv)

                        val tvName = TextView(context).apply {
                            text = tpl.name
                            textSize = 10.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE)
                            setBackgroundColor(Color.argb(140, 0, 0, 0))
                            setPadding(dpPx(6), dpPx(2), dpPx(6), dpPx(2))
                            gravity = Gravity.CENTER
                            isSingleLine = true
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                Gravity.BOTTOM
                            )
                        }
                        card.addView(tvName)

                        card.setOnClickListener {
                            onApplyTemplate(tpl)
                            dialog.dismiss()
                        }
                        row.addView(card)
                    }
                    grid.addView(row)
                }

                if (pending.isNotEmpty()) {
                    RenderCacheManager.ioExecutor.execute {
                        for ((iv, key, tpl) in pending) {
                            if (dismissed.get() || gen != renderGen) break
                            val bmp = getOrRenderTemplateBitmap(appCtx, key, tpl) ?: continue
                            RenderCacheManager.postMain {
                                if (!dismissed.get() && isActAlive() && gen == renderGen && !bmp.isRecycled) {
                                    iv.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            } else {
                val myTemplates = ShapeTemplateCodec.loadMyTemplates(context)
                cachedMyTemplates = myTemplates
                selectedIds.retainAll(myTemplates.mapTo(HashSet()) { it.id })
                syncTabChrome()

                if (myTemplates.isEmpty()) {
                    val empty = TextView(context).apply {
                        text = "No saved shape templates yet.\n\nSelect any shape and tap Styles → Save, or tap IMPORT below to load a .json template pack."
                        textSize = 13.5f
                        setTextColor(ThemeManager.textSecondary(dark))
                        gravity = Gravity.CENTER
                        setPadding(dpPx(16), dpPx(36), dpPx(16), dpPx(24))
                    }
                    grid.addView(empty)
                    return
                }

                val pending = ArrayList<Triple<ImageView, String, SavedShapeTemplate>>()
                val cardH = dpPx(104)
                val cardRad = dpPx(10).toFloat()
                for (i in myTemplates.indices step 2) {
                    val row = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dpPx(8) }
                    }
                    for (j in 0..1) {
                        val idx = i + j
                        if (idx >= myTemplates.size) {
                            row.addView(View(context).apply {
                                layoutParams = LinearLayout.LayoutParams(0, cardH, 1f).apply {
                                    if (j == 0) marginEnd = dpPx(4) else marginStart = dpPx(4)
                                }
                            })
                            continue
                        }
                        val tpl = myTemplates[idx]
                        val isSelected = tpl.id in selectedIds
                        val card = FrameLayout(context).apply {
                            layoutParams = LinearLayout.LayoutParams(0, cardH, 1f).apply {
                                if (j == 0) marginEnd = dpPx(4) else marginStart = dpPx(4)
                            }
                            background = GradientDrawable().apply {
                                setColor(if (dark) Color.parseColor("#2A2A30") else Color.parseColor("#E5E7EB"))
                                cornerRadius = cardRad
                                setStroke(
                                    dpPx(if (isSelected) 2 else 1),
                                    if (isSelected) accentBlue else ThemeManager.borderColor(dark)
                                )
                            }
                            clipToOutline = true
                            outlineProvider = object : ViewOutlineProvider() {
                                override fun getOutline(view: View, outline: Outline) {
                                    outline.setRoundRect(0, 0, view.width, view.height, cardRad)
                                }
                            }
                        }
                        val iv = ImageView(context).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.MATCH_PARENT
                            )
                            scaleType = ImageView.ScaleType.CENTER_CROP
                        }
                        val key = "shp_my_${tpl.id}_$bgSig"
                        val cached = persistentCache[key]?.takeIf { !it.isRecycled }
                        if (cached != null) iv.setImageBitmap(cached) else pending.add(Triple(iv, key, tpl))
                        card.addView(iv)

                        val tvName = TextView(context).apply {
                            text = tpl.name
                            textSize = 10.5f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(Color.WHITE)
                            setBackgroundColor(Color.argb(140, 0, 0, 0))
                            setPadding(dpPx(6), dpPx(2), dpPx(6), dpPx(2))
                            gravity = Gravity.CENTER
                            isSingleLine = true
                            layoutParams = FrameLayout.LayoutParams(
                                FrameLayout.LayoutParams.MATCH_PARENT,
                                FrameLayout.LayoutParams.WRAP_CONTENT,
                                Gravity.BOTTOM
                            )
                        }
                        card.addView(tvName)

                        if (isSelected) {
                            val badge = TextView(context).apply {
                                text = "✓"
                                textSize = 11f
                                typeface = Typeface.DEFAULT_BOLD
                                setTextColor(Color.WHITE)
                                gravity = Gravity.CENTER
                                background = GradientDrawable().apply {
                                    shape = GradientDrawable.OVAL
                                    setColor(accentBlue)
                                }
                                layoutParams = FrameLayout.LayoutParams(dpPx(22), dpPx(22), Gravity.TOP or Gravity.END).apply {
                                    setMargins(0, dpPx(6), dpPx(6), 0)
                                }
                            }
                            card.addView(badge)
                        }

                        card.setOnClickListener {
                            if (selectedIds.isNotEmpty()) {
                                if (tpl.id in selectedIds) selectedIds.remove(tpl.id) else selectedIds.add(tpl.id)
                                renderTab()
                            } else {
                                onApplyTemplate(tpl)
                                dialog.dismiss()
                            }
                        }
                        card.setOnLongClickListener {
                            if (tpl.id in selectedIds) selectedIds.remove(tpl.id) else selectedIds.add(tpl.id)
                            renderTab()
                            true
                        }
                        row.addView(card)
                    }
                    grid.addView(row)
                }

                if (pending.isNotEmpty()) {
                    RenderCacheManager.ioExecutor.execute {
                        for ((iv, key, tpl) in pending) {
                            if (dismissed.get() || gen != renderGen) break
                            val bmp = getOrRenderTemplateBitmap(appCtx, key, tpl) ?: continue
                            RenderCacheManager.postMain {
                                if (!dismissed.get() && isActAlive() && gen == renderGen && !bmp.isRecycled) {
                                    iv.setImageBitmap(bmp)
                                }
                            }
                        }
                    }
                }
            }
        }

        tabDefault.setOnClickListener {
            if (activeTab != 0) {
                activeTab = 0
                selectedIds.clear()
                renderTab()
            }
        }
        tabMine.setOnClickListener {
            if (activeTab != 1) {
                activeTab = 1
                renderTab()
            }
        }
        btnSelectAll.setOnClickListener {
            if (selectedIds.size == cachedMyTemplates.size) {
                selectedIds.clear()
            } else {
                selectedIds.clear()
                cachedMyTemplates.forEach { selectedIds.add(it.id) }
            }
            renderTab()
        }
        btnClearSelection.setOnClickListener {
            selectedIds.clear()
            renderTab()
        }
        btnDeleteSelected.setOnClickListener {
            val count = selectedIds.size
            if (count == 0) return@setOnClickListener
            DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Delete Templates",
                message = "Delete $count selected shape template${if (count == 1) "" else "s"}?"
            ) {
                val remaining = cachedMyTemplates.filterNot { it.id in selectedIds }
                ShapeTemplateCodec.saveMyTemplates(context, remaining)
                selectedIds.clear()
                invalidateCache()
                renderTab()
            }
        }
        btnImport.setOnClickListener {
            onRequestImportTemplates(fixedDialogHeight) { imported ->
                val merged = ShapeTemplateCodec.loadMyTemplates(context) + imported
                ShapeTemplateCodec.saveMyTemplates(context, merged)
                invalidateCache()
                activeTab = 1
                renderTab()
                Toast.makeText(context, "Imported ${imported.size} shape template(s)", Toast.LENGTH_SHORT).show()
            }
        }
        btnExport.setOnClickListener {
            val all = ShapeTemplateCodec.loadMyTemplates(context)
            if (all.isEmpty()) {
                Toast.makeText(context, "No saved shape templates to export", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            onRequestExportTemplates(all, selectedIds.toSet(), fixedDialogHeight)
        }

        renderTab()
        dialog.show()
    }
}
