package com.tzerone.tzphotoedit.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AssetsAndDrawablesTest {

    private fun resolveAppDir(): File {
        val candidates = listOf(File("."), File("app"))
        return candidates.firstOrNull { File(it, "src/main/assets/fonts/list").exists() }
            ?: error("Could not locate app module directory from ${File(".").absolutePath}")
    }

    @Test
    fun poppinsFontsAreCompletelyBundledAndListed() {
        val appDir = resolveAppDir()
        val listFile = File(appDir, "src/main/assets/fonts/list")
        val categories = listFile.readText().split(";").map { it.trim() }.filter { it.isNotEmpty() }
        assertTrue("Poppins must be listed in fonts/list", categories.contains("Poppins"))

        val poppinsDir = File(appDir, "src/main/assets/fonts/Poppins")
        assertTrue("Poppins asset folder must exist", poppinsDir.isDirectory)

        val bundled = poppinsDir.listFiles()?.map { it.name }?.sorted().orEmpty()
        assertTrue(
            "Bundled Poppins fonts must include Regular and Bold",
            bundled.containsAll(listOf("Poppins-Bold.ttf", "Poppins-Regular.ttf"))
        )

        val sourcePoppinsDir = File(appDir.parentFile ?: File(".."), "poppins")
        if (sourcePoppinsDir.isDirectory) {
            val expected = sourcePoppinsDir.listFiles()
                ?.filter { it.name.endsWith(".ttf", true) || it.name.endsWith(".otf", true) }
                ?.map { it.name }
                ?.sorted()
                .orEmpty()
            assertEquals(expected, bundled)
        }
    }

    @Test
    fun upgradedVectorIconsAreValidAndMaskFree() {
        val appDir = resolveAppDir()
        val drawablesDir = File(appDir, "src/main/res/drawable")
        val required = listOf(
            "ic_themes.xml",
            "ic_bezier.xml",
            "ic_effects.xml",
            "ic_stickers.xml",
            "ic_hdr_save.xml",
            "ic_image_size.xml",
            "ic_advance_image_size.xml",
            "ic_shining.xml",
            "ic_glow.xml",
            "ic_relight.xml",
            "ic_rim_light.xml",
            "ic_color_grading.xml",
            "ic_blend_mode.xml",
            "ic_grad_crop.xml",
            "ic_realistic_shadow.xml"
        )
        for (name in required) {
            val f = File(drawablesDir, name)
            assertTrue("$name must exist", f.isFile)
            val xml = f.readText()
            assertTrue("$name must be an Android vector drawable", xml.contains("<vector") && xml.contains("android:pathData="))
            assertTrue("$name must not rely on unsupported SVG masks", !xml.contains("<mask"))
        }

        val controllerFile = File(appDir, "src/main/java/com/tzerone/tzphotoedit/ui/BottomStripController.kt")
        val controllerSrc = controllerFile.readText()
        assertTrue(
            "image size must keep R.drawable.ic_image_size",
            controllerSrc.contains("\"bg_image_size\" -> addStripAction(R.drawable.ic_image_size, entry.label)")
        )
        assertTrue(
            "advance size must use R.drawable.ic_advance_image_size",
            controllerSrc.contains("\"bg_advance_size\" -> addStripAction(R.drawable.ic_advance_image_size, entry.label)")
        )
        for (toolId in listOf(
            "layer_shining",
            "layer_glow",
            "layer_relight",
            "layer_rim_light",
            "layer_color_grading",
            "layer_blend",
            "fx_color_grading",
            "grad_crop",
            "realistic_shadow"
        )) {
            assertTrue("BottomStripController must map $toolId", controllerSrc.contains("\"$toolId\""))
        }
        val bgTools = ToolsModifierStore.defaultToolsFor(ToolArea.BACKGROUND)
        assertEquals("image size", bgTools.first { it.id == "bg_image_size" }.label)
        assertEquals("advance size", bgTools.first { it.id == "bg_advance_size" }.label)
    }

    @Test
    fun fontDisplayName_formatsAndDisambiguatesExtensions() {
        assertEquals("Poppins Regular (TTF)", AssetRepository.buildFontDisplayName("Poppins-Regular.ttf", true))
        assertEquals("Poppins Regular (OTF)", AssetRepository.buildFontDisplayName("Poppins-Regular.otf", true))
        assertEquals("Poppins SemiBold", AssetRepository.buildFontDisplayName("Poppins-SemiBold.ttf", false))
        assertEquals("Poppins BlackItalic", AssetRepository.buildFontDisplayName("Poppins-BlackItalic.ttf", false))
    }

    @Test
    fun customTzTemplatesAndTextStylesAndGradientsAreBundled() {
        val appDir = resolveAppDir()

        val presetsDir = File(appDir, "src/main/assets/presets")
        val presetNames = presetsDir.listFiles()?.map { it.name }?.sorted().orEmpty()
        assertEquals(
            listOf("Bg_Template_1.tz", "Bg_Template_2.tz", "Default.tz", "Template_1.tz"),
            presetNames
        )

        val textStylesDir = File(appDir, "src/main/assets/textstyles")
        val textStyleNames = textStylesDir.listFiles()?.map { it.name }?.sorted().orEmpty()
        assertEquals(listOf("tz_style_1.json", "tz_style_2.json"), textStyleNames)

        val clashFont = File(appDir, "src/main/assets/fonts/Poster/Clash_Regular.otf.ttf")
        assertTrue("Clash_Regular.otf.ttf must be bundled under assets/fonts/Poster", clashFont.isFile)

        assertEquals(2, JsonPresetCodec.referenceDefaultStyles.size)
        assertEquals(20, AppDefaults.defaultGradients.size)
    }

    @Test
    fun banglaAndEnglishQuoteAssetsHaveCleanFilenamesAndCategories() {
        val appDir = resolveAppDir()

        val expectedBnByIndex = linkedMapOf(
            1 to "অনুপ্রেরণা",
            2 to "সাফল্য",
            3 to "জীবন",
            4 to "ইতিবাচকতা"
        )
        val bnDir = File(appDir, "src/main/assets/quotes/bn")
        assertTrue("quotes/bn asset folder must exist", bnDir.isDirectory)
        val bnFiles = bnDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedWith(compareBy<File>({ it.name.substringBefore('.').toIntOrNull() ?: Int.MAX_VALUE }, { it.name }))
            .orEmpty()
        assertTrue("quotes/bn must contain quote files", bnFiles.isNotEmpty())

        val seenBnIndices = linkedSetOf<Int>()
        for (f in bnFiles) {
            val idx = f.name.substringBefore('.').toIntOrNull()
                ?: error("Unexpected Bangla quote asset without numeric prefix: ${f.name}")
            val expectedCat = expectedBnByIndex[idx]
                ?: error("Unexpected Bangla quote asset index $idx: ${f.name}")
            val json = JSONObject(f.readText(Charsets.UTF_8))
            val jsonCat = json.optString("category")
            assertEquals(expectedCat, jsonCat)
            assertEquals(expectedCat, AssetRepository.resolveQuoteCategoryTitle(f.name, jsonCat))
            val repairedName = AssetRepository.repairUtf8Mojibake(f.name)
            val suffix = repairedName.substringAfter('.', "")
            val hasLossyFilename = suffix.isEmpty() ||
                suffix.contains('\uFFFD') ||
                suffix.contains('?') ||
                suffix.contains('_')
            if (!hasLossyFilename) {
                assertEquals("$idx.$expectedCat", repairedName)
            }
            val quotes = json.optJSONArray("quotes")
            assertTrue("${f.name} must contain quotes", quotes != null && quotes.length() > 0)
            seenBnIndices.add(idx)
        }
        assertEquals(expectedBnByIndex.keys, seenBnIndices)

        val enDir = File(appDir, "src/main/assets/quotes/en")
        val enFiles = enDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()
        assertEquals(
            listOf("1.inspiration", "2.motivation", "3.success", "4.life"),
            enFiles
        )
        for (fn in enFiles) {
            val json = JSONObject(File(enDir, fn).readText(Charsets.UTF_8))
            assertTrue("$fn must specify non-blank category", json.optString("category").isNotBlank())
            val quotes = json.optJSONArray("quotes")
            assertTrue("$fn must contain quotes", quotes != null && quotes.length() > 0)
        }
    }

    @Test
    fun resolveQuoteCategoryTitle_prefersJsonAndRepairsMojibake() {
        assertEquals("অনুপ্রেরণা", AssetRepository.resolveQuoteCategoryTitle("1.অনুপ্রেরণা", "অনুপ্রেরণা"))
        assertEquals("Inspiration", AssetRepository.resolveQuoteCategoryTitle("1.inspiration", "Inspiration"))

        val tripleMojibake = "1.\u00c3\u00a0\u00c2\u00a6\u00c2\u0085\u00c3\u00a0\u00c2\u00a6\u00c2\u00a8\u00c3\u00a0\u00c2\u00a7\u00c2\u0081\u00c3\u00a0\u00c2\u00a6\u00c2\u00aa\u00c3\u00a0\u00c2\u00a7\u00c2\u008d\u00c3\u00a0\u00c2\u00a6\u00c2\u00b0\u00c3\u00a0\u00c2\u00a7\u00c2\u0087\u00c3\u00a0\u00c2\u00a6\u00c2\u00b0\u00c3\u00a0\u00c2\u00a6\u00c2\u00a3\u00c3\u00a0\u00c2\u00a6\u00c2\u00be"
        assertEquals("অনুপ্রেরণা", AssetRepository.resolveQuoteCategoryTitle(tripleMojibake, null))
        assertEquals("অনুপ্রেরণা", AssetRepository.resolveQuoteCategoryTitle("broken_name", tripleMojibake.removePrefix("1.")))

        assertEquals("Café", AssetRepository.resolveQuoteCategoryTitle("1.Café", null))
        assertFalse(AssetRepository.repairUtf8Mojibake("অনুপ্রেরণা").contains('\u00c3'))
    }
}
