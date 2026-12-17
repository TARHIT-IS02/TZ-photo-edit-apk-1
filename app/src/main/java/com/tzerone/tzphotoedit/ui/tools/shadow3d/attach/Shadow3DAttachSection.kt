package com.tzerone.tzphotoedit.ui.tools.shadow3d.attach

import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset

/**
 * Modular descriptor and default geometry helpers for 3D Shadow -> Attached mode.
 */
internal object Shadow3DAttachSection {
    val preset: ThreeDShadowPreset = ThreeDShadowPreset.ATTACHED
    const val label: String = "Attached"
    val iconRes: Int = R.drawable.ic_shadow

    fun applyDefaults(current: ThreeDShadowConfig): ThreeDShadowConfig {
        return current.copy(
            enabled = true,
            preset = preset
        )
    }
}
