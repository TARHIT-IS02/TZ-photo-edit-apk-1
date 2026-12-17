package com.tzerone.tzphotoedit.model

import android.content.Context
import com.tzerone.tzphotoedit.ui.ThemeManager
import org.json.JSONArray
import org.json.JSONObject

data class SettingsBackupPayload(
    val formatVersion: Int,
    val themeMode: ThemeManager.ThemeMode,
    val appSettings: AppSettingsData,
    val grid: GridState,
    val toolsModifier: Map<ToolArea, List<ToolEntry>>
)

object SettingsBackupCodec {

    const val FORMAT_ID = "tz_photo_edit_settings"
    const val CURRENT_VERSION = 1

    fun gridToJson(grid: GridState): JSONObject = JSONObject().apply {
        put("en", grid.enabled)
        put("sn", grid.snap)
        put("abSn", grid.artboardSnap)
        put("sg", grid.showGuides)
        put("spg", grid.showPixelGrid)
        put("sz", grid.size)
        put("op", grid.opacity)
        put("col", grid.color)
        put("str", grid.snapStrength)
        put("fld", grid.magneticField)
        put("rows", grid.rows)
        put("cols", grid.cols)
        put("hg", JSONArray().apply { grid.hGuides.forEach { put(it.toDouble()) } })
        put("vg", JSONArray().apply { grid.vGuides.forEach { put(it.toDouble()) } })
    }

    fun gridFromJson(gj: JSONObject?): GridState {
        if (gj == null) return GridState()
        val def = GridState()
        val hgArr = gj.optJSONArray("hg")
        val vgArr = gj.optJSONArray("vg")
        return GridState(
            enabled = gj.optBoolean("en", def.enabled),
            snap = gj.optBoolean("sn", def.snap),
            artboardSnap = gj.optBoolean("abSn", def.artboardSnap),
            showGuides = gj.optBoolean("sg", def.showGuides),
            showPixelGrid = gj.optBoolean("spg", def.showPixelGrid),
            size = gj.optInt("sz", def.size).coerceIn(8, 400),
            opacity = gj.optInt("op", def.opacity).coerceIn(5, 100),
            color = gj.optInt("col", def.color),
            snapStrength = gj.optInt("str", def.snapStrength).coerceIn(0, 100),
            magneticField = gj.optInt("fld", def.magneticField).coerceIn(2, 60),
            rows = gj.optInt("rows", def.rows),
            cols = gj.optInt("cols", def.cols),
            hGuides = if (hgArr != null) List(hgArr.length()) { k -> hgArr.optDouble(k, 0.5).toFloat() } else def.hGuides,
            vGuides = if (vgArr != null) List(vgArr.length()) { k -> vgArr.optDouble(k, 0.5).toFloat() } else def.vGuides
        )
    }

    fun buildBackupJson(
        themeMode: ThemeManager.ThemeMode,
        appSettings: AppSettingsData,
        grid: GridState,
        toolsModifier: Map<ToolArea, List<ToolEntry>>
    ): JSONObject {
        return JSONObject().apply {
            put("format", FORMAT_ID)
            put("version", CURRENT_VERSION)
            put("exportedAt", System.currentTimeMillis())
            put("themeMode", themeMode.name)
            put("appSettings", appSettings.toJson())
            put("grid", gridToJson(grid))
            put("toolsModifier", ToolsModifierStore.encodeToJson(toolsModifier))
        }
    }

    fun exportFromApp(context: Context, activeGrid: GridState): String {
        val theme = ThemeManager.getThemeMode(context)
        val settings = AppSettingsStore.get(context)
        val tmMap = LinkedHashMap<ToolArea, List<ToolEntry>>(ToolArea.values().size)
        for (area in ToolArea.values()) {
            tmMap[area] = ToolsModifierStore.getTools(context, area)
        }
        return buildBackupJson(theme, settings, activeGrid, tmMap).toString(2)
    }

    fun parseAndValidateBackupJson(rawText: String): Result<SettingsBackupPayload> {
        if (rawText.isBlank()) {
            return Result.failure(IllegalArgumentException("Backup file is empty"))
        }
        return runCatching {
            val root = JSONObject(rawText)
            val format = root.optString("format")
            if (format != FORMAT_ID) {
                throw IllegalArgumentException("Unrecognized settings format")
            }
            val version = root.optInt("version", -1)
            if (version < 1 || version > 10) {
                throw IllegalArgumentException("Unsupported settings version: $version")
            }
            val themeStr = root.optString("themeMode", ThemeManager.ThemeMode.SYSTEM.name)
            val themeMode = runCatching { ThemeManager.ThemeMode.valueOf(themeStr) }
                .getOrDefault(ThemeManager.ThemeMode.SYSTEM)

            val appSettings = AppSettingsData.fromJson(root.optJSONObject("appSettings"))
            val grid = gridFromJson(root.optJSONObject("grid"))
            val tmObj = root.optJSONObject("toolsModifier")
                ?: throw IllegalArgumentException("Missing toolbar configuration in backup")
            val toolsMod = ToolsModifierStore.decodeFromJson(tmObj)

            SettingsBackupPayload(
                formatVersion = version,
                themeMode = themeMode,
                appSettings = appSettings,
                grid = grid,
                toolsModifier = toolsMod
            )
        }
    }
}
