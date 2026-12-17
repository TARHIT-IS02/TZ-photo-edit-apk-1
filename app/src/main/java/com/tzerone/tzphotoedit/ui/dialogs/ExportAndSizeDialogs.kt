package com.tzerone.tzphotoedit.ui.dialogs

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.AdvanceImageResampler
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.model.AdvanceSizeSettings
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal object ExportAndSizeDialogs {

    internal fun isUiAlive(context: Context): Boolean {
        val act = context as? android.app.Activity ?: return true
        return !act.isDestroyed && !act.isFinishing
    }

    internal data class ImageSizeOption(
        val label: String,
        val ratioText: String,
        val width: Int,
        val height: Int,
        val aspectW: Float,
        val aspectH: Float,
        val badgeColor: Int,
        val badgeChar: String? = null,
        val isYouTube: Boolean = false
    )

    internal fun createRatioPreviewIcon(context: Context, opt: ImageSizeOption): BitmapDrawable {
        val density = context.resources.displayMetrics.density
        val dark = ThemeManager.isDark(context)
        val size = (28 * density).roundToInt().coerceAtLeast(28)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val maxSide = size * 0.82f
        val r = (opt.aspectW / opt.aspectH.coerceAtLeast(0.01f)).coerceIn(0.32f, 3.2f)
        val boxW: Float
        val boxH: Float
        if (r >= 1f) {
            boxW = maxSide
            boxH = (maxSide / r).coerceAtLeast(size * 0.28f)
        } else {
            boxH = maxSide
            boxW = (maxSide * r).coerceAtLeast(size * 0.28f)
        }
        val left = (size - boxW) / 2f
        val top = (size - boxH) / 2f
        val rect = RectF(left, top, left + boxW, top + boxH)

        if (opt.isYouTube) {
            val frameFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (dark) Color.parseColor("#2A181B") else Color.parseColor("#FEF2F2")
                style = Paint.Style.FILL
            }
            val frameStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#DC2626")
                style = Paint.Style.STROKE
                strokeWidth = 1.6f * density
            }
            c.drawRoundRect(rect, 3f * density, 3f * density, frameFill)
            c.drawRoundRect(rect, 3f * density, 3f * density, frameStroke)

            val ytW = boxW * 0.68f
            val ytH = boxH * 0.72f
            val ytRect = RectF(
                rect.centerX() - ytW / 2f,
                rect.centerY() - ytH / 2f,
                rect.centerX() + ytW / 2f,
                rect.centerY() + ytH / 2f
            )
            val ytPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#FF0000")
                style = Paint.Style.FILL
            }
            c.drawRoundRect(ytRect, 2.5f * density, 2.5f * density, ytPaint)

            val triHalfH = ytH * 0.28f
            val triHalfW = ytW * 0.19f
            val cx = ytRect.centerX()
            val cy = ytRect.centerY()
            val triPath = Path().apply {
                moveTo(cx - triHalfW * 0.7f, cy - triHalfH)
                lineTo(cx + triHalfW * 1.1f, cy)
                lineTo(cx - triHalfW * 0.7f, cy + triHalfH)
                close()
            }
            val triPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                style = Paint.Style.FILL
            }
            c.drawPath(triPath, triPaint)
            return BitmapDrawable(context.resources, bmp)
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when {
                opt.badgeChar != null -> opt.badgeColor
                dark -> Color.parseColor("#1E293B")
                else -> Color.parseColor("#EBF4FF")
            }
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = opt.badgeColor
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * density
        }
        val rad = 3f * density
        c.drawRoundRect(rect, rad, rad, fillPaint)
        c.drawRoundRect(rect, rad, rad, strokePaint)

        if (opt.badgeChar != null) {
            val txtPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (minOf(boxW, boxH) * 0.62f).coerceAtLeast(9f * density)
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val fm = txtPaint.fontMetrics
            val ty = rect.centerY() - (fm.ascent + fm.descent) / 2f
            c.drawText(opt.badgeChar, rect.centerX(), ty, txtPaint)
        }
        return BitmapDrawable(context.resources, bmp)
    }

    fun showImageSizeDialog(
        context: Context,
        currentW: Int,
        currentH: Int,
        onConfirm: (Int, Int) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()

        val socialPresets = listOf(
            ImageSizeOption("Custom", "${currentW}×${currentH}", currentW, currentH, 1f, 1f, Color.parseColor("#64748B")),
            ImageSizeOption("Square", "1:1", 1280, 1280, 1f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("Profile Picture (Square)", "1:1", 1024, 1024, 1f, 1f, Color.parseColor("#3B82F6"), "P"),
            ImageSizeOption("YouTube Channel Banner", "16:9", 2560, 1440, 16f, 9f, Color.parseColor("#DC2626"), isYouTube = true),
            ImageSizeOption("YouTube Thumbnail", "16:9", 1280, 720, 16f, 9f, Color.parseColor("#EF4444"), isYouTube = true),
            ImageSizeOption("Facebook Cover Art", "2.7:1", 851, 315, 2.7f, 1f, Color.parseColor("#1877F2"), "f"),
            ImageSizeOption("Google+ Cover Photo", "16:9", 2120, 1192, 16f, 9f, Color.parseColor("#EA4335"), "G"),
            ImageSizeOption("Twitter Header Size", "3:1", 1500, 500, 3f, 1f, Color.parseColor("#0EA5E9"), "t")
        )

        val universalRatios = listOf(
            ImageSizeOption("Custom", "Free", currentW, currentH, currentW.toFloat(), currentH.toFloat(), Color.parseColor("#64748B")),
            ImageSizeOption("1 : 1", "Square", 1280, 1280, 1f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("2 : 1", "Wide", 1600, 800, 2f, 1f, Color.parseColor("#2693B5")),
            ImageSizeOption("1 : 2", "Tall", 800, 1600, 1f, 2f, Color.parseColor("#2693B5")),
            ImageSizeOption("3 : 4", "Portrait", 960, 1280, 3f, 4f, Color.parseColor("#2693B5")),
            ImageSizeOption("4 : 3", "Standard", 1280, 960, 4f, 3f, Color.parseColor("#2693B5")),
            ImageSizeOption("16 : 9", "Landscape", 1920, 1080, 16f, 9f, Color.parseColor("#2693B5")),
            ImageSizeOption("9 : 16", "Portrait", 1080, 1920, 9f, 16f, Color.parseColor("#2693B5"))
        )

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpPx(2), dpPx(4), dpPx(2), dpPx(4))
        }

        var updatingProgrammatically = false
        var activeRatioFactor: Float? = null

        val etW = EditText(context).apply {
            hint = "Width"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dpPx(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(currentW.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        val etH = EditText(context).apply {
            hint = "Height"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            maxLines = 1
            minimumHeight = dpPx(44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            setText(currentH.toString())
            DialogUiHelpers.styleEditText(context, this, dark)
        }

        val socialItems = socialPresets.mapIndexed { idx, opt ->
            CompactDropdown.Item(
                id = idx.toString(),
                label = "${opt.label} (${opt.ratioText})",
                displayLabel = "${opt.label} — ${opt.ratioText}",
                icon = createRatioPreviewIcon(context, opt)
            )
        }
        val ratioItems = universalRatios.mapIndexed { idx, opt ->
            CompactDropdown.Item(
                id = idx.toString(),
                label = "${opt.label} (${opt.ratioText})",
                displayLabel = "${opt.label} — ${opt.ratioText}",
                icon = createRatioPreviewIcon(context, opt)
            )
        }

        lateinit var socialDropdown: CompactDropdown.Controller
        lateinit var ratioDropdown: CompactDropdown.Controller

        socialDropdown = CompactDropdown.create(context, socialItems, "0") { item ->
            val pos = item.id.toIntOrNull() ?: 0
            if (updatingProgrammatically || pos == 0) return@create
            val opt = socialPresets[pos]
            updatingProgrammatically = true
            activeRatioFactor = null
            ratioDropdown.selectById("0", notify = false)
            etW.setText(opt.width.toString())
            etH.setText(opt.height.toString())
            updatingProgrammatically = false
        }

        ratioDropdown = CompactDropdown.create(context, ratioItems, "0") { item ->
            val pos = item.id.toIntOrNull() ?: 0
            if (updatingProgrammatically) return@create
            if (pos == 0) {
                activeRatioFactor = null
                return@create
            }
            val opt = universalRatios[pos]
            updatingProgrammatically = true
            activeRatioFactor = opt.aspectW / opt.aspectH.coerceAtLeast(0.01f)
            socialDropdown.selectById("0", notify = false)
            etW.setText(opt.width.toString())
            etH.setText(opt.height.toString())
            updatingProgrammatically = false
        }

        etW.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingProgrammatically) return
                val ratio = activeRatioFactor ?: return
                val wVal = s?.toString()?.toIntOrNull() ?: return
                updatingProgrammatically = true
                etH.setText((wVal / ratio).roundToInt().coerceIn(64, 4096).toString())
                updatingProgrammatically = false
            }
        })

        etH.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (updatingProgrammatically) return
                val ratio = activeRatioFactor ?: return
                val hVal = s?.toString()?.toIntOrNull() ?: return
                updatingProgrammatically = true
                etW.setText((hVal * ratio).roundToInt().coerceIn(64, 4096).toString())
                updatingProgrammatically = false
            }
        })

        root.addView(TextView(context).apply {
            text = "Preset"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, dpPx(4))
        })
        root.addView(socialDropdown.trigger)

        root.addView(TextView(context).apply {
            text = "Aspect Ratio"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, dpPx(10), 0, dpPx(4))
        })
        root.addView(ratioDropdown.trigger)

        val dimsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dpPx(12), 0, 0)
        }
        val colW = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "Width"
                textSize = 11.5f
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, 0, 0, dpPx(3))
            })
            addView(etW)
        }
        val swapBtn = TextView(context).apply {
            text = "⇄"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.accentBlue(dark))
            gravity = Gravity.CENTER
            setPadding(dpPx(10), dpPx(16), dpPx(10), dpPx(4))
            setOnClickListener {
                val curWStr = etW.text.toString()
                val curHStr = etH.text.toString()
                updatingProgrammatically = true
                activeRatioFactor = activeRatioFactor?.let { 1f / it }
                etW.setText(curHStr)
                etH.setText(curWStr)
                updatingProgrammatically = false
            }
        }
        val colH = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(context).apply {
                text = "Height"
                textSize = 11.5f
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, 0, 0, dpPx(3))
            })
            addView(etH)
        }
        dimsRow.addView(colW)
        dimsRow.addView(swapBtn)
        dimsRow.addView(colH)
        root.addView(dimsRow)

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = "Image Size",
            footerActions = listOf(
                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                },
                ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                    d.dismiss()
                    val nw = etW.text.toString().toIntOrNull()?.coerceIn(120, 4096) ?: currentW
                    val nh = etH.text.toString().toIntOrNull()?.coerceIn(120, 4096) ?: currentH
                    onConfirm(nw, nh)
                }
            )
        ) { body, _ ->
            body.addView(root)
        }
        scaffold.dialog.show()
    }

    fun showExportDialog(
        context: Context,
        project: ProjectState,
        initialExportScope: Int = 0,
        onAdvanceSettingsUpdated: ((AdvanceSizeSettings) -> Unit)? = null) = showExportDialogImpl(context, project, initialExportScope, onAdvanceSettingsUpdated)

    fun showSaveAsFileDialog(
        context: Context,
        project: ProjectState
    ) = showSaveAsFileDialogImpl(context, project)
    internal fun createShareBitmapIntent(context: Context, bmp: Bitmap, isPng: Boolean): Intent {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val ext = if (isPng) "png" else "jpg"
        val file = File(dir, "share_${System.currentTimeMillis()}.$ext")
        FileOutputStream(file).use { out ->
            bmp.compress(if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 100, out)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = if (isPng) "image/png" else "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun showSaveProjectDialog(context: Context, project: ProjectState, onSaved: (String) -> Unit) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val mainHandler = Handler(Looper.getMainLooper())
        val appCtx = context.applicationContext
        val isDefaultName = AppStorageManager.isDefaultProjectName(project.name)

        fun showDialogWithDefaultName(defaultName: String) {
            if (!isUiAlive(context)) return
            val et = EditText(context).apply {
                setText(defaultName)
                setSelection(text.length)
                hint = "My project 1"
                isSingleLine = true
                maxLines = 1
                minimumHeight = DialogUiHelpers.dp(context, 44)
                gravity = Gravity.CENTER_VERTICAL
                imeOptions = EditorInfo.IME_ACTION_DONE
                DialogUiHelpers.styleEditText(context, this, dark)
            }
            val wrap = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isFocusableInTouchMode = true
                requestFocus()
                setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
                addView(TextView(context).apply {
                    text = "Project Name"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(0, 0, 0, DialogUiHelpers.dp(context, 4))
                })
                addView(et, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ))
                addView(TextView(context).apply {
                    text = "Saved as .tz in TZ Photo Edit/My Projects"
                    textSize = 11.5f
                    setTextColor(ThemeManager.textSecondary(dark))
                    setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 8), 0, 0)
                })
            }
            val scaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = context,
                title = context.getString(R.string.save_project),
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                        d.dismiss()
                    },
                    ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                        d.dismiss()
                        val rawName = et.text.toString().trim()
                        RenderCacheManager.ioExecutor.execute {
                            try {
                                val name = rawName.ifBlank { AppStorageManager.suggestNextDefaultProjectName(appCtx) }
                                val existing = AppStorageManager.findExistingProjectFile(appCtx, name)
                                mainHandler.post {
                                    if (!isUiAlive(context)) return@post
                                    if (existing != null) {
                                        val dupScaffold = ThemeManager.buildUnifiedPopupScaffold(
                                            context = context,
                                            title = "Project Already Exists",
                                            footerActions = listOf(
                                                ThemeManager.PopupFooterAction("SAVE COPY", ThemeManager.accentBlue(dark), alignLeft = true) { dd ->
                                                    dd.dismiss()
                                                    RenderCacheManager.ioExecutor.execute {
                                                        try {
                                                            val copyName = AppStorageManager.generateUniqueCopyName(appCtx, name)
                                                            AppStorageManager.saveProjectToMyProjects(
                                                                context = appCtx,
                                                                project = project,
                                                                targetName = copyName
                                                            )
                                                            mainHandler.post {
                                                                Toast.makeText(appCtx, "Saved copy: $copyName", Toast.LENGTH_SHORT).show()
                                                                if (isUiAlive(context)) onSaved(copyName)
                                                            }
                                                
                                                        } catch (_: OutOfMemoryError) {
                                                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                                        } catch (_: Throwable) {}
                                                    }
                                                },
                                                ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { dd ->
                                                    dd.dismiss()
                                                },
                                                ThemeManager.PopupFooterAction("OVERWRITE", ThemeManager.dangerColor(dark)) { dd ->
                                                    dd.dismiss()
                                                    RenderCacheManager.ioExecutor.execute {
                                                        try {
                                                            AppStorageManager.saveProjectToMyProjects(
                                                                context = appCtx,
                                                                project = project,
                                                                targetName = name,
                                                                existingFileToOverwrite = existing
                                                            )
                                                            mainHandler.post {
                                                                Toast.makeText(appCtx, "Project overwritten: $name", Toast.LENGTH_SHORT).show()
                                                                if (isUiAlive(context)) onSaved(name)
                                                            }
                                                
                                                        } catch (_: OutOfMemoryError) {
                                                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                                        } catch (_: Throwable) {}
                                                    }
                                                }
                                            )
                                        ) { dupBody, _ ->
                                            dupBody.addView(TextView(context).apply {
                                                text = "\"$name\" already exists in My Projects. Overwrite existing project or save as a copy?"
                                                textSize = 13.5f
                                                setLineSpacing(0f, 1.25f)
                                                setTextColor(ThemeManager.textSecondary(dark))
                                                setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
                                            })
                                        }
                                        dupScaffold.dialog.show()
                                    } else {
                                        RenderCacheManager.ioExecutor.execute {
                                            try {
                                                AppStorageManager.saveProjectToMyProjects(
                                                    context = appCtx,
                                                    project = project,
                                                    targetName = name
                                                )
                                                mainHandler.post {
                                                    Toast.makeText(appCtx, "Project saved: $name.tz", Toast.LENGTH_SHORT).show()
                                                    if (isUiAlive(context)) onSaved(name)
                                                }
                                    
                                            } catch (_: OutOfMemoryError) {
                                                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                            } catch (_: Throwable) {}
                                        }
                                    }
                                }
                        
                            } catch (_: OutOfMemoryError) {
                                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                            } catch (_: Throwable) {}
                        }
                    }
                )
            ) { body, _ ->
                body.addView(wrap)
            }
            scaffold.dialog.show()
        }

        if (isDefaultName) {
            RenderCacheManager.ioExecutor.execute {
                try {
                    val suggested = AppStorageManager.suggestNextDefaultProjectName(appCtx)
                    mainHandler.post { showDialogWithDefaultName(suggested) }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                } catch (_: Throwable) {}
            }
        } else {
            showDialogWithDefaultName(project.name)
        }
    }

    fun showExportJsonConfirmDialog(
        context: Context,
        title: String,
        defaultFileNameBase: String,
        folderType: AppStorageManager.JsonFolderType,
        jsonContent: String,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((File?) -> Unit)? = null
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val mainHandler = Handler(Looper.getMainLooper())
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4), DialogUiHelpers.dp(context, 2), DialogUiHelpers.dp(context, 4))
        }
        wrap.addView(TextView(context).apply {
            text = "Export JSON file to:\nTZ Photo Edit/${folderType.folderName}/"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, DialogUiHelpers.dp(context, 8))
        })
        val etName = EditText(context).apply {
            setText(defaultFileNameBase)
            setSelection(text.length)
            hint = "File name (without .json)"
            isSingleLine = true
            maxLines = 1
            minimumHeight = DialogUiHelpers.dp(context, 44)
            gravity = Gravity.CENTER_VERTICAL
            imeOptions = EditorInfo.IME_ACTION_DONE
            DialogUiHelpers.styleEditText(context, this, dark)
        }
        wrap.addView(etName)

        val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
        val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
            if (safExporter != null) {
                add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                    d.dismiss()
                    val base = etName.text.toString().trim().removeSuffix(".json").ifBlank { defaultFileNameBase }
                    val safe = AppStorageManager.sanitizeFileName(base, defaultFileNameBase)
                    val appCtx = context.applicationContext
                    RenderCacheManager.ioExecutor.execute {
                        try {
                            AppStorageManager.saveJsonToFolder(appCtx, folderType, safe, jsonContent)
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                        } catch (_: Throwable) {}
                    }
                    safExporter("$safe.json", jsonContent)
                })
            }
            add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            })
            add(ThemeManager.PopupFooterAction("EXPORT", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
                val base = etName.text.toString().trim().removeSuffix(".json").ifBlank { defaultFileNameBase }
                val appCtx = context.applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val saved = AppStorageManager.saveJsonToFolder(appCtx, folderType, base, jsonContent)
                        mainHandler.post {
                            Toast.makeText(
                                appCtx,
                                if (saved != null) {
                                    "Exported to TZ Photo Edit/${folderType.folderName}/${AppStorageManager.sanitizeFileName(base, defaultFileNameBase)}.json"
                                } else {
                                    "Failed to export to TZ Photo Edit/${folderType.folderName}/"
                                },
                                Toast.LENGTH_SHORT
                            ).show()
                            if (isUiAlive(context)) {
                                onExported?.invoke(saved)
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                    } catch (_: Throwable) {}
                }
            })
        }

        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = isNested,
            fixedHeight = fixedHeight,
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN,
            footerActions = actions
        ) { body, _ ->
            body.addView(wrap)
        }
        scaffold.dialog.show()
    }

    fun showImportJsonSourceDialog(
        context: Context,
        title: String,
        folderType: AppStorageManager.JsonFolderType,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onJsonLoaded: (String) -> Unit
    ) {
        if (!isUiAlive(context)) return
        val dark = ThemeManager.isDark(context)
        val dp = context.resources.displayMetrics.density
        fun dpPx(v: Int) = (v * dp).roundToInt()
        val safImporter = AppStorageManager.JsonBridge.requestSystemImportJson

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (fixedHeight != null) {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT
                )
            }
            setPadding(dpPx(2), dpPx(4), dpPx(2), dpPx(4))
        }
        root.addView(TextView(context).apply {
            text = "Saved in TZ Photo Edit/${folderType.folderName}/"
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, 0, 0, dpPx(8))
        })

        val scroll = ScrollView(context).apply {
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            if (fixedHeight != null) {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    0,
                    1f
                )
            } else {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                DialogUiHelpers.attachAdaptiveMaxHeightScroll(context, this, 0.45f)
            }
        }
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        listCol.addView(TextView(context).apply {
            text = "Scanning files…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dpPx(8), dpPx(20), dpPx(8), dpPx(20))
        })
        scroll.addView(listCol)
        root.addView(scroll)

        var dismissed = false
        val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
            if (safImporter != null) {
                add(ThemeManager.PopupFooterAction("BROWSE FILE...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                    d.dismiss()
                    safImporter(onJsonLoaded)
                })
            }
            add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            })
        }
        val scaffold = ThemeManager.buildUnifiedPopupScaffold(
            context = context,
            title = title,
            isNested = isNested,
            fixedHeight = fixedHeight,
            scrollableFixedBody = false,
            footerActions = actions
        ) { body, _ ->
            body.addView(root)
        }
        val dlg = scaffold.dialog
        dlg.setOnDismissListener { dismissed = true }
        dlg.show()

        val appCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val files = AppStorageManager.listJsonFiles(appCtx, folderType)
                root.post {
                    if (dismissed || !dlg.isShowing || !isUiAlive(context)) return@post
                    if (files.isEmpty() && safImporter != null) {
                        dlg.dismiss()
                        safImporter(onJsonLoaded)
                        return@post
                    }
                    listCol.removeAllViews()
                    if (files.isEmpty()) {
                        listCol.addView(TextView(context).apply {
                            text = "No .json files in TZ Photo Edit/${folderType.folderName} yet."
                            textSize = 13f
                            gravity = Gravity.CENTER
                            setTextColor(ThemeManager.textSecondary(dark))
                            setPadding(dpPx(8), dpPx(24), dpPx(8), dpPx(24))
                        })
                    } else {
                        val fmt = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault())
                        for (f in files) {
                            val card = LinearLayout(context).apply {
                                orientation = LinearLayout.HORIZONTAL
                                gravity = Gravity.CENTER_VERTICAL
                                background = GradientDrawable().apply {
                                    setColor(ThemeManager.cardElevatedBg(dark))
                                    cornerRadius = dpPx(8).toFloat()
                                    setStroke(dpPx(1), ThemeManager.borderColor(dark))
                                }
                                setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = dpPx(6) }
                                setOnClickListener {
                                    RenderCacheManager.ioExecutor.execute {
                                        try {
                                            val readRes = runCatching { f.readText(Charsets.UTF_8) }
                                            root.post {
                                                if (dismissed || !isUiAlive(context)) return@post
                                                readRes.onSuccess { raw ->
                                                    if (dlg.isShowing) dlg.dismiss()
                                                    onJsonLoaded(raw)
                                                }.onFailure {
                                                    Toast.makeText(context, "Failed to read ${f.name}", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                
                                        } catch (_: OutOfMemoryError) {
                                            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
                                        } catch (_: Throwable) {}
                                    }
                                }
                            }
                            val info = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            }
                            info.addView(TextView(context).apply {
                                text = f.name
                                textSize = 13.5f
                                typeface = Typeface.DEFAULT_BOLD
                                setTextColor(ThemeManager.textPrimary(dark))
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                            })
                            info.addView(TextView(context).apply {
                                text = fmt.format(Date(f.lastModified()))
                                textSize = 11f
                                setTextColor(ThemeManager.textSecondary(dark))
                            })
                            card.addView(info)
                            listCol.addView(card)
                        }
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }

    internal fun makeSelectionBadge(context: Context, dark: Boolean, selected: Boolean): TextView = makeSelectionBadgeImpl(context, dark, selected)
    internal fun updateSelectionBadge(context: Context, badge: TextView, dark: Boolean, selected: Boolean) = updateSelectionBadgeImpl(context, badge, dark, selected)
    internal fun styleSelectableCard(context: Context, card: LinearLayout, dark: Boolean, selected: Boolean) = styleSelectableCardImpl(context, card, dark, selected)
    fun showExportColorsSelectionDialog(
        context: Context,
        activeColor: Int?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null) = showExportColorsSelectionDialogImpl(context, activeColor, isNested, fixedHeight, onExported)
    fun showExportGradientsSelectionDialog(
        context: Context,
        activeGradient: GradientFill?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null) = showExportGradientsSelectionDialogImpl(context, activeGradient, isNested, fixedHeight, onExported)
    fun showExportTextStylesSelectionDialog(
        context: Context,
        styles: List<SavedTextStyle>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = showExportTextStylesSelectionDialogImpl(context, styles, preselectedIds, isNested, fixedHeight, onExported)
    fun showExportShapeTemplatesSelectionDialog(
        context: Context,
        templates: List<com.tzerone.tzphotoedit.model.SavedShapeTemplate>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
    ) = showExportShapeTemplatesSelectionDialogImpl(context, templates, preselectedIds, isNested, fixedHeight, onExported)
}
