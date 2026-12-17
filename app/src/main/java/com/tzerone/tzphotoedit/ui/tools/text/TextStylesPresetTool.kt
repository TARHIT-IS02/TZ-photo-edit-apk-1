package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextBackgroundConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildTextStylesPresetToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    fun updateTextTargets(transform: (TextLayer) -> TextLayer) {
        updateTargetLayersLive { cur ->
            if (cur is TextLayer) PixelLabRenderer.remeasureTextLayer(transform(cur), cur, context) else cur
        }
    }
    buildPopupShell(
        body = body,
        onReset = {
            updateTextTargets { cur ->
                cur.copy(
                    fontName = "Sans Regular",
                    bold = false,
                    italic = false,
                    underline = false,
                    strikethrough = false,
                    fillType = FillType.COLOR,
                    colorEnabled = false,
                    color = Color.WHITE,
                    textureUri = null,
                    stroke = cur.stroke.copy(enabled = false),
                    shadow = cur.shadow.copy(enabled = false),
                    innerShadow = cur.innerShadow.copy(enabled = false),
                    emboss = cur.emboss.copy(enabled = false),
                    background = cur.background.copy(enabled = false),
                    threeD = cur.threeD.copy(enabled = false),
                    threeDShadow = cur.threeDShadow.copy(enabled = false),
                    reflection = cur.reflection.copy(enabled = false)
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val holder = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(holder)
        hs.addView(row)
        left.addView(hs)

        val appCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val defaultStyles = JsonPresetCodec.referenceDefaultStyles.map { st ->
                    AssetTextStyle(
                        id = st.id,
                        name = st.id,
                        thumbUri = null,
                        template = st.toTemplateTextLayer(st.id)
                    )
                }
                val assetStyles = AssetRepository.loadTextStyles(appCtx)
                val combinedStyles = defaultStyles + assetStyles
                holder.post {
                    if (!holder.isAttachedToWindow) return@post
                    holder.removeAllViews()
                    for (style in combinedStyles) {
                        val iv = ImageView(context).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(76), dp(46)).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            background = cardPillDrawable(false)
                            setPadding(dp(4), dp(4), dp(4), dp(4))
                            setOnClickListener {
                                val s = style.template
                                updateTextTargets { cur ->
                                    cur.copy(
                                        fontName = s.fontName,
                                        bold = s.bold,
                                        italic = s.italic,
                                        underline = s.underline,
                                        strikethrough = s.strikethrough,
                                        letterSpacing = s.letterSpacing,
                                        fillType = s.fillType,
                                        colorEnabled = s.colorEnabled,
                                        color = s.color,
                                        gradient = s.gradient,
                                        textureUri = s.textureUri,
                                        stroke = s.stroke,
                                        shadow = s.shadow,
                                        innerShadow = s.innerShadow,
                                        emboss = s.emboss,
                                        background = s.background,
                                        threeD = s.threeD,
                                        threeDShadow = s.threeDShadow,
                                        reflection = s.reflection,
                                        blendMode = s.blendMode,
                                        shining = s.shining,
                                        glow = s.glow,
                                        relight = s.relight,
                                        rimLight = s.rimLight,
                                        colorGrading = s.colorGrading
                                    )
                                }
                            }
                        }
                        holder.addView(iv)
                        val uri = style.thumbUri
                        if (uri != null) {
                            RenderCacheManager.submitAsyncTask("style_thumb_$uri") {
                                val bmp = PixelLabRenderer.loadBitmap(appCtx, uri)
                                if (bmp != null) {
                                    iv.post {
                                        if (iv.isAttachedToWindow && !bmp.isRecycled) {
                                            iv.setImageBitmap(bmp)
                                        }
                                    }
                                }
                            }
                        } else {
                            RenderCacheManager.submitAsyncTask("style_sample_${style.id}") {
                                val bmp = runCatching {
                                    val tw = 220
                                    val th = 120
                                    val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                                    val c = Canvas(out)
                                    var fitLayer = style.template.copy(
                                        x = tw / 2f,
                                        y = th / 2f,
                                        text = "SAMPLE",
                                        fontSize = 42f
                                    )
                                    var (nw, nh) = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                                    val availW = (tw - 20f).coerceAtLeast(60f)
                                    val availH = (th - 18f).coerceAtLeast(32f)
                                    if (nw > availW || nh > availH) {
                                        val fitScale = kotlin.math.min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                                        fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(14f))
                                        val measured = PixelLabRenderer.measureTextBounds(fitLayer, appCtx)
                                        nw = measured.first
                                        nh = measured.second
                                    }
                                    val previewProj = ProjectState(
                                        id = "sty_strip_${style.id}",
                                        width = tw,
                                        height = th,
                                        effects = EffectsState(vignetteEnabled = false),
                                        layers = listOf(fitLayer.copy(width = nw, height = nh))
                                    )
                                    PixelLabRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
                                    out
                                }.getOrNull()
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
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }

        addPillButtonRow(
            left,
            listOf(
                "Default" to {
                    updateTextTargets { cur ->
                        cur.copy(
                            fontName = "Sans Regular",
                            bold = false,
                            italic = false,
                            underline = false,
                            strikethrough = false,
                            fillType = FillType.COLOR,
                            color = Color.WHITE,
                            textureUri = null,
                            stroke = cur.stroke.copy(enabled = false),
                            shadow = cur.shadow.copy(enabled = false),
                            innerShadow = cur.innerShadow.copy(enabled = false),
                            emboss = cur.emboss.copy(enabled = false),
                            background = cur.background.copy(enabled = false),
                            threeD = cur.threeD.copy(enabled = false),
                            threeDShadow = cur.threeDShadow.copy(enabled = false),
                            reflection = cur.reflection.copy(enabled = false)
                        )
                    }
                },
                "Gradient Pop" to {
                    updateTextTargets { cur ->
                        cur.copy(
                            colorEnabled = true,
                            fillType = FillType.GRADIENT,
                            gradient = AppDefaults.defaultGradients[8],
                            stroke = cur.stroke.copy(enabled = true, color = Color.BLACK, width = 5f)
                        )
                    }
                },
                "3D Block" to {
                    updateTextTargets { cur ->
                        cur.copy(threeD = cur.threeD.copy(enabled = true, depth = 18, colorAuto = true))
                    }
                },
                "Neon" to {
                    updateTextTargets { cur ->
                        cur.copy(
                            colorEnabled = true,
                            fillType = FillType.COLOR,
                            color = Color.parseColor("#F0ABFC"),
                            shadow = cur.shadow.copy(
                                enabled = true, color = Color.parseColor("#E879F9"),
                                blur = 28f, offsetX = 0f, offsetY = 0f
                            )
                        )
                    }
                }
            )
        )
    }
    return true
}
