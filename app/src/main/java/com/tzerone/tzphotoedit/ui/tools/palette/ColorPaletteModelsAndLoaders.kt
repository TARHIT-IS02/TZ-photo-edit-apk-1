package com.tzerone.tzphotoedit.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.palette.ColorPaletteCardFactory
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class PaletteTab { COLORS, GRADIENTS, HARMONIES }
internal enum class PaletteSource { ELEMENT, CANVAS, EXTERNAL }
internal enum class PaletteApplyTarget(val label: String) {
    FILL("Fill"),
    STROKE("Stroke"),
    SHADOW("Shadow"),
    CANVAS_BG("Canvas BG")
}

internal var savedPaletteTab: PaletteTab = PaletteTab.COLORS
internal var savedPaletteSource: PaletteSource = PaletteSource.ELEMENT
internal var savedPaletteApplyTarget: PaletteApplyTarget = PaletteApplyTarget.FILL
internal var savedExternalImagePath: String? = null
internal val paletteAnalysisCache = object : LinkedHashMap<String, ColorPaletteAnalyzer.PaletteAnalysisResult>(12, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ColorPaletteAnalyzer.PaletteAnalysisResult>?): Boolean {
        return size > 10
    }
}

internal fun decodeSampledBitmapForPalette(path: String, maxDim: Int = 220): Bitmap? {
    if (path.isBlank()) return null
    val optsBounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { BitmapFactory.decodeFile(path, optsBounds) }
    val w = optsBounds.outWidth
    val h = optsBounds.outHeight
    if (w > 0 && h > 0) {
        var sample = 1
        while (max(w / sample, h / sample) > maxDim * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = runCatching { BitmapFactory.decodeFile(path, opts) }.getOrNull() ?: return null
        val curMax = max(raw.width, raw.height).coerceAtLeast(1)
        if (curMax <= maxDim) return raw
        val scale = maxDim.toFloat() / curMax.toFloat()
        val nw = (raw.width * scale).roundToInt().coerceAtLeast(4)
        val nh = (raw.height * scale).roundToInt().coerceAtLeast(4)
        val scaled = Bitmap.createScaledBitmap(raw, nw, nh, true)
        if (scaled !== raw && !raw.isRecycled) raw.recycle()
        return scaled
    }
    return null
}

internal fun bitmapToAnalysis(
    bmp: Bitmap,
    sourceGradient: GradientFill? = null
): ColorPaletteAnalyzer.PaletteAnalysisResult {
    val safeBmp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
        bmp.config == Bitmap.Config.HARDWARE
    ) {
        bmp.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        bmp
    }
    val w = safeBmp.width.coerceAtLeast(1)
    val h = safeBmp.height.coerceAtLeast(1)
    val px = IntArray(w * h)
    safeBmp.getPixels(px, 0, w, 0, 0, w, h)
    if (safeBmp !== bmp && !safeBmp.isRecycled) safeBmp.recycle()
    return ColorPaletteAnalyzer.analyzePixels(px, w, h, sourceGradient)
    }
