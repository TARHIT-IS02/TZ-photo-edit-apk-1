package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Clean, flicker-free Startup Recovery modal matching StylesBrowserDialog's card chrome:
 * generous multi-artboard thumbnails preview strip (or single full preview), crisp divider,
 * and bottom-anchored Discard / Recover actions.
 */
internal object StartupRecoveryDialog {

    fun show(
        context: Context,
        project: ProjectState,
        modifiedAtMs: Long,
        onRecover: () -> Unit,
        onDiscard: () -> Unit
    ) {
        val dark = ThemeManager.isDark(context)
        val dm = context.resources.displayMetrics
        fun dp(v: Int): Int = (v * dm.density).roundToInt()

        val popupW = ThemeManager.standardPopupWidth(context)
        val popupH = min(ThemeManager.standardPopupDialogHeight(context), dm.heightPixels - dp(28))
        val cornerRad = dp(14).toFloat()
        val timeFmt = SimpleDateFormat("MMM dd, hh:mm a", Locale.getDefault())
        val artboards = project.effectiveArtboards()

        val cardRoot = FrameLayout(context).apply {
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
        cardRoot.addView(contentCol)

        // Header bar
        val headerCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
            setPadding(dp(16), dp(12), dp(16), dp(11))
        }
        headerCol.addView(TextView(context).apply {
            text = "Recover Previous Session"
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textPrimary(dark))
        })
        headerCol.addView(TextView(context).apply {
            text = "Auto-saved ${timeFmt.format(Date(modifiedAtMs))}"
            textSize = 11.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(0, dp(2), 0, 0)
        })
        contentCol.addView(headerCol)

        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        // Middle preview + info area
        val bodyCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        val previewCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(ThemeManager.cardElevatedBg(dark))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(dark))
            }
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply { bottomMargin = dp(10) }
        }

        val loadingLabel = TextView(context).apply {
            text = if (artboards.size > 1) "Preparing ${artboards.size} artboard previews…" else "Preparing preview…"
            textSize = 12.5f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val singlePreviewImg = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val multiThumbRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val multiThumbScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = artboards.size > 2
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addView(multiThumbRow)
        }

        val previewFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(loadingLabel)
            addView(singlePreviewImg)
            addView(multiThumbScroll)
        }
        previewCard.addView(previewFrame)

        val projName = project.name.ifBlank { "Untitled Design" }
        val abSummary = if (artboards.size > 1) {
            "$projName  •  ${artboards.size} artboards  •  ${project.layers.size} layer(s)"
        } else {
            val ab = artboards.first()
            "$projName  •  ${ab.width}×${ab.height}  •  ${project.layers.size} layer(s)"
        }
        previewCard.addView(TextView(context).apply {
            text = abSummary
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textPrimary(dark))
            setPadding(dp(4), dp(8), dp(4), 0)
        })
        bodyCol.addView(previewCard)

        bodyCol.addView(TextView(context).apply {
            text = "Restore your previous work from auto-save, or discard it to start fresh with the default canvas."
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dp(2), 0, dp(2), 0)
        })
        contentCol.addView(bodyCol)

        // Bottom footer separator + fixed anchored footer
        contentCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            setBackgroundColor(ThemeManager.dividerColor(dark))
        })

        val selectableBgAttr = TypedValue().also { tv ->
            context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
        }.resourceId
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(54)
            )
            setBackgroundColor(ThemeManager.cardBg(dark))
            setPadding(dp(12), 0, dp(12), 0)
        }
        val btnDiscard = TextView(context).apply {
            text = "DISCARD"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.dangerColor(dark))
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val btnRecover = TextView(context).apply {
            text = "RECOVER"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.accentPrimary(dark))
            if (selectableBgAttr != 0) setBackgroundResource(selectableBgAttr)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        footer.addView(btnDiscard)
        footer.addView(spacer)
        footer.addView(btnRecover)
        contentCol.addView(footer)

        if (dark) {
            cardRoot.addView(View(context).apply {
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
            setContentView(
                cardRoot,
                android.view.ViewGroup.LayoutParams(popupW, popupH)
            )
            setCanceledOnTouchOutside(true)
        }

        val renderedBitmaps = ArrayList<Bitmap>(artboards.size)
        var ownsRenderedBitmaps = false
        var resolved = false
        fun resolve(recover: Boolean) {
            if (resolved) return
            resolved = true
            if (recover) onRecover() else onDiscard()
        }

        btnDiscard.setOnClickListener {
            dialog.dismiss()
            resolve(false)
        }
        btnRecover.setOnClickListener {
            dialog.dismiss()
            resolve(true)
        }
        dialog.setOnCancelListener {
            resolve(false)
        }
        dialog.setOnDismissListener {
            singlePreviewImg.setImageDrawable(null)
            for (i in 0 until multiThumbRow.childCount) {
                val tile = multiThumbRow.getChildAt(i) as? ViewGroup ?: continue
                for (j in 0 until tile.childCount) {
                    (tile.getChildAt(j) as? ImageView)?.setImageDrawable(null)
                }
            }
            multiThumbRow.removeAllViews()
            if (ownsRenderedBitmaps) {
                for (b in renderedBitmaps) {
                    if (!b.isRecycled) b.recycle()
                }
            }
            renderedBitmaps.clear()
            if (!resolved) resolve(false)
        }

        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setWindowAnimations(R.style.TzDialogWindowAnim)
            addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(if (dark) 0.62f else 0.45f)
            setGravity(Gravity.CENTER)
        }
        dialog.show()
        dialog.window?.setLayout(popupW, popupH)

        val appCtx = context.applicationContext
        val mainHandler = Handler(Looper.getMainLooper())
        RenderCacheManager.ioExecutor.execute {
            try {
                val fastThumb = if (artboards.size == 1) {
                    runCatching { AppStorageManager.loadFastAutoSaveThumbnail(appCtx) }.getOrNull()
                } else null
                val abThumbs = ArrayList<Pair<ArtboardState, Bitmap>>(artboards.size)
                var createdLocally = false
                if (fastThumb != null && !fastThumb.isRecycled) {
                    abThumbs.add(artboards.first() to fastThumb)
                } else {
                    createdLocally = true
                    val maxSide = if (artboards.size > 1) 280 else 480
                    for (ab in artboards) {
                        val bmp = runCatching {
                            val abProject = project.selectingArtboard(ab.id)
                            PixelLabRenderer.renderProjectPreviewBitmap(appCtx, abProject, maxDim = maxSide)
                        }.getOrNull()
                        if (bmp != null && !bmp.isRecycled) {
                            abThumbs.add(ab to bmp)
                        }
                    }
                }
                mainHandler.post {
                    val act = context as? android.app.Activity
                    if ((act != null && (act.isDestroyed || act.isFinishing)) || !dialog.isShowing) {
                        if (createdLocally) {
                            for ((_, b) in abThumbs) {
                                if (!b.isRecycled) b.recycle()
                            }
                        }
                        return@post
                    }
                    if (abThumbs.isEmpty()) {
                        loadingLabel.text = "Preview unavailable"
                        return@post
                    }
                    loadingLabel.visibility = View.GONE
                    ownsRenderedBitmaps = createdLocally
                    for ((_, b) in abThumbs) renderedBitmaps.add(b)
                    if (abThumbs.size == 1) {
                        singlePreviewImg.visibility = View.VISIBLE
                        singlePreviewImg.setImageBitmap(abThumbs.first().second)
                    } else {
                        multiThumbScroll.visibility = View.VISIBLE
                        multiThumbRow.removeAllViews()
                        val tileW = dp(132)
                        val thumbH = dp(148)
                        for ((ab, bmp) in abThumbs) {
                            val isActive = ab.id == project.activeArtboardId
                            val tile = LinearLayout(context).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER_HORIZONTAL
                                setPadding(dp(8), dp(8), dp(8), dp(8))
                                background = GradientDrawable().apply {
                                    setColor(ThemeManager.panelSecondaryBg(dark))
                                    cornerRadius = dp(8).toFloat()
                                    setStroke(
                                        dp(if (isActive) 2 else 1),
                                        if (isActive) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
                                    )
                                }
                                layoutParams = LinearLayout.LayoutParams(
                                    tileW,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { marginEnd = dp(8) }
                            }
                            val iv = ImageView(context).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    thumbH
                                )
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setImageBitmap(bmp)
                            }
                            val tvTitle = TextView(context).apply {
                                text = ab.name
                                textSize = 11f
                                typeface = Typeface.DEFAULT_BOLD
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setTextColor(ThemeManager.textPrimary(dark))
                                setPadding(0, dp(6), 0, 0)
                            }
                            val tvDims = TextView(context).apply {
                                text = "${ab.width}×${ab.height}"
                                textSize = 10f
                                gravity = Gravity.CENTER
                                maxLines = 1
                                setTextColor(ThemeManager.textSecondary(dark))
                            }
                            tile.addView(iv)
                            tile.addView(tvTitle)
                            tile.addView(tvDims)
                            multiThumbRow.addView(tile)
                        }
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
    }
}
