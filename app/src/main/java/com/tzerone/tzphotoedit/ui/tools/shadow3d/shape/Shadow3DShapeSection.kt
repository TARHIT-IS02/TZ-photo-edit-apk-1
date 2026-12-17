package com.tzerone.tzphotoedit.ui.tools.shadow3d.shape

import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset

/**
 * Modular descriptor and projection helpers for 3D Shadow -> 3D Shape (Extruded Projection) mode.
 */
internal object Shadow3DShapeSection {
    val preset: ThreeDShadowPreset = ThreeDShadowPreset.EXTRUDED_PROJECTION
    const val label: String = "3D Shape"
    val iconRes: Int = R.drawable.ic_3d_shadow

    fun applyDefaults(current: ThreeDShadowConfig): ThreeDShadowConfig {
        return current.copy(
            enabled = true,
            preset = preset
        )
    }
}
