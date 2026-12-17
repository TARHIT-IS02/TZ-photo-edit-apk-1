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

internal fun ToolPanelHost.applyImageLayerCropAsync(onComplete: (Boolean) -> Unit) {
    val sel = getSelectedLayer() as? ImageLayer
    if (sel == null) {
        onComplete(false)
        return
    }
    val rect = RectF(canvasStage.cropRect)
    val angle = canvasStage.straightenAngle

    val origUri = sel.cropOriginalUri?.takeIf { it.isNotBlank() } ?: sel.uriString
    val hasCropHistory = !sel.cropOriginalUri.isNullOrBlank()
    val spanW = if (hasCropHistory) (sel.cropRight - sel.cropLeft).coerceAtLeast(0.01f) else 1f
    val spanH = if (hasCropHistory) (sel.cropBottom - sel.cropTop).coerceAtLeast(0.01f) else 1f
    val fullW = (sel.width / spanW).coerceAtLeast(0.5f)
    val fullH = (sel.height / spanH).coerceAtLeast(0.5f)
    val curCenterOffsetX = if (hasCropHistory) ((sel.cropLeft + sel.cropRight) * 0.5f - 0.5f) * fullW else 0f
    val curCenterOffsetY = if (hasCropHistory) ((sel.cropTop + sel.cropBottom) * 0.5f - 0.5f) * fullH else 0f
    val rad = sel.rotation * PI / 180.0
    val cosR = cos(rad).toFloat()
    val sinR = sin(rad).toFloat()
    val fullCx = sel.x - (curCenterOffsetX * cosR - curCenterOffsetY * sinR)
    val fullCy = sel.y - (curCenterOffsetX * sinR + curCenterOffsetY * cosR)
    val effFlipH = sel.flipH xor sel.cropFlipH
    val effFlipV = sel.flipV xor sel.cropFlipV

    val isFullRect = rect.left <= 0.5f &&
        rect.top <= 0.5f &&
        abs(rect.width() - fullW) < 0.5f &&
        abs(rect.height() - fullH) < 0.5f
    val isNeutralTransforms = abs(angle) < 0.05f && !effFlipH && !effFlipV

    if (isFullRect && isNeutralTransforms) {
        if (!hasCropHistory) {
            onComplete(false)
            return
        }
        val prev = snapshotBeforeEdit ?: getProject()
        pushHistory(prev)
        val restoredLayer = sel.copy(
            uriString = origUri,
            x = fullCx,
            y = fullCy,
            width = fullW,
            height = fullH,
            flipH = false,
            flipV = false,
            cropOriginalUri = null,
            cropLeft = 0f,
            cropTop = 0f,
            cropRight = 1f,
            cropBottom = 1f,
            cropStraightenAngle = 0f,
            cropFlipH = false,
            cropFlipV = false
        )
        val curProj = getProject()
        canvasStage.suppressNextAutoFit = true
        updateProjectLive(curProj.copy(layers = curProj.layers.map { if (it.id == sel.id) restoredLayer else it }))
        onRestoreSelection(sel.id)
        onComplete(true)
        return
    }

    val prevSnapshot = snapshotBeforeEdit ?: getProject()
    val appCtx = context.applicationContext
    RenderCacheManager.renderExecutor.execute {
        try {
            var oomHit = false
            var outPath: String? = null
            val hiSrc = PixelLabRenderer.loadHighResBitmap(appCtx, origUri, 4608)
            val srcBmp = hiSrc ?: PixelLabRenderer.loadBitmap(appCtx, origUri)
            if (srcBmp != null && !srcBmp.isRecycled) {
                var tmpBmp: Bitmap? = null
                var croppedBmp: Bitmap? = null
                val savedOk = try {
                    if (isNeutralTransforms) {
                        val sx = srcBmp.width.toFloat() / fullW
                        val sy = srcBmp.height.toFloat() / fullH
                        val cx = (rect.left * sx).roundToInt().coerceIn(0, (srcBmp.width - 1).coerceAtLeast(0))
                        val cy = (rect.top * sy).roundToInt().coerceIn(0, (srcBmp.height - 1).coerceAtLeast(0))
                        val cw = (rect.width() * sx).roundToInt().coerceIn(1, (srcBmp.width - cx).coerceAtLeast(1))
                        val ch = (rect.height() * sy).roundToInt().coerceIn(1, (srcBmp.height - cy).coerceAtLeast(1))
                        croppedBmp = Bitmap.createBitmap(srcBmp, cx, cy, cw, ch)
                    } else {
                        val layerAspect = (fullW / fullH).coerceIn(0.01f, 100f)
                        val maxBase = max(srcBmp.width, srcBmp.height).coerceIn(256, 4608).toFloat()
                        val tmpW: Int
                        val tmpH: Int
                        if (layerAspect >= 1f) {
                            tmpW = maxBase.roundToInt().coerceAtLeast(1)
                            tmpH = (maxBase / layerAspect).roundToInt().coerceAtLeast(1)
                        } else {
                            tmpH = maxBase.roundToInt().coerceAtLeast(1)
                            tmpW = (maxBase * layerAspect).roundToInt().coerceAtLeast(1)
                        }
                        tmpBmp = Bitmap.createBitmap(tmpW, tmpH, Bitmap.Config.ARGB_8888)
                        val tmpCanvas = Canvas(tmpBmp)
                        tmpCanvas.save()
                        tmpCanvas.translate(tmpW * 0.5f, tmpH * 0.5f)
                        if (abs(angle) > 0.01f) {
                            tmpCanvas.rotate(angle)
                        }
                        tmpCanvas.scale(if (effFlipH) -1f else 1f, if (effFlipV) -1f else 1f)
                        val drawPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                        val dstRect = RectF(-tmpW * 0.5f, -tmpH * 0.5f, tmpW * 0.5f, tmpH * 0.5f)
                        tmpCanvas.drawBitmap(srcBmp, null, dstRect, drawPaint)
                        tmpCanvas.restore()

                        val sx = tmpW.toFloat() / fullW
                        val sy = tmpH.toFloat() / fullH
                        val cx = (rect.left * sx).roundToInt().coerceIn(0, tmpW - 1)
                        val cy = (rect.top * sy).roundToInt().coerceIn(0, tmpH - 1)
                        val cw = (rect.width() * sx).roundToInt().coerceIn(1, tmpW - cx)
                        val ch = (rect.height() * sy).roundToInt().coerceIn(1, tmpH - cy)

                        croppedBmp = Bitmap.createBitmap(tmpBmp, cx, cy, cw, ch)
                        if (croppedBmp !== tmpBmp && !tmpBmp.isRecycled) {
                            tmpBmp.recycle()
                        }
                    }
                    true
                } catch (_: OutOfMemoryError) {
                    oomHit = true
                    PixelLabRenderer.trimMemoryCritical()
                    if (tmpBmp != null && !tmpBmp.isRecycled) tmpBmp.recycle()
                    if (croppedBmp != null && croppedBmp !== srcBmp && !croppedBmp.isRecycled) croppedBmp.recycle()
                    false
                }
                if (savedOk && croppedBmp != null) {
                    val outFile = File(appCtx.filesDir, "media/crop_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png").apply {
                        parentFile?.mkdirs()
                    }
                    val compressedOk = runCatching {
                        FileOutputStream(outFile).use { out ->
                            croppedBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        true
                    }.getOrDefault(false)
                    if (croppedBmp !== srcBmp && !croppedBmp.isRecycled) {
                        croppedBmp.recycle()
                    }
                    if (compressedOk) {
                        outPath = outFile.absolutePath
                    }
                }
                if (hiSrc != null && hiSrc !== croppedBmp && !hiSrc.isRecycled) {
                    hiSrc.recycle()
                }
            }

            RenderCacheManager.postMain {
                if (oomHit) {
                    Toast.makeText(appCtx, "Image too large for device memory", Toast.LENGTH_SHORT).show()
                }
                val savedPath = outPath
                if (savedPath == null) {
                    onComplete(false)
                    return@postMain
                }
                val localDx = rect.centerX() - fullW * 0.5f
                val localDy = rect.centerY() - fullH * 0.5f
                val nx = fullCx + (localDx * cosR - localDy * sinR)
                val ny = fullCy + (localDx * sinR + localDy * cosR)

                pushHistory(prevSnapshot)

                val updatedLayer = sel.copy(
                    uriString = savedPath,
                    x = nx,
                    y = ny,
                    width = rect.width().coerceAtLeast(0.5f),
                    height = rect.height().coerceAtLeast(0.5f),
                    flipH = false,
                    flipV = false,
                    cropOriginalUri = origUri,
                    cropLeft = (rect.left / fullW).coerceIn(0f, 1f),
                    cropTop = (rect.top / fullH).coerceIn(0f, 1f),
                    cropRight = (rect.right / fullW).coerceIn(0f, 1f),
                    cropBottom = (rect.bottom / fullH).coerceIn(0f, 1f),
                    cropStraightenAngle = angle,
                    cropFlipH = effFlipH,
                    cropFlipV = effFlipV
                )
                val curProj = getProject()
                canvasStage.suppressNextAutoFit = true
                updateProjectLive(curProj.copy(layers = curProj.layers.map { if (it.id == sel.id) updatedLayer else it }))
                onRestoreSelection(sel.id)
                onComplete(true)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
        } catch (_: Throwable) {}
    }
}

internal fun ToolPanelHost.applyCanvasCropAsync(onComplete: (Boolean) -> Unit) {
    val proj = getProject()
    val ab = proj.activeArtboard()
    val rect = RectF(canvasStage.cropRect)
    val angle = canvasStage.straightenAngle

    val hasBgCropHistory = ab.background.type == BackgroundType.IMAGE && !ab.background.cropOriginalUri.isNullOrBlank()
    val origBgUri = if (ab.background.type == BackgroundType.IMAGE) {
        ab.background.cropOriginalUri?.takeIf { it.isNotBlank() } ?: ab.background.imageUri
    } else null
    val spanW = if (hasBgCropHistory) (ab.background.cropRight - ab.background.cropLeft).coerceAtLeast(0.01f) else 1f
    val spanH = if (hasBgCropHistory) (ab.background.cropBottom - ab.background.cropTop).coerceAtLeast(0.01f) else 1f
    val fullW = (ab.width.toFloat() / spanW).coerceAtLeast(1f)
    val fullH = (ab.height.toFloat() / spanH).coerceAtLeast(1f)
    val offX = if (hasBgCropHistory) ab.background.cropLeft * fullW else 0f
    val offY = if (hasBgCropHistory) ab.background.cropTop * fullH else 0f
    val prevAngle = if (hasBgCropHistory) ab.background.cropStraightenAngle else 0f
    val effFlipH = ab.background.flipH xor ab.background.cropFlipH
    val effFlipV = ab.background.flipV xor ab.background.cropFlipV
    val effImgRot = ((ab.background.imageRotation + (if (hasBgCropHistory) ab.background.cropImageRotation else 0)) % 360 + 360) % 360

    val fullWi = fullW.roundToInt().coerceAtLeast(1)
    val fullHi = fullH.roundToInt().coerceAtLeast(1)

    val isFullRect = rect.left <= 0.5f &&
        rect.top <= 0.5f &&
        abs(rect.width() - fullW) < 0.5f &&
        abs(rect.height() - fullH) < 0.5f
    if (!hasBgCropHistory && isFullRect && abs(angle) < 0.05f) {
        onComplete(false)
        return
    }

    val cx = rect.left.roundToInt().coerceIn(0, (fullWi - 1).coerceAtLeast(0))
    val cy = rect.top.roundToInt().coerceIn(0, (fullHi - 1).coerceAtLeast(0))
    val nw = rect.width().roundToInt().coerceIn(1, (fullWi - cx).coerceAtLeast(1))
    val nh = rect.height().roundToInt().coerceIn(1, (fullHi - cy).coerceAtLeast(1))

    fun commitCroppedProject(nextBg: com.tzerone.tzphotoedit.model.BackgroundState) {
        val deltaAngle = angle - prevAngle
        val rad = deltaAngle * PI / 180.0
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val origX = ab.x - offX
        val origY = ab.y - offY
        val fullCenterX = origX + fullW * 0.5f
        val fullCenterY = origY + fullH * 0.5f
        val newLayers = proj.layers.map { l ->
            val insideAb = l.x >= ab.x - 16f && l.x <= ab.x + ab.width + 16f &&
                l.y >= ab.y - 16f && l.y <= ab.y + ab.height + 16f
            if (!insideAb) l else {
                val dx = l.x - fullCenterX
                val dy = l.y - fullCenterY
                val rx = fullCenterX + dx * cosA - dy * sinA
                val ry = fullCenterY + dx * sinA + dy * cosA
                l.copyBase(
                    x = rx + offX - cx,
                    y = ry + offY - cy,
                    rotation = l.rotation + deltaAngle
                )
            }
        }

        val prev = snapshotBeforeEdit ?: proj
        pushHistory(prev)

        val croppedProj = proj
            .copy(layers = newLayers)
            .withActiveArtboardUpdated { curAb -> curAb.copy(width = nw, height = nh, background = nextBg) }
        canvasStage.suppressNextAutoFit = true
        updateProjectLive(croppedProj)
        onRestoreSelection(getSelectedLayer()?.id)
        onComplete(true)
    }

    if (ab.background.type == BackgroundType.IMAGE && origBgUri != null) {
        if (hasBgCropHistory && cx == 0 && cy == 0 && abs(nw - fullWi) <= 1 && abs(nh - fullHi) <= 1 &&
            abs(angle) < 0.05f && !effFlipH && !effFlipV && effImgRot == 0
        ) {
            val nextBg = ab.background.copy(
                imageUri = origBgUri,
                imageRotation = 0,
                flipH = false,
                flipV = false,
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
            commitCroppedProject(nextBg)
            return
        }

        val appCtx = context.applicationContext
        RenderCacheManager.renderExecutor.execute {
            try {
                var outBmp: Bitmap? = null
                var oomHit = false
                var outBg: com.tzerone.tzphotoedit.model.BackgroundState? = null
                try {
                    outBmp = Bitmap.createBitmap(nw, nh, Bitmap.Config.ARGB_8888)
                    val c = Canvas(outBmp)
                    c.save()
                    c.translate(-cx.toFloat(), -cy.toFloat())
                    if (abs(angle) > 0.01f) {
                        c.rotate(angle, fullW * 0.5f, fullH * 0.5f)
                    }
                    val neutralProj = proj.copy(
                        width = fullWi,
                        height = fullHi,
                        effects = EffectsState(),
                        background = ab.background.copy(
                            imageUri = origBgUri,
                            imageRotation = effImgRot,
                            flipH = effFlipH,
                            flipV = effFlipV,
                            circular = false,
                            cornerRadii = listOf(0f, 0f, 0f, 0f),
                            cropOriginalUri = null
                        )
                    )
                    PixelLabRenderer.renderBackground(appCtx, c, neutralProj, fullW, fullH)
                    c.restore()

                    val outFile = File(appCtx.filesDir, "media/bg_crop_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.png").apply {
                        parentFile?.mkdirs()
                    }
                    val ok = runCatching {
                        FileOutputStream(outFile).use { out ->
                            outBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                        true
                    }.getOrDefault(false)
                    if (ok) {
                        outBg = ab.background.copy(
                            imageUri = outFile.absolutePath,
                            imageRotation = 0,
                            flipH = false,
                            flipV = false,
                            cropOriginalUri = origBgUri,
                            cropLeft = (cx.toFloat() / fullW).coerceIn(0f, 1f),
                            cropTop = (cy.toFloat() / fullH).coerceIn(0f, 1f),
                            cropRight = ((cx + nw).toFloat() / fullW).coerceIn(0f, 1f),
                            cropBottom = ((cy + nh).toFloat() / fullH).coerceIn(0f, 1f),
                            cropStraightenAngle = angle,
                            cropFlipH = effFlipH,
                            cropFlipV = effFlipV,
                            cropImageRotation = effImgRot
                        )
                    }
                } catch (_: OutOfMemoryError) {
                    oomHit = true
                    PixelLabRenderer.trimMemoryCritical()
                } finally {
                    if (outBmp != null && !outBmp.isRecycled) outBmp.recycle()
                }

                RenderCacheManager.postMain {
                    if (oomHit) {
                        Toast.makeText(appCtx, "Image too large for device memory", Toast.LENGTH_SHORT).show()
                    }
                    val nextBg = outBg
                    if (nextBg == null) {
                        onComplete(false)
                    } else {
                        commitCroppedProject(nextBg)
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.PixelLabRenderer.trimMemoryCritical()
            } catch (_: Throwable) {}
        }
        return
    }

    commitCroppedProject(ab.background)
}
