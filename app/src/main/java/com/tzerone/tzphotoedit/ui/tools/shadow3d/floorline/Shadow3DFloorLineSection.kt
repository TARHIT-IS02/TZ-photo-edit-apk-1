package com.tzerone.tzphotoedit.ui.tools.shadow3d.floorline

import android.view.View
import android.widget.LinearLayout
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addPixelLabSlider
import kotlin.math.roundToInt

/**
 * Modular Floor Line controls (size, floor rotation) for 3D Shadow -> Floor Line mode.
 */
internal object Shadow3DFloorLineSection {
    val preset: ThreeDShadowPreset = ThreeDShadowPreset.FLOOR_LINE
    const val label: String = "Floor Line"
    val iconRes: Int = R.drawable.ic_align_edge_bottom

    fun applyDefaults(current: ThreeDShadowConfig): ThreeDShadowConfig {
        return current.copy(
            enabled = true,
            preset = preset
        )
    }

    fun buildControls(
        host: ToolPanelHost,
        initial: ThreeDShadowConfig,
        visibleInitially: Boolean,
        onUpdate: ((ThreeDShadowConfig) -> ThreeDShadowConfig) -> Unit
    ): LinearLayout {
        val box = LinearLayout(host.context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (visibleInitially) View.VISIBLE else View.GONE
        }
        host.addPixelLabSlider(box, "size", 15, 350, initial.floorScale.coerceIn(15, 350), { "$it%" }) { v ->
            onUpdate { it.copy(enabled = true, floorScale = v) }
        }
        host.addPixelLabSlider(box, "floor rotation", -180, 180, initial.floorRotation.roundToInt().coerceIn(-180, 180), { "${it}°" }) { v ->
            onUpdate { it.copy(enabled = true, floorRotation = v.toFloat()) }
        }
        return box
    }
}
