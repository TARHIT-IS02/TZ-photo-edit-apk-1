package com.tzerone.tzphotoedit.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SettingsBackupCodec
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal fun SettingsDialogController.showAppGuideDialogImpl(context: Context, initialCategoryIndex: Int = 0) {
    val d = ThemeManager.isDark(context)
    val dm = context.resources.displayMetrics
    fun dp(v: Int): Int = (v * dm.density).roundToInt()

    val accent = ThemeManager.accentPrimary(d)
    val txtPri = ThemeManager.textPrimary(d)
    val txtSec = ThemeManager.textSecondary(d)

    data class GuideSection(val category: String, val heading: String, val summary: String)

    val allSections = listOf(
        GuideSection(
            "How to Use",
            "Canvas, Selection & 0.4s Context Menu",
            "Tap any layer to select and move/resize/rotate it. Hold on a layer for 0.4s to open the context menu (Copy, Delete, Front/Back, Multi-Select). Pinch with two fingers to zoom or pan around artboards."
        ),
        GuideSection(
            "How to Use",
            "Multi-Select Simultaneous Editing",
            "Select 2+ layers via the Layers drawer or canvas Multi-Select. Every compatible effect — Color, Opacity, Position, Rotate, 3D Rotate, Stroke, Shadow, Inner Shadow, Emboss, Eyedropper, Texture, Filters, Blur, Reflection & Pathfinder — updates all selected items at once."
        ),
        GuideSection(
            "How to Use",
            "Slider Precision (+ / −) & Tool Reset (↺)",
            "Every slider across the app includes − and + buttons for exact 1-step precision. Use the Reset button (↺) between ✓ and ✕ in Curve and slider tools to restore defaults cleanly."
        ),
        GuideSection(
            "Text",
            "Typography, Size, Spacing, Curve & Text Background",
            "Double-tap text on canvas or pick Edit Text. Customize Fonts, Bold/Italic/Underline/Strikethrough, Align, Padding, Letter/Line Spacing, Curve arc bending (with Reset), and Text Background (with Color/Gradient, Corner Radius & Size). The bounding box automatically fits tightly and grows cleanly as text, stroke or background expands."
        ),
        GuideSection(
            "Text",
            "Text Effects, Texture & 3D Text",
            "Apply Solid/Gradient fills, Eyedropper color sampling, Image Textures, Stroke outline, Drop Shadow, Inner Shadow, Emboss lighting, Reflection, Opacity, Perspective, Mask & full 3D Text extrusion with Depth, Angle, Darken and Light Angle Dial."
        ),
        GuideSection(
            "Image & Cutout",
            "Cutout & Vertical Left Menu",
            "Open Cutout on an Image layer to access Lasso, Polygon, Rectangle, Ellipse, Quick Select, Auto Select and Color Range at the bottom, while Mode (New/Add/Subtract/Intersect), Refine modifiers (Feather, Expand, Smooth, Contrast), Brush Size and Tolerance appear in a compact vertical side menu on the left edge alongside the Cut/Copy/Keep/Erase action HUD."
        ),
        GuideSection(
            "Image & Cutout",
            "Crop, Warp, Retouch, Erase Color & Blur",
            "Crop/straighten non-destructively (aspect presets or circular clip) and adjust Corner Radius. Use Brush or Paper Warp without blurring original detail, Bitmap Eraser, Retouch (Heal/Dodge/Burn/Blur/Mosaic), Remove Color, Color Filters, and Blur (defaults to 100% intensity when enabled across Normal/Box/Lens/Radial/Zoom modes)."
        ),
        GuideSection(
            "Shapes & 3D",
            "Shapes, Arrows, Bezier & Radius",
            "Create geometric Shapes (Rectangle, Circle, Star, Polygon, Heart, etc.), Arrows with Start/End heads & stem/head sliders, or freeform Bezier vector paths. Adjust 4-corner independent or locked Radius on images, rectangles and artboard backgrounds."
        ),
        GuideSection(
            "Shapes & 3D",
            "Pathfinder & Shape Builder",
            "Overlap or multi-select 2+ vector shapes/text layers and open Pathfinder for instant Unite, Subtract, Intersect or Exclude boolean operations, or use Shape Builder to merge and remove regions interactively."
        ),
        GuideSection(
            "Shapes & 3D",
            "3D Rotate & 3D Shadow (Floor Line Rotation)",
            "Rotate any layer in X/Y space with 3D Rotate. Open 3D Shadow to project Attached, 3D Shape or Floor Line shadows — including Floor Line Size & Floor Rotation (-180° to 180°), whole-shadow Angle, Stretch, Expand, Hardness and Blur."
        ),
        GuideSection(
            "Brushes & Canvas",
            "Paint Brush, Eraser, Canvas, Grid & Export",
            "Paint freehand strokes with Size, Hardness, Opacity, Flow & Brush presets; the circular brush indicator appears cleanly only as a preview while adjusting the Size slider. Manage multiple Artboards, Background Color/Gradient/Image/Stripes/Vignette/Noise, Magnetic Grid & Snap guides, Auto-Save recovery, and PNG/JPG/WebP Export."
        )
    )

    val categories = listOf("All Tools", "How to Use", "Text", "Image & Cutout", "Shapes & 3D", "Brushes & Canvas")
    var selectedCatIdx = initialCategoryIndex.coerceIn(0, categories.lastIndex)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "App Guide",
        subtitle = "Complete TZ Photo Edit tools & workflow manual",
        fixedHeight = ThemeManager.standardPopupDialogHeight(context),
        isNested = true,
        scrollableFixedBody = true,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CLOSE", accent) { cd -> cd.dismiss() }
        )
    ) { body, _ ->
        val catScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val catRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        catScroll.addView(catRow)
        body.addView(catScroll)

        val cardsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        body.addView(cardsContainer)

        val catButtons = mutableListOf<Pair<Int, TextView>>()
        fun renderCards() {
            catButtons.forEach { (idx, tv) ->
                val active = idx == selectedCatIdx
                tv.setTextColor(ThemeManager.pillTextColor(d, active))
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
            }
            cardsContainer.removeAllViews()
            val activeCat = categories[selectedCatIdx]
            val filtered = if (selectedCatIdx == 0) allSections else allSections.filter { it.category == activeCat }
            filtered.forEachIndexed { idx, item ->
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 12)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx < filtered.lastIndex) bottomMargin = dp(9)
                    }
                }
                if (selectedCatIdx == 0) {
                    card.addView(TextView(context).apply {
                        text = item.category.uppercase()
                        textSize = 9.5f
                        typeface = Typeface.DEFAULT_BOLD
                        letterSpacing = 0.08f
                        setTextColor(txtSec)
                        setPadding(0, 0, 0, dp(2))
                    })
                }
                card.addView(TextView(context).apply {
                    text = item.heading
                    textSize = 13.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent)
                    setPadding(0, 0, 0, dp(4))
                })
                card.addView(TextView(context).apply {
                    text = item.summary
                    textSize = 12f
                    setLineSpacing(0f, 1.28f)
                    setTextColor(txtPri)
                })
                cardsContainer.addView(card)
            }
        }

        categories.forEachIndexed { idx, catLabel ->
            val chip = TextView(context).apply {
                text = catLabel
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (idx < categories.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (selectedCatIdx == idx) return@setOnClickListener
                    selectedCatIdx = idx
                    renderCards()
                }
            }
            catButtons.add(idx to chip)
            catRow.addView(chip)
        }
        renderCards()
    }
    scaffold.dialog.show()
}

