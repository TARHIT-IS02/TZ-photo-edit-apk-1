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

internal fun ToolPanelHost.buildCropToolUi(body: LinearLayout, isImageLayer: Boolean) {
    val ratios: List<Triple<String, Int, Float?>> = listOf(
        Triple("Free", R.drawable.ic_crop_tool, null),
        Triple("1:1", R.drawable.ic_aspect_1_1, 1f),
        Triple("3:4", R.drawable.ic_aspect_3_4, 3f / 4f),
        Triple("4:3", R.drawable.ic_aspect_4_3, 4f / 3f),
        Triple("16:9", R.drawable.ic_aspect_16_9, 16f / 9f),
        Triple("9:16", R.drawable.ic_aspect_9_16, 9f / 16f)
    )

    val d = isDark()
    val inactiveTint = ThemeManager.iconInactive(d)
    val selectedTint = ThemeManager.iconActive(d)
    val dividerColor = ThemeManager.dividerColor(d)

    fun formatDeg(deg: Float): String {
        val clean = if (abs(deg) < 0.05f) 0f else deg
        return String.format(Locale.US, "%.1f°", clean)
    }

    data class OptTile(
        val root: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    fun styleOptTile(tile: OptTile, selected: Boolean) {
        if (selected) {
            tile.root.background = GradientDrawable().apply {
                setColor(ThemeManager.selectedStripBubble(d))
                cornerRadius = dp(10).toFloat()
                if (d) setStroke(dp(1), ThemeManager.accentPrimary(true))
            }
            tile.icon.setColorFilter(selectedTint)
            tile.label.setTextColor(selectedTint)
        } else {
            tile.root.background = null
            tile.icon.setColorFilter(inactiveTint)
            tile.label.setTextColor(inactiveTint)
        }
    }

    fun createOptTile(
        iconRes: Int,
        labelText: String,
        minW: Int = dp(64),
        endMargin: Int = dp(4),
        onClick: () -> Unit
    ): OptTile {
        val tileLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            minimumWidth = minW
            setPadding(dp(8), dp(8), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = endMargin
            }
        }
        val iv = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(23), dp(23))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
            setColorFilter(inactiveTint)
        }
        val tv = TextView(context).apply {
            text = labelText
            textSize = 10.5f
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            setTextColor(inactiveTint)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
            }
        }
        tileLayout.addView(iv)
        tileLayout.addView(tv)
        val holder = OptTile(tileLayout, iv, tv)
        tileLayout.setOnClickListener { onClick() }
        return holder
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            cropFeatureEnabled = true
            cropStraightenBarOpen = false
            canvasStage.resetCrop()
            canvasStage.toolMode = CanvasStageView.StageToolMode.CROP
            if (isImageLayer) {
                (getSelectedLayer() as? ImageLayer)?.let { img ->
                    updateSelectedLayerLive(
                        img.copy(
                            circularCrop = false,
                            flipH = img.cropFlipH,
                            flipV = img.cropFlipV
                        )
                    )
                }
            } else {
                val p = getProject()
                updateProjectLive(
                    p.withActiveArtboardUpdated { ab ->
                        ab.copy(
                            background = ab.background.copy(
                                circular = false,
                                flipH = ab.background.cropFlipH,
                                flipV = ab.background.cropFlipV,
                                imageRotation = ((360 - (ab.background.cropImageRotation % 360)) % 360)
                            )
                        )
                    }
                )
            }
            refreshActiveTool()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(4), dp(4))

        var currentAngle = canvasStage.straightenAngle.coerceIn(-45f, 45f)
        var suppressSlider = false

        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(40)
            )
        }

        val enabledHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val enabledLabel = TextView(context).apply {
            text = "Enabled : "
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
        }
        val cropContentBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(72)
            ).apply {
                topMargin = dp(2)
            }
            visibility = View.VISIBLE
            alpha = if (cropFeatureEnabled) 1f else 0.58f
        }
        val enabledSwitch = SwitchMaterial(context).apply {
            isChecked = cropFeatureEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, isChecked ->
                cropFeatureEnabled = isChecked
                cropContentBox.visibility = View.VISIBLE
                cropContentBox.alpha = if (isChecked) 1f else 0.58f
                if (!isChecked) {
                    cropStraightenBarOpen = false
                }
                canvasStage.toolMode = if (isChecked) {
                    CanvasStageView.StageToolMode.CROP
                } else {
                    CanvasStageView.StageToolMode.NORMAL
                }
            }
        }
        enabledHeaderRow.addView(enabledLabel)
        enabledHeaderRow.addView(enabledSwitch)

        val straightenBarRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            visibility = View.GONE
        }

        val tvStraightenVal = TextView(context).apply {
            text = formatDeg(currentAngle)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(tealColor())
            minWidth = dp(44)
            gravity = Gravity.CENTER
        }

        val btnMinus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_minus)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        val seekStraighten = SeekBar(context).apply {
            max = 180
            minimumHeight = 0
            ThemeManager.applySeekBarTheme(this, d)
            layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
        }

        val btnPlus = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_plus_simple)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        val btnAngleReset = ImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply {
                marginStart = dp(6)
            }
            background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(this)
            setImageResource(R.drawable.ic_reset)
            setColorFilter(ThemeManager.textPrimary(d))
            setPadding(dp(6), dp(6), dp(6), dp(6))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }

        straightenBarRow.addView(tvStraightenVal)
        straightenBarRow.addView(btnMinus)
        straightenBarRow.addView(seekStraighten)
        straightenBarRow.addView(btnPlus)
        straightenBarRow.addView(btnAngleReset)

        topSlot.addView(enabledHeaderRow)
        topSlot.addView(straightenBarRow)
        pinHeaderRow(leftCol, topSlot, horizontalPadDp = 8, topPadDp = 4)

        val straightenWrap = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        lateinit var straightenTile: OptTile
        val straightenModDot = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(6), dp(6), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6)
                marginEnd = dp(8)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2F6BFF"))
            }
            visibility = View.GONE
        }

        fun syncTopAndStraightenUi(angleDeg: Float) {
            currentAngle = angleDeg.coerceIn(-45f, 45f)
            val modified = abs(currentAngle) > 0.05f
            tvStraightenVal.text = formatDeg(currentAngle)
            btnAngleReset.visibility = if (modified) View.VISIBLE else View.GONE
            straightenModDot.visibility = if (modified && !cropStraightenBarOpen) View.VISIBLE else View.GONE

            val showSlider = cropFeatureEnabled && cropStraightenBarOpen
            straightenBarRow.visibility = if (showSlider) View.VISIBLE else View.GONE
            enabledHeaderRow.visibility = if (showSlider) View.GONE else View.VISIBLE
            styleOptTile(straightenTile, showSlider)
        }

        straightenTile = createOptTile(
            R.drawable.ic_straighten_cw,
            "Straighten",
            minW = dp(62),
            endMargin = 0
        ) {
            cropStraightenBarOpen = !cropStraightenBarOpen
            syncTopAndStraightenUi(currentAngle)
        }
        straightenWrap.addView(straightenTile.root)
        straightenWrap.addView(straightenModDot)
        cropContentBox.addView(straightenWrap)

        cropContentBox.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(42)).apply {
                marginStart = dp(4)
                marginEnd = dp(6)
            }
            setBackgroundColor(dividerColor)
        })

        val optionsScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            )
        }
        val optionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(4), 0)
        }
        optionsScroll.addView(optionsRow)
        cropContentBox.addView(optionsScroll)
        leftCol.addView(cropContentBox)
        bindScrollMemory("crop_strip", optionsScroll)

        suppressSlider = true
        seekStraighten.progress = ((currentAngle + 45f) * 2f).roundToInt().coerceIn(0, 180)
        suppressSlider = false
        syncTopAndStraightenUi(currentAngle)

        fun applyAngleFromStepper(nextDeg: Float) {
            val clamped = nextDeg.coerceIn(-45f, 45f)
            suppressSlider = true
            seekStraighten.progress = ((clamped + 45f) * 2f).roundToInt().coerceIn(0, 180)
            suppressSlider = false
            canvasStage.setStraightenAngle(clamped)
            syncTopAndStraightenUi(clamped)
        }

        seekStraighten.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (suppressSlider) return
                val deg = -45f + progress * 0.5f
                if (fromUser) {
                    canvasStage.setStraightenAngle(deg)
                }
                syncTopAndStraightenUi(deg)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                RenderCacheManager.setInteractiveDrag(true)
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                RenderCacheManager.setInteractiveDrag(false)
            }
        })

        btnMinus.setOnClickListener { applyAngleFromStepper(currentAngle - 0.5f) }
        btnPlus.setOnClickListener { applyAngleFromStepper(currentAngle + 0.5f) }
        btnAngleReset.setOnClickListener {
            applyAngleFromStepper(0f)
        }

        val ratioTiles = mutableListOf<Pair<Float?, OptTile>>()
        lateinit var manualTile: OptTile
        fun syncRatioHighlights() {
            val isManual = canvasStage.cropManualMode
            styleOptTile(manualTile, isManual)
            val curRatio = canvasStage.cropAspectRatio
            for ((r, tile) in ratioTiles) {
                val isSel = !isManual && (
                    (r == null && curRatio == null) ||
                        (r != null && curRatio != null && abs(r - curRatio) < 0.001f)
                    )
                styleOptTile(tile, isSel)
            }
        }

        manualTile = createOptTile(R.drawable.ic_marquee_select, "Manual") {
            canvasStage.enableManualCropMode()
            syncRatioHighlights()
        }
        optionsRow.addView(manualTile.root)

        for ((label, iconRes, ratio) in ratios) {
            val tile = createOptTile(iconRes, label) {
                canvasStage.setCropAspectRatio(ratio)
                syncRatioHighlights()
            }
            ratioTiles.add(ratio to tile)
            optionsRow.addView(tile.root)
        }
        syncRatioHighlights()

        optionsRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                setMargins(dp(4), dp(4), dp(6), dp(4))
            }
            setBackgroundColor(dividerColor)
        })

        fun addActionTile(
            iconRes: Int,
            label: String,
            activeProvider: () -> Boolean = { false },
            onClick: () -> Unit
        ) {
            lateinit var tile: OptTile
            tile = createOptTile(iconRes, label) {
                onClick()
                styleOptTile(tile, activeProvider())
            }
            styleOptTile(tile, activeProvider())
            optionsRow.addView(tile.root)
        }

        if (isImageLayer) {
            addActionTile(
                R.drawable.ic_circle_outline,
                "Circle",
                { (getSelectedLayer() as? ImageLayer)?.circularCrop == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(circularCrop = !it.circularCrop))
                }
            }
            addActionTile(
                R.drawable.ic_flip_h,
                "Flip H",
                { (getSelectedLayer() as? ImageLayer)?.let { it.flipH xor it.cropFlipH } == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(flipH = !it.flipH))
                }
            }
            addActionTile(
                R.drawable.ic_flip_v,
                "Flip V",
                { (getSelectedLayer() as? ImageLayer)?.let { it.flipV xor it.cropFlipV } == true }
            ) {
                (getSelectedLayer() as? ImageLayer)?.let {
                    updateSelectedLayerLive(it.copy(flipV = !it.flipV))
                }
            }
        } else {
            addActionTile(
                R.drawable.ic_circle_outline,
                "Circle",
                { getProject().activeArtboard().background.circular }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(circular = !ab.background.circular))
                })
            }
            addActionTile(
                R.drawable.ic_flip_h,
                "Flip H",
                {
                    val bg = getProject().activeArtboard().background
                    bg.flipH xor bg.cropFlipH
                }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(flipH = !ab.background.flipH))
                })
            }
            addActionTile(
                R.drawable.ic_flip_v,
                "Flip V",
                {
                    val bg = getProject().activeArtboard().background
                    bg.flipV xor bg.cropFlipV
                }
            ) {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    ab.copy(background = ab.background.copy(flipV = !ab.background.flipV))
                })
            }
            addActionTile(R.drawable.ic_rotate_bg, "Rotate 90°") {
                val p = getProject()
                updateProjectLive(p.withActiveArtboardUpdated { ab ->
                    val rot = (ab.background.imageRotation + 90) % 360
                    ab.copy(background = ab.background.copy(imageRotation = rot))
                })
            }
        }
    }
}
