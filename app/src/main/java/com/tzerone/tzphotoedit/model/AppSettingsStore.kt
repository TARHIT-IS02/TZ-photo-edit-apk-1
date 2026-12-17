package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import org.json.JSONObject

data class AppSettingsData(
    val snapEnabled: Boolean = true,
    val artboardSnapEnabled: Boolean = true,
    val rotationSnapEnabled: Boolean = true,
    val positionSnapEnabled: Boolean = true,
    val advancedGridTool: Boolean = false,
    val fpsMeterEnabled: Boolean = false,
    val autoHidePanelsWhileDrawing: Boolean = false,
    val cutoutHighContrastAnts: Boolean = true,
    val confirmBeforeDeleteLayer: Boolean = false,
    val dragToSelectEnabled: Boolean = true,
    val markToSelectEnabled: Boolean = true,
    val defaultGridSize: Int = 50,
    val defaultGridOpacity: Int = 85,
    val defaultGridColor: Int = Color.parseColor("#808080"),
    val defaultSnapStrength: Int = 70,
    val defaultMagneticField: Int = 14,
    val exportDefaultPreset: String = "ORIGINAL", // ORIGINAL, DEFAULT, LOW, MEDIUM, HIGH, VERY_HIGH, ULTRA
    val exportDefaultFormat: String = "AUTO", // AUTO, JPG, PNG, SVG
    val footerShowTemplates: Boolean = true,
    val footerShowText: Boolean = true,
    val footerShowImage: Boolean = true,
    val footerShowShapes: Boolean = true,
    val footerShowBg: Boolean = true,
    val footerShowEffectsTab: Boolean = true,
    val effectsEnabled: Boolean = true
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("snapEnabled", snapEnabled)
        put("artboardSnapEnabled", artboardSnapEnabled)
        put("rotationSnapEnabled", rotationSnapEnabled)
        put("positionSnapEnabled", positionSnapEnabled)
        put("advancedGridTool", advancedGridTool)
        put("fpsMeterEnabled", fpsMeterEnabled)
        put("autoHidePanelsWhileDrawing", autoHidePanelsWhileDrawing)
        put("cutoutHighContrastAnts", cutoutHighContrastAnts)
        put("confirmBeforeDeleteLayer", confirmBeforeDeleteLayer)
        put("dragToSelectEnabled", dragToSelectEnabled)
        put("markToSelectEnabled", markToSelectEnabled)
        put("defaultGridSize", defaultGridSize.coerceIn(8, 400))
        put("defaultGridOpacity", defaultGridOpacity.coerceIn(5, 100))
        put("defaultGridColor", defaultGridColor)
        put("defaultSnapStrength", defaultSnapStrength.coerceIn(0, 100))
        put("defaultMagneticField", defaultMagneticField.coerceIn(2, 60))
        put("exportDefaultPreset", exportDefaultPreset)
        put("exportDefaultFormat", exportDefaultFormat)
        put("footerShowTemplates", footerShowTemplates)
        put("footerShowText", footerShowText)
        put("footerShowImage", footerShowImage)
        put("footerShowShapes", footerShowShapes)
        put("footerShowBg", footerShowBg)
        put("footerShowEffectsTab", footerShowEffectsTab)
        put("effectsEnabled", effectsEnabled)
    }

    companion object {
        fun fromJson(obj: JSONObject?): AppSettingsData {
            if (obj == null) return AppSettingsData()
            val def = AppSettingsData()
            return AppSettingsData(
                snapEnabled = obj.optBoolean("snapEnabled", def.snapEnabled),
                artboardSnapEnabled = obj.optBoolean("artboardSnapEnabled", def.artboardSnapEnabled),
                rotationSnapEnabled = obj.optBoolean("rotationSnapEnabled", def.rotationSnapEnabled),
                positionSnapEnabled = obj.optBoolean("positionSnapEnabled", def.positionSnapEnabled),
                advancedGridTool = obj.optBoolean("advancedGridTool", def.advancedGridTool),
                fpsMeterEnabled = obj.optBoolean("fpsMeterEnabled", def.fpsMeterEnabled),
                autoHidePanelsWhileDrawing = obj.optBoolean("autoHidePanelsWhileDrawing", def.autoHidePanelsWhileDrawing),
                cutoutHighContrastAnts = obj.optBoolean("cutoutHighContrastAnts", def.cutoutHighContrastAnts),
                confirmBeforeDeleteLayer = obj.optBoolean("confirmBeforeDeleteLayer", def.confirmBeforeDeleteLayer),
                dragToSelectEnabled = obj.optBoolean("dragToSelectEnabled", def.dragToSelectEnabled),
                markToSelectEnabled = obj.optBoolean("markToSelectEnabled", def.markToSelectEnabled),
                defaultGridSize = obj.optInt("defaultGridSize", def.defaultGridSize).coerceIn(8, 400),
                defaultGridOpacity = obj.optInt("defaultGridOpacity", def.defaultGridOpacity).coerceIn(5, 100),
                defaultGridColor = obj.optInt("defaultGridColor", def.defaultGridColor),
                defaultSnapStrength = obj.optInt("defaultSnapStrength", def.defaultSnapStrength).coerceIn(0, 100),
                defaultMagneticField = obj.optInt("defaultMagneticField", def.defaultMagneticField).coerceIn(2, 60),
                exportDefaultPreset = when (
                    obj.optString("exportDefaultPreset", def.exportDefaultPreset).ifBlank { def.exportDefaultPreset }
                ) {
                    "1K" -> "MEDIUM"
                    "2K" -> "HIGH"
                    "4K" -> "VERY_HIGH"
                    "8K" -> "ULTRA"
                    else -> obj.optString("exportDefaultPreset", def.exportDefaultPreset).ifBlank { def.exportDefaultPreset }
                },
                exportDefaultFormat = obj.optString("exportDefaultFormat", def.exportDefaultFormat).ifBlank { def.exportDefaultFormat },
                footerShowTemplates = obj.optBoolean("footerShowTemplates", def.footerShowTemplates),
                footerShowText = obj.optBoolean("footerShowText", def.footerShowText),
                footerShowImage = obj.optBoolean("footerShowImage", def.footerShowImage),
                footerShowShapes = obj.optBoolean("footerShowShapes", def.footerShowShapes),
                footerShowBg = obj.optBoolean("footerShowBg", def.footerShowBg),
                footerShowEffectsTab = obj.optBoolean("footerShowEffectsTab", def.footerShowEffectsTab),
                effectsEnabled = obj.optBoolean("effectsEnabled", def.effectsEnabled)
            )
        }
    }
}

object AppSettingsStore {
    private const val PREFS_NAME = "tz_photo_edit_prefs"
    private const val KEY_APP_SETTINGS = "app_settings_v1"
    private const val KEY_SELECTION_DEFAULTS_V2 = "selection_defaults_migrated_v2"

    @Volatile
    private var cached: AppSettingsData? = null

    @Synchronized
    fun get(context: Context): AppSettingsData {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = runCatching { prefs.getString(KEY_APP_SETTINGS, null) }.getOrNull()
        var parsed = if (!raw.isNullOrBlank()) {
            runCatching { AppSettingsData.fromJson(JSONObject(raw)) }.getOrNull()
        } else null
        if (!prefs.getBoolean(KEY_SELECTION_DEFAULTS_V2, false)) {
            val upgraded = (parsed ?: AppSettingsData()).copy(
                dragToSelectEnabled = true,
                markToSelectEnabled = true
            )
            parsed = upgraded
            runCatching {
                prefs.edit()
                    .putString(KEY_APP_SETTINGS, upgraded.toJson().toString())
                    .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                    .apply()
            }
        }
        return (parsed ?: AppSettingsData()).also { cached = it }
    }

    @Synchronized
    fun update(context: Context, transform: (AppSettingsData) -> AppSettingsData): AppSettingsData {
        val next = transform(get(context))
        cached = next
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_SETTINGS, next.toJson().toString())
                .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                .apply()
        }
        return next
    }

    @Synchronized
    fun replace(context: Context, value: AppSettingsData): AppSettingsData {
        cached = value
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_SETTINGS, value.toJson().toString())
                .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                .apply()
        }
        return value
    }

    @Synchronized
    fun reset(context: Context): AppSettingsData {
        return replace(context, AppSettingsData())
    }
}
