package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.BrushPackRepository
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Interactive Brush Picker controller inside the Brush tool:
 * - Compact unified container matching StylesBrowserDialog dimensions & footer layout
 * - DEFAULT (Favorites + Procedural) and MY BRUSHES (Imported/Custom) tabs
 * - Long-press multi-select header bar (ALL, FAV, DELETE, CANCEL)
 * - Multi-format Import (.abr, .ai, .svg, .zip, .brushpack) & Export (.abr, .zip, .brushpack)
 */
object BrushPickerController {

    internal enum class ExportFormat(val ext: String, val label: String, val desc: String, val mime: String) {
        ABR("abr", "Photoshop (.abr)", "ABR v6.2 sampled brushes", "application/octet-stream"),
        AI_ZIP("zip", "Illustrator Pack (.zip)", "Vector SVG + PNG brush tips", "application/zip"),
        BRUSHPACK("brushpack", "TZ Brush Pack (.brushpack)", "Native lossless tip archive", "application/octet-stream")
    }

    internal val strokeThumbCache = object : LruCache<String, Bitmap>(160) {}

    internal fun dp(context: Context, v: Int): Int = DialogUiHelpers.dp(context, v)

    internal fun isContextAlive(context: Context): Boolean {
        val act = context as? Activity
        return act == null || (!act.isDestroyed && !act.isFinishing)
    }

    fun show(
        context: Context,
        currentPresetId: String,
        brushColor: Int,
        onSelect: (BrushEngine.BrushPreset) -> Unit
    ) {
        if (!isContextAlive(context)) return
        BrushPackRepository.ensureLoaded(context)

        val dark = ThemeManager.isDark(context)
        val accentTeal = ThemeManager.accentPrimary(dark)
        val accentBlue = ThemeManager.accentBlue(dark)
        val slateText = ThemeManager.textPrimary(dark)
        val mutedText = ThemeManager.textSecondary(dark)
        val surfaceBg = ThemeManager.panelSecondaryBg(dark)
        val borderStroke = ThemeManager.borderColor(dark)
        val danger = ThemeManager.dangerColor(dark)

        val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)
        val popupW = ThemeManager.standardPopupWidth(context)
        val cornerRad = dp(context, 14).toFloat()

        var activePresetId = currentPresetId
        val initialIsCustom = !BrushPackRepository.isBuiltIn(currentPresetId) &&
            BrushPackRepository.getCustomPresets(context).any { it.id == currentPresetId }
        var activeTab = if (initialIsCustom) 1 else 0 // 0 = DEFAULT, 1 = MY BRUSHES
        val selectedIds = LinkedHashSet<String>()
        val dismissed = AtomicBoolean(false)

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

        // Top 48dp header: Tabs (DEFAULT / MY BRUSHES) swapped with Selection Bar on long-press
        val tabsHeaderHost = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 48))
        }
        val tabsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(surfaceBg)
        }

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
                setTextColor(mutedText)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            val line = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 3))
                setBackgroundColor(accentBlue)
            }
            tab.addView(tv)
            tab.addView(line)
            return Triple(tab, tv, line)
        }

        val (tabDefault, tvDefault, lineDefault) = buildTabView("DEFAULT")
        val (tabMine, tvMine, lineMine) = buildTabView("MY BRUSHES")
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
            setPadding(dp(context, 12), 0, dp(context, 12), 0)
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
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
        }
        val btnFavSelected = TextView(context).apply {
            text = "★ FAV"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
        }
        val btnDeleteSelected = TextView(context).apply {
            text = "DELETE"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(danger)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
        }
        val btnClearSelection = TextView(context).apply {
            text = "CANCEL"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(mutedText)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 4), dp(context, 4))
        }
        selectionBar.addView(tvSelectionCount)
        selectionBar.addView(btnSelectAll)
        selectionBar.addView(btnFavSelected)
        selectionBar.addView(btnDeleteSelected)
        selectionBar.addView(btnClearSelection)
        tabsHeaderHost.addView(selectionBar)
        contentCol.addView(tabsHeaderHost)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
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
        val gridSectionsHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 12))
        }
        scroll.addView(gridSectionsHost)
        contentCol.addView(scroll)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(context, 1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        // Bottom 54dp footer matching StylesBrowserDialog: IMPORT | EXPORT | (spacer) | OK
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(context, 54)
            )
            setBackgroundColor(ThemeManager.cardBg(dark))
            setPadding(dp(context, 16), 0, dp(context, 16), 0)
        }
        val btnImport = TextView(context).apply {
            text = "IMPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dp(context, 8), dp(context, 8), dp(context, 14), dp(context, 8))
        }
        val btnExport = TextView(context).apply {
            text = "EXPORT"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentTeal)
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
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
            setPadding(dp(context, 14), dp(context, 8), dp(context, 8), dp(context, 8))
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
                    setStroke(dp(context, 1), ThemeManager.dividerColor(true))
                }
            })
        }

        val dialog = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(root, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
            setCanceledOnTouchOutside(true)
        }

        lateinit var rebuildContent: () -> Unit

        fun exitMultiSelect() {
            if (selectedIds.isEmpty()) return
            selectedIds.clear()
            rebuildContent()
        }

        fun currentTabPresets(): List<BrushEngine.BrushPreset> {
            val all = BrushPackRepository.getAllPresets(context)
            return if (activeTab == 0) {
                all.filter { BrushPackRepository.isBuiltIn(it.id) }
            } else {
                all.filter { !BrushPackRepository.isBuiltIn(it.id) }
            }
        }

        fun triggerImportFlow() {
            val hook = AppStorageManager.BrushBridge.requestImportBrushFiles
            if (hook == null) {
                Toast.makeText(context, "File picker unavailable", Toast.LENGTH_SHORT).show()
                return
            }
            hook { files ->
                if (!isContextAlive(context) || dismissed.get()) return@hook
                if (files.isEmpty()) {
                    Toast.makeText(context, "Could not read selected brush file(s)", Toast.LENGTH_SHORT).show()
                    return@hook
                }
                val progDlg = showIndeterminateProgress(context, "Reading Brushes", "Parsing ${files.size} file(s)...")
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    val allParsed = ArrayList<BrushPackCodec.ImportedBrushTip>()
                    val allWarnings = ArrayList<String>()
                    try {
                        for ((fileName, bytes) in files) {
                            val res = runCatching {
                                BrushPackCodec.parseAnyBrushFile(fileName, bytes, BrushPackRepository)
                            }.getOrElse { err ->
                                BrushPackCodec.BrushParseResult(
                                    emptyList(),
                                    listOf("$fileName: ${err.message ?: "Corrupt file"}")
                                )
                            }
                            allParsed.addAll(res.brushes)
                            allWarnings.addAll(res.warnings)
                        }
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {
                    } finally {
                        RenderCacheManager.postMain {
                            runCatching { progDlg.dismiss() }
                            if (!isContextAlive(context) || dismissed.get()) return@postMain
                            if (allParsed.isEmpty()) {
                                val reason = allWarnings.firstOrNull() ?: "No supported brush tips found"
                                Toast.makeText(context, reason, Toast.LENGTH_LONG).show()
                                return@postMain
                            }
                            showImportPreviewDialog(
                                context = context,
                                parsed = allParsed,
                                warnings = allWarnings,
                                previewColor = if (Color.alpha(brushColor) < 40) slateText else brushColor,
                                fixedDialogHeight = fixedDialogHeight
                            ) { selectedTips, strategy ->
                                val saveProg = showIndeterminateProgress(
                                    context,
                                    "Saving Brushes",
                                    "Storing ${selectedTips.size} brush(es)..."
                                )
                                RenderCacheManager.ioExecutor.execute {
                                    var summary: BrushPackRepository.ImportSummary? = null
                                    try {
                                        summary = BrushPackRepository.addImportedBrushes(appCtx, selectedTips, strategy)
                                    } catch (_: OutOfMemoryError) {
                                        PixelLabRenderer.trimMemoryCritical()
                                    } catch (_: Throwable) {
                                    } finally {
                                        RenderCacheManager.postMain {
                                            runCatching { saveProg.dismiss() }
                                            if (!isContextAlive(context) || dismissed.get()) return@postMain
                                            if (summary != null) {
                                                val msgParts = ArrayList<String>()
                                                if (summary.added > 0) msgParts.add("${summary.added} added")
                                                if (summary.replaced > 0) msgParts.add("${summary.replaced} replaced")
                                                if (summary.skipped > 0) msgParts.add("${summary.skipped} skipped")
                                                Toast.makeText(
                                                    context,
                                                    if (msgParts.isEmpty()) "No changes" else "Brushes: ${msgParts.joinToString(", ")}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                activeTab = 1
                                                rebuildContent()
                                            } else {
                                                Toast.makeText(context, "Failed to save brushes", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun triggerExportFlow(explicitSelection: List<BrushEngine.BrushPreset>?) {
            val allPresets = BrushPackRepository.getAllPresets(context)
            val customPresets = BrushPackRepository.getCustomPresets(context)
            showExportChooserDialog(
                context = context,
                explicitSelection = explicitSelection,
                customPresets = customPresets,
                allPresets = allPresets,
                fixedDialogHeight = fixedDialogHeight
            ) { targets, format, shareImmediately ->
                if (targets.isEmpty()) {
                    Toast.makeText(context, "Select at least 1 brush to export", Toast.LENGTH_SHORT).show()
                    return@showExportChooserDialog
                }
                val prog = showIndeterminateProgress(context, "Exporting Brushes", "Preparing ${targets.size} brush(es)...")
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    var encoded: ByteArray? = null
                    try {
                        encoded = runCatching {
                            val tips = BrushPackRepository.toExportableTips(appCtx, targets)
                            if (tips.isEmpty()) return@runCatching null
                            when (format) {
                                ExportFormat.ABR -> BrushPackCodec.encodeAbrBytes(tips)
                                ExportFormat.AI_ZIP -> BrushPackCodec.encodeIllustratorZip(tips, BrushPackRepository)
                                ExportFormat.BRUSHPACK -> BrushPackCodec.encodeBrushPackBytes(tips, BrushPackRepository)
                            }
                        }.getOrNull()
                    } catch (_: OutOfMemoryError) {
                        PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {
                    } finally {
                        RenderCacheManager.postMain {
                            runCatching { prog.dismiss() }
                            if (!isContextAlive(context) || dismissed.get()) return@postMain
                            val bytes = encoded
                            if (bytes == null || bytes.isEmpty()) {
                                Toast.makeText(context, "Failed to encode brush pack", Toast.LENGTH_SHORT).show()
                                return@postMain
                            }
                            val base = if (targets.size == 1) {
                                AppStorageManager.sanitizeFileName(targets.first().name, "brush")
                            } else {
                                "TZ_Brushes_${targets.size}"
                            }
                            val fileName = "$base.${format.ext}"
                            if (shareImmediately) {
                                AppStorageManager.BrushBridge.requestShareBrushFile?.invoke(fileName, format.mime, bytes)
                                    ?: Toast.makeText(context, "Share unavailable", Toast.LENGTH_SHORT).show()
                            } else {
                                val saveHook = AppStorageManager.BrushBridge.requestExportBrushFile
                                if (saveHook == null) {
                                    Toast.makeText(context, "Save picker unavailable", Toast.LENGTH_SHORT).show()
                                } else {
                                    saveHook(fileName, format.mime, bytes) { ok ->
                                        if (ok && selectedIds.isNotEmpty()) {
                                            exitMultiSelect()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun deleteCustomIds(targetIds: List<String>) {
            if (targetIds.isEmpty()) return
            val prog = showIndeterminateProgress(context, "Deleting Brushes", "Removing ${targetIds.size} brush(es)...")
            val appCtx = context.applicationContext
            RenderCacheManager.ioExecutor.execute {
                var removed = 0
                try {
                    removed = BrushPackRepository.deleteCustomBrushes(appCtx, targetIds)
                } catch (_: OutOfMemoryError) {
                    PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {
                } finally {
                    RenderCacheManager.postMain {
                        runCatching { prog.dismiss() }
                        if (!isContextAlive(context) || dismissed.get()) return@postMain
                        selectedIds.removeAll(targetIds.toSet())
                        if (activePresetId in targetIds) {
                            activePresetId = BrushEngine.PRESETS.first().id
                            onSelect(BrushEngine.PRESETS.first())
                        }
                        if (removed > 0) {
                            Toast.makeText(context, "Deleted $removed custom brush(es)", Toast.LENGTH_SHORT).show()
                        }
                        rebuildContent()
                    }
                }
            }
        }

        fun confirmDeleteSelected() {
            val allPresets = BrushPackRepository.getAllPresets(context)
            val customTargets = allPresets.filter { it.id in selectedIds && !BrushPackRepository.isBuiltIn(it.id) }
            val builtinSkipped = selectedIds.count { BrushPackRepository.isBuiltIn(it) }
            if (customTargets.isEmpty()) {
                Toast.makeText(context, "Built-in preset brushes cannot be deleted", Toast.LENGTH_SHORT).show()
                return
            }
            val extraNote = if (builtinSkipped > 0) "\n($builtinSkipped built-in preset(s) will be kept safe.)" else ""
            DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Delete Custom Brushes",
                message = "Delete ${customTargets.size} imported brush(es)?$extraNote",
                isNested = true,
                confirmLabel = "DELETE",
                destructive = true
            ) {
                deleteCustomIds(customTargets.map { it.id })
            }
        }

        rebuildContent = {
            if (!dismissed.get() && isContextAlive(context)) {
                gridSectionsHost.removeAllViews()

                val isMine = activeTab == 1
                lineDefault.visibility = if (!isMine) View.VISIBLE else View.INVISIBLE
                lineMine.visibility = if (isMine) View.VISIBLE else View.INVISIBLE
                tvDefault.setTextColor(if (!isMine) slateText else mutedText)
                tvMine.setTextColor(if (isMine) slateText else mutedText)

                val allPresets = BrushPackRepository.getAllPresets(context)
                val favIds = BrushPackRepository.getFavoriteIds(context)
                val tabPresets = if (!isMine) {
                    allPresets.filter { BrushPackRepository.isBuiltIn(it.id) }
                } else {
                    allPresets.filter { !BrushPackRepository.isBuiltIn(it.id) }
                }

                // Prune any stale IDs no longer in current list
                val validIds = allPresets.mapTo(HashSet()) { it.id }
                selectedIds.retainAll(validIds)

                val multiSelectMode = selectedIds.isNotEmpty()
                selectionBar.visibility = if (multiSelectMode) View.VISIBLE else View.GONE
                tabsRow.visibility = if (multiSelectMode) View.INVISIBLE else View.VISIBLE

                if (multiSelectMode) {
                    tvSelectionCount.text = "${selectedIds.size} selected"
                    val tabAllSelected = tabPresets.isNotEmpty() && tabPresets.all { it.id in selectedIds }
                    btnSelectAll.text = if (tabAllSelected) "NONE" else "ALL"
                    val selectedList = allPresets.filter { it.id in selectedIds }
                    val allFav = selectedList.isNotEmpty() && selectedList.all { it.id in favIds }
                    btnFavSelected.text = if (allFav) "UNSTAR" else "★ FAV"
                    val hasCustomSelected = selectedList.any { !BrushPackRepository.isBuiltIn(it.id) }
                    btnDeleteSelected.visibility = if (hasCustomSelected) View.VISIBLE else View.GONE
                }

                val previewColor = if (Color.alpha(brushColor) < 40) slateText else brushColor

                if (isMine && tabPresets.isEmpty()) {
                    gridSectionsHost.addView(TextView(context).apply {
                        text = "No imported brushes yet.\nTap IMPORT below to load .abr, .svg, .zip, or .brushpack files."
                        textSize = 13f
                        gravity = Gravity.CENTER
                        setTextColor(mutedText)
                        setPadding(dp(context, 16), dp(context, 48), dp(context, 16), dp(context, 48))
                    })
                } else {
                    val sections = ArrayList<Pair<String, List<BrushEngine.BrushPreset>>>()
                    val favoritesInTab = tabPresets.filter { it.id in favIds }
                    if (favoritesInTab.isNotEmpty()) {
                        sections.add("★ Favorites" to favoritesInTab)
                    }
                    val grouped = tabPresets.groupBy { it.category }
                    for ((cat, list) in grouped) {
                        sections.add(cat to list)
                    }

                    for ((cat, list) in sections) {
                        gridSectionsHost.addView(TextView(context).apply {
                            text = cat
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            setTextColor(mutedText)
                            setPadding(dp(context, 4), dp(context, 6), 0, dp(context, 4))
                        })

                        val grid = GridLayout(context).apply {
                            columnCount = 3
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            )
                        }

                        for (preset in list) {
                            val isFav = preset.id in favIds
                            val isChecked = preset.id in selectedIds
                            val isActive = preset.id == activePresetId
                            val highlighted = if (multiSelectMode) isChecked else isActive
                            val strokeColor = when {
                                isChecked -> accentBlue
                                isActive -> accentTeal
                                else -> borderStroke
                            }
                            val strokeWidth = dp(context, if (isChecked) 3 else if (isActive) 2 else 1)

                            val cardWrap = FrameLayout(context).apply {
                                layoutParams = GridLayout.LayoutParams().apply {
                                    width = 0
                                    height = GridLayout.LayoutParams.WRAP_CONTENT
                                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                                    setMargins(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
                                }
                            }

                            val item = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER
                                setPadding(dp(context, 6), dp(context, 7), dp(context, 6), dp(context, 6))
                                background = GradientDrawable().apply {
                                    setColor(if (highlighted) ThemeManager.accentSoftBg(dark) else surfaceBg)
                                    cornerRadius = dp(context, 8).toFloat()
                                    setStroke(strokeWidth, strokeColor)
                                }
                                layoutParams = FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.MATCH_PARENT,
                                    FrameLayout.LayoutParams.WRAP_CONTENT
                                )
                                setOnClickListener {
                                    if (multiSelectMode) {
                                        if (!selectedIds.add(preset.id)) {
                                            selectedIds.remove(preset.id)
                                        }
                                        rebuildContent()
                                    } else {
                                        onSelect(preset)
                                        dialog.dismiss()
                                    }
                                }
                                setOnLongClickListener { v ->
                                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    if (!selectedIds.add(preset.id)) {
                                        selectedIds.remove(preset.id)
                                    }
                                    rebuildContent()
                                    true
                                }
                            }

                            val pw = dp(context, 78)
                            val ph = dp(context, 34)
                            val tipMod = preset.customTipPath?.let { path ->
                                runCatching { File(path).lastModified() }.getOrDefault(0L)
                            } ?: 0L
                            val thumbKey = "${preset.id}|${preset.defaultHardness}|${preset.spacing}|$tipMod|$previewColor|${pw}x$ph"
                            val cachedBmp = strokeThumbCache.get(thumbKey)?.takeIf { !it.isRecycled }
                            val thumbIv = ImageView(context).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    ph
                                )
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                tag = thumbKey
                                if (cachedBmp != null) {
                                    setImageBitmap(cachedBmp)
                                }
                            }
                            if (cachedBmp == null) {
                                RenderCacheManager.ioExecutor.execute {
                                    try {
                                        if (dismissed.get()) return@execute
                                        val rendered = runCatching {
                                            BrushEngine.drawBrushStrokePreview(pw, ph, preset, previewColor)
                                        }.getOrNull()
                                        if (rendered != null && !rendered.isRecycled) {
                                            strokeThumbCache.put(thumbKey, rendered)
                                            RenderCacheManager.postMain {
                                                if (!dismissed.get() && isContextAlive(context) && dialog.isShowing && thumbIv.tag == thumbKey && !rendered.isRecycled) {
                                                    thumbIv.setImageBitmap(rendered)
                                                }
                                            }
                                        }
                                    } catch (_: OutOfMemoryError) {
                                        PixelLabRenderer.trimMemoryCritical()
                                    } catch (_: Throwable) {}
                                }
                            }
                            item.addView(thumbIv)
                            item.addView(TextView(context).apply {
                                text = preset.name
                                textSize = 11f
                                typeface = if (highlighted) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                                setTextColor(if (highlighted) (if (isChecked) accentBlue else accentTeal) else slateText)
                                gravity = Gravity.CENTER
                                isSingleLine = true
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(0, dp(context, 3), 0, 0)
                            })
                            cardWrap.addView(item)

                            if (isChecked) {
                                cardWrap.addView(TextView(context).apply {
                                    text = "✓"
                                    textSize = 10.5f
                                    typeface = Typeface.DEFAULT_BOLD
                                    setTextColor(Color.WHITE)
                                    gravity = Gravity.CENTER
                                    setBackgroundColor(accentBlue)
                                    layoutParams = FrameLayout.LayoutParams(dp(context, 20), dp(context, 20), Gravity.TOP or Gravity.END)
                                })
                            } else if (isFav) {
                                cardWrap.addView(TextView(context).apply {
                                    text = "★"
                                    textSize = 10f
                                    setTextColor(accentTeal)
                                    layoutParams = FrameLayout.LayoutParams(
                                        FrameLayout.LayoutParams.WRAP_CONTENT,
                                        FrameLayout.LayoutParams.WRAP_CONTENT,
                                        Gravity.TOP or Gravity.END
                                    ).apply {
                                        topMargin = dp(context, 3)
                                        marginEnd = dp(context, 5)
                                    }
                                })
                            }

                            if (isMine && !BrushPackRepository.isBuiltIn(preset.id) && !multiSelectMode) {
                                cardWrap.addView(TextView(context).apply {
                                    text = "×"
                                    textSize = 13f
                                    typeface = Typeface.DEFAULT_BOLD
                                    setTextColor(Color.WHITE)
                                    gravity = Gravity.CENTER
                                    setBackgroundColor(Color.parseColor("#CC111111"))
                                    layoutParams = FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.BOTTOM or Gravity.END)
                                    setOnClickListener {
                                        deleteCustomIds(listOf(preset.id))
                                    }
                                })
                            }

                            grid.addView(cardWrap)
                        }
                        gridSectionsHost.addView(grid)
                    }
                }
            }
        }

        tabDefault.setOnClickListener {
            if (activeTab == 0) return@setOnClickListener
            activeTab = 0
            selectedIds.clear()
            rebuildContent()
        }
        tabMine.setOnClickListener {
            if (activeTab == 1) return@setOnClickListener
            activeTab = 1
            selectedIds.clear()
            rebuildContent()
        }
        btnSelectAll.setOnClickListener {
            val tabList = currentTabPresets()
            if (tabList.isEmpty()) return@setOnClickListener
            val allOn = tabList.all { it.id in selectedIds }
            if (allOn) {
                selectedIds.removeAll(tabList.mapTo(HashSet()) { it.id })
            } else {
                selectedIds.addAll(tabList.map { it.id })
            }
            rebuildContent()
        }
        btnFavSelected.setOnClickListener {
            if (selectedIds.isEmpty()) return@setOnClickListener
            val starred = BrushPackRepository.toggleFavorites(context, selectedIds)
            Toast.makeText(
                context,
                if (starred) "Added to Favorites" else "Removed from Favorites",
                Toast.LENGTH_SHORT
            ).show()
            rebuildContent()
        }
        btnDeleteSelected.setOnClickListener {
            confirmDeleteSelected()
        }
        btnClearSelection.setOnClickListener {
            exitMultiSelect()
        }

        btnImport.setOnClickListener {
            triggerImportFlow()
        }
        btnExport.setOnClickListener {
            val allPresets = BrushPackRepository.getAllPresets(context)
            val explicit = if (selectedIds.isNotEmpty()) {
                allPresets.filter { it.id in selectedIds }
            } else null
            triggerExportFlow(explicit)
        }
        btnOk.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            dismissed.set(true)
        }
        dialog.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && selectedIds.isNotEmpty()) {
                exitMultiSelect()
                true
            } else {
                false
            }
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
        rebuildContent()
    }

    internal fun EditText.singleLineCompat() {
        maxLines = 1
        isSingleLine = true
    }

    internal fun showIndeterminateProgress(context: Context, title: String, message: String): Dialog {
        val dark = ThemeManager.isDark(context)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), dp(context, 8), dp(context, 4), dp(context, 8))
        }
        row.addView(ProgressBar(context).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(dp(context, 28), dp(context, 28)).apply {
                marginEnd = dp(context, 12)
            }
        })
        row.addView(TextView(context).apply {
            text = message
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = true,
            footerActions = emptyList()
        ) { b, _ ->
            b.addView(row)
        }
        scaffold.dialog.setCancelable(false)
        scaffold.dialog.setCanceledOnTouchOutside(false)
        scaffold.dialog.show()
        return scaffold.dialog
    }

    internal fun renderAlphaTipThumbnail(
        tip: BrushPackCodec.ImportedBrushTip,
        widthPx: Int,
        heightPx: Int,
        tintColor: Int
    ): Bitmap = renderAlphaTipThumbnailImpl(tip, widthPx, heightPx, tintColor)

    internal fun showImportPreviewDialog(
        context: Context,
        parsed: List<BrushPackCodec.ImportedBrushTip>,
        warnings: List<String>,
        previewColor: Int,
        fixedDialogHeight: Int = ThemeManager.standardPopupDialogHeight(context),
        onConfirmImport: (List<BrushPackCodec.ImportedBrushTip>, BrushPackRepository.DuplicateStrategy) -> Unit
    ) = showImportPreviewDialogImpl(context, parsed, warnings, previewColor, fixedDialogHeight, onConfirmImport)

    internal fun showExportChooserDialog(
        context: Context,
        explicitSelection: List<BrushEngine.BrushPreset>?,
        customPresets: List<BrushEngine.BrushPreset>,
        allPresets: List<BrushEngine.BrushPreset>,
        fixedDialogHeight: Int = ThemeManager.standardPopupDialogHeight(context),
        onProceed: (targets: List<BrushEngine.BrushPreset>, format: ExportFormat, share: Boolean) -> Unit
    ) = showExportChooserDialogImpl(context, explicitSelection, customPresets, allPresets, fixedDialogHeight, onProceed)
}
