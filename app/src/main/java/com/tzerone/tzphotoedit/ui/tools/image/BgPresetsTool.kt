package com.tzerone.tzphotoedit.ui.tools

import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedBackgroundPreset
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ToolPanelHost.buildBgPresetsToolUi(body: LinearLayout): Boolean {
    buildPopupShell(body, centerVertically = true) { left ->
        val d = isDark()
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, dp(4))
        }
        fun addCompactAction(title: String, iconRes: Int, onClick: () -> Unit) {
            val fg = ThemeManager.textPrimary(d)
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = cardPillDrawable(false)
                setPadding(dp(6), dp(7), dp(6), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(34),
                    1f
                ).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                        marginEnd = dp(4)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(iconRes)
                    setColorFilter(fg)
                })
                addView(TextView(context).apply {
                    text = title
                    textSize = 10.8f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(fg)
                    gravity = Gravity.CENTER
                    isSingleLine = true
                })
                setOnClickListener { onClick() }
            }
            actionRow.addView(btn)
        }

        addCompactAction("+ Image", R.drawable.ic_import_image) { onPickBgPresetImage() }
        addCompactAction("+ Color", R.drawable.ic_color_fill) {
            val prevBg = getProject().activeArtboard().background
            Dialogs.showColorPickerDialog(
                context = context,
                initialColor = prevBg.color,
                project = getProject(),
                onLiveChange = { picked ->
                    val p = getProject()
                    updateProjectLive(p.withActiveArtboardUpdated { ab ->
                        ab.copy(background = ab.background.copy(type = BackgroundType.COLOR, color = picked))
                    })
                },
                onCancel = {
                    val p = getProject()
                    updateProjectLive(p.withActiveArtboardUpdated { ab -> ab.copy(background = prevBg) })
                }
            ) { picked ->
                val preset = SavedBackgroundPreset(
                    id = "bg_c_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = "Color",
                    type = BackgroundType.COLOR,
                    color = picked,
                    isCustom = true
                )
                JsonPresetCodec.saveBgPreset(context, preset)
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(type = BackgroundType.COLOR, color = picked))
                })
                refreshActiveTool()
            }
        }
        addCompactAction("+ Gradient", R.drawable.ic_bg_presets) {
            val prevBg = getProject().activeArtboard().background
            Dialogs.showGradientMakerDialog(
                context = context,
                initial = prevBg.gradient,
                project = getProject(),
                onLiveChange = { grad ->
                    val p = getProject()
                    updateProjectLive(p.withActiveArtboardUpdated { ab ->
                        ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = grad))
                    })
                },
                onCancel = {
                    val p = getProject()
                    updateProjectLive(p.withActiveArtboardUpdated { ab -> ab.copy(background = prevBg) })
                }
            ) { grad ->
                val preset = SavedBackgroundPreset(
                    id = "bg_g_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = "Gradient",
                    type = BackgroundType.GRADIENT,
                    gradient = grad,
                    isCustom = true
                )
                JsonPresetCodec.saveBgPreset(context, preset)
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(type = BackgroundType.GRADIENT, gradient = grad))
                })
                refreshActiveTool()
            }
        }
        addCompactAction("Save", R.drawable.ic_save) {
            val bg = getProject().activeArtboard().background
            when (bg.type) {
                BackgroundType.TRANSPARENT -> {
                    Toast.makeText(context, "Set a color, gradient, or image background first", Toast.LENGTH_SHORT).show()
                }
                BackgroundType.COLOR -> {
                    JsonPresetCodec.saveBgPreset(
                        context,
                        SavedBackgroundPreset(
                            id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = "Saved Color",
                            type = BackgroundType.COLOR,
                            color = bg.color,
                            isCustom = true
                        )
                    )
                    Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                    refreshActiveTool()
                }
                BackgroundType.GRADIENT -> {
                    JsonPresetCodec.saveBgPreset(
                        context,
                        SavedBackgroundPreset(
                            id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = "Saved Gradient",
                            type = BackgroundType.GRADIENT,
                            gradient = bg.gradient,
                            isCustom = true
                        )
                    )
                    Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                    refreshActiveTool()
                }
                BackgroundType.IMAGE -> {
                    val srcPath = bg.imageUri
                    val savedPath = if (srcPath != null && File(srcPath).exists()) {
                        val srcFile = File(srcPath)
                        val ext = srcFile.extension.takeIf { it.isNotBlank() } ?: "png"
                        val dest = File(context.filesDir, "bg_presets/preset_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.$ext").apply {
                            parentFile?.mkdirs()
                        }
                        runCatching { srcFile.copyTo(dest, overwrite = true); dest.absolutePath }.getOrDefault(srcPath)
                    } else srcPath
                    if (savedPath != null) {
                        JsonPresetCodec.saveBgPreset(
                            context,
                            SavedBackgroundPreset(
                                id = "bg_cur_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                                name = "Saved Image",
                                type = BackgroundType.IMAGE,
                                imageUri = savedPath,
                                isCustom = true
                            )
                        )
                        Toast.makeText(context, "Saved to Background Presets", Toast.LENGTH_SHORT).show()
                        refreshActiveTool()
                    }
                }
            }
        }
        left.addView(actionRow)

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(4), 0, 0)
        }
        bindScrollMemory("bg_presets_strip", hs)
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val customPresets = JsonPresetCodec.loadSavedBgPresets(context)
        val builtInPresets = AppDefaults.defaultBgPresets
        val allPresets = customPresets + builtInPresets
        val curBg = getProject().activeArtboard().background

        for (item in allPresets) {
            val isActive = when (item.type) {
                BackgroundType.COLOR -> curBg.type == BackgroundType.COLOR && curBg.color == item.color
                BackgroundType.GRADIENT -> curBg.type == BackgroundType.GRADIENT &&
                    JsonPresetCodec.gradToWebJson(curBg.gradient).toString() == JsonPresetCodec.gradToWebJson(item.gradient).toString()
                BackgroundType.IMAGE -> curBg.type == BackgroundType.IMAGE && curBg.imageUri == item.imageUri
                else -> false
            }

            val cardWrap = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply {
                    setMargins(dp(4), dp(2), dp(4), dp(2))
                }
            }

            val previewView = ImageView(context).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                scaleType = ImageView.ScaleType.CENTER_CROP
                val strokeCol = if (isActive) accentBlue() else Color.parseColor("#CBD5E1")
                val strokeW = dp(if (isActive) 2 else 1)
                when (item.type) {
                    BackgroundType.COLOR -> {
                        background = GradientDrawable().apply {
                            setColor(item.color)
                            cornerRadius = dp(6).toFloat()
                            setStroke(strokeW, strokeCol)
                        }
                    }
                    BackgroundType.GRADIENT -> {
                        val cols = if (item.gradient.stops.size >= 2) {
                            item.gradient.stops.map { it.color }.toIntArray()
                        } else intArrayOf(Color.BLACK, Color.WHITE)
                        val orient = when (item.gradient.type) {
                            GradientDirection.LINEAR_H -> GradientDrawable.Orientation.LEFT_RIGHT
                            GradientDirection.LINEAR_DIAG -> GradientDrawable.Orientation.TL_BR
                            else -> GradientDrawable.Orientation.TOP_BOTTOM
                        }
                        background = GradientDrawable(orient, cols).apply {
                            cornerRadius = dp(6).toFloat()
                            setStroke(strokeW, strokeCol)
                        }
                    }
                    BackgroundType.IMAGE -> {
                        background = GradientDrawable().apply {
                            setColor(Color.parseColor("#E2E8F0"))
                            cornerRadius = dp(6).toFloat()
                            setStroke(strokeW, strokeCol)
                        }
                        clipToOutline = true
                        item.imageUri?.let { uri ->
                            val iv = this
                            val appCtx = context.applicationContext
                            RenderCacheManager.submitAsyncTask("bg_preset_$uri") {
                                val bmp = PixelLabRenderer.loadBitmap(appCtx, uri)
                                if (bmp != null) {
                                    iv.post {
                                        if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                            iv.setImageBitmap(bmp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    else -> Unit
                }
                setOnClickListener {
                    val p = getProject()
                    updateProjectLive(
                        p.withActiveArtboardUpdated { ab ->
                            ab.copy(
                                background = ab.background.copy(
                                    type = item.type,
                                    color = if (item.type == BackgroundType.COLOR) item.color else ab.background.color,
                                    gradient = if (item.type == BackgroundType.GRADIENT) item.gradient else ab.background.gradient,
                                    imageUri = if (item.type == BackgroundType.IMAGE) item.imageUri else ab.background.imageUri,
                                    cropOriginalUri = null,
                                    cropLeft = 0f,
                                    cropTop = 0f,
                                    cropRight = 1f,
                                    cropBottom = 1f,
                                    cropStraightenAngle = 0f,
                                    cropFlipH = false,
                                    cropFlipV = false,
                                    cropImageRotation = 0
                                )
                            )
                        }
                    )
                    refreshActiveTool()
                }
            }
            cardWrap.addView(previewView)

            if (item.isCustom) {
                val delBadge = TextView(context).apply {
                    text = "×"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.argb(200, 220, 38, 38))
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply {
                        setMargins(0, dp(2), dp(2), 0)
                    }
                    setOnClickListener {
                        JsonPresetCodec.deleteBgPreset(context, item.id)
                        refreshActiveTool()
                    }
                }
                cardWrap.addView(delBadge)
            }

            row.addView(cardWrap)
        }

        // Async legacy background asset thumbs off main thread
        val legacyAppCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val legacyBgs = AssetRepository.loadBackgrounds(legacyAppCtx)
                row.post {
                    if (!row.isAttachedToWindow) return@post
                    for (item in legacyBgs) {
                        val iv = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            background = GradientDrawable().apply {
                                setColor(Color.parseColor("#E2E8F0"))
                                cornerRadius = dp(6).toFloat()
                            }
                            clipToOutline = true
                            setOnClickListener {
                                val p = getProject()
                                updateProjectLive(
                                    p.withActiveArtboardUpdated { ab ->
                                        ab.copy(
                                            background = ab.background.copy(
                                                type = BackgroundType.IMAGE,
                                                imageUri = item.fullUri,
                                                cropOriginalUri = null,
                                                cropLeft = 0f,
                                                cropTop = 0f,
                                                cropRight = 1f,
                                                cropBottom = 1f,
                                                cropStraightenAngle = 0f,
                                                cropFlipH = false,
                                                cropFlipV = false,
                                                cropImageRotation = 0
                                            )
                                        )
                                    }
                                )
                                refreshActiveTool()
                            }
                        }
                        row.addView(iv)
                        RenderCacheManager.submitAsyncTask("legacy_bg_${item.thumbUri}") {
                            val bmp = PixelLabRenderer.loadBitmap(legacyAppCtx, item.thumbUri)
                            if (bmp != null) {
                                iv.post {
                                    if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                        iv.setImageBitmap(bmp)
                                    }
                                }
                            }
                        }
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }

        hs.addView(row)
        left.addView(hs)
    }
    return true
}
