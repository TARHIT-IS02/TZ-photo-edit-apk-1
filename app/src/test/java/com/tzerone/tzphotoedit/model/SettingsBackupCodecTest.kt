package com.tzerone.tzphotoedit.model

import com.tzerone.tzphotoedit.ui.ThemeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupCodecTest {

    @Test
    fun buildAndParseBackupJson_roundTripsAllSettingsAndToolsModifierState() {
        val settings = AppSettingsData(
            rotationSnapEnabled = false,
            advancedGridTool = true,
            fpsMeterEnabled = true,
            autoHidePanelsWhileDrawing = true,
            cutoutHighContrastAnts = false,
            confirmBeforeDeleteLayer = true,
            defaultGridSize = 72,
            defaultGridOpacity = 64,
            defaultGridColor = 0xFF2F6BFF.toInt(),
            defaultSnapStrength = 85,
            defaultMagneticField = 20
        )
        val grid = GridState(
            enabled = true,
            snap = true,
            showGuides = false,
            showPixelGrid = true,
            size = 64,
            opacity = 90,
            color = 0xFFFFAA00.toInt(),
            snapStrength = 80,
            magneticField = 18,
            rows = 4,
            cols = 4,
            hGuides = listOf(0.2f, 0.8f),
            vGuides = listOf(0.5f)
        )
        val customEffects = ToolsModifierStore.moveToolItem(
            ToolArea.EFFECTS,
            ToolsModifierStore.defaultToolsFor(ToolArea.EFFECTS),
            6,
            0
        ).let { ToolsModifierStore.setToolVisible(it, "fx_noise", false) }

        val tmMap = linkedMapOf<ToolArea, List<ToolEntry>>()
        for (area in ToolArea.values()) {
            tmMap[area] = if (area == ToolArea.EFFECTS) customEffects else ToolsModifierStore.defaultToolsFor(area)
        }

        val jsonText = SettingsBackupCodec.buildBackupJson(
            themeMode = ThemeManager.ThemeMode.DARK,
            appSettings = settings,
            grid = grid,
            toolsModifier = tmMap
        ).toString(2)

        val parsedResult = SettingsBackupCodec.parseAndValidateBackupJson(jsonText)
        assertTrue(parsedResult.isSuccess)
        val payload = parsedResult.getOrThrow()

        assertEquals(SettingsBackupCodec.CURRENT_VERSION, payload.formatVersion)
        assertEquals(ThemeManager.ThemeMode.DARK, payload.themeMode)
        assertEquals(settings, payload.appSettings)
        assertEquals(grid, payload.grid)

        val restoredFx = payload.toolsModifier.getValue(ToolArea.EFFECTS)
        assertEquals(customEffects.map { it.id }, restoredFx.map { it.id })
        assertEquals(customEffects.map { it.visible }, restoredFx.map { it.visible })

        // Text tools preserve order and unlocked visibility after round-trip
        val restoredText = payload.toolsModifier.getValue(ToolArea.TEXT_SELECTED)
        assertEquals("text_styles", restoredText[0].id)
        assertFalse(restoredText[0].locked)
        assertTrue(restoredText[0].visible)
        assertEquals("text_edit", restoredText[1].id)
        assertFalse(restoredText[1].locked)
        assertTrue(restoredText[1].visible)
        assertEquals("delete", restoredText[2].id)
        assertEquals("copy", restoredText[3].id)
        assertEquals("text_font", restoredText[4].id)
        assertEquals("to_front", restoredText[5].id)
        assertEquals("to_back", restoredText[6].id)
        assertEquals("layer_up", restoredText[7].id)
        assertEquals("layer_down", restoredText[8].id)
        assertEquals("position", restoredText[9].id)
    }

    @Test
    fun parseAndValidateBackupJson_rejectsEmptyMalformedAndUnknownFormatInputs() {
        assertTrue(SettingsBackupCodec.parseAndValidateBackupJson("").isFailure)
        assertTrue(SettingsBackupCodec.parseAndValidateBackupJson("   \n ").isFailure)
        assertTrue(SettingsBackupCodec.parseAndValidateBackupJson("{not valid json").isFailure)

        val wrongFormat = """{"format":"other_app","version":1,"toolsModifier":{}}"""
        assertTrue(SettingsBackupCodec.parseAndValidateBackupJson(wrongFormat).isFailure)

        val wrongVersion = """{"format":"tz_photo_edit_settings","version":99,"toolsModifier":{}}"""
        assertTrue(SettingsBackupCodec.parseAndValidateBackupJson(wrongVersion).isFailure)

        val missingTools = """{"format":"tz_photo_edit_settings","version":1}"""
        val missingRes = SettingsBackupCodec.parseAndValidateBackupJson(missingTools)
        assertFalse(missingRes.isSuccess)
    }

    @Test
    fun appSettingsDefaults_enableDragToSelectAndMarkToSelectByDefault() {
        val defaults = AppSettingsData()
        assertTrue(defaults.dragToSelectEnabled)
        assertTrue(defaults.markToSelectEnabled)
        assertTrue(defaults.rotationSnapEnabled)
    }
}
