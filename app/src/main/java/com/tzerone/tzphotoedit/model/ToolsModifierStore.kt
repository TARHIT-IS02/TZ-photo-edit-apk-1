package com.tzerone.tzphotoedit.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class ToolArea(val key: String, val displayTitle: String) {
    TEXT_EMPTY("text_empty", "Text (No Layer)"),
    TEXT_SELECTED("text_selected", "Text (Selected)"),
    IMAGE_EMPTY("image_empty", "Image (No Layer)"),
    IMAGE_SELECTED("image_selected", "Image (Selected)"),
    SHAPES_EMPTY("shapes_empty", "Shapes (No Layer)"),
    SHAPES_SELECTED("shapes_selected", "Shapes / Vector (Selected)"),
    BACKGROUND("background", "Background"),
    EFFECTS("effects", "Effects"),
    FOOTER("footer", "Bottom Navigation"),
    MAIN_TOOLS("main_tools", "Main Tools")
}

data class ToolEntry(
    val id: String,
    val label: String,
    val visible: Boolean = true,
    val locked: Boolean = false
)

object ToolsModifierStore {

    private const val PREFS_NAME = "tz_tools_modifier_prefs"
    private const val KEY_JSON = "tools_modifier_v1"
    private const val KEY_PART_A_SCHEMA_REV = "part_a_schema_rev"
    private const val CURRENT_PART_A_SCHEMA_REV = 20
    private const val FORMAT_VERSION = 1

    val LOCKED_TEXT_SELECTED_IDS: List<String> = emptyList()

    @Volatile
    var revision: Int = 1
        private set

    @Volatile
    private var initialized: Boolean = false

    private val areaCache = LinkedHashMap<ToolArea, List<ToolEntry>>(ToolArea.values().size)

    fun defaultToolsFor(area: ToolArea): List<ToolEntry> = when (area) {
        ToolArea.TEXT_EMPTY -> listOf(
            ToolEntry("text_add", "+ text"),
            ToolEntry("text_quotes", "quotes")
        )
        ToolArea.TEXT_SELECTED -> listOf(
            // Core quick actions
            ToolEntry("text_styles", "styles"),
            ToolEntry("text_edit", "edit"),
            ToolEntry("delete", "delete"),
            ToolEntry("copy", "copy"),
            ToolEntry("text_font", "font"),
            // Layering
            ToolEntry("to_front", "to front"),
            ToolEntry("to_back", "to back"),
            ToolEntry("layer_up", "layer up"),
            ToolEntry("layer_down", "layer down"),
            // Position
            ToolEntry("position", "position"),
            ToolEntry("rel_position", "relative position"),
            ToolEntry("fit_size", "fit size"),
            ToolEntry("rotate", "rotate"),
            // Size & typography formatting
            ToolEntry("text_size", "size"),
            ToolEntry("text_align", "align"),
            ToolEntry("text_style", "style"),
            ToolEntry("text_case", "case"),
            ToolEntry("text_spacing", "spacing"),
            ToolEntry("text_padding", "padding"),
            ToolEntry("text_curve", "curve"),
            ToolEntry("text_bg", "background"),
            ToolEntry("text_texture", "texture"),
            // Color & opacity
            ToolEntry("text_color", "color"),
            ToolEntry("eyedropper", "eyedropper"),
            ToolEntry("color_palette", "color palette"),
            ToolEntry("grad_crop", "Grad Crop"),
            ToolEntry("opacity", "opacity"),
            // Effects & lighting
            ToolEntry("text_stroke", "stroke"),
            ToolEntry("text_shadow", "shadow"),
            ToolEntry("realistic_shadow", "Realistic Shadow"),
            ToolEntry("text_inner_shadow", "inner shadow"),
            ToolEntry("text_emboss", "emboss"),
            ToolEntry("text_reflection", "reflection"),
            ToolEntry("layer_shining", "shining"),
            ToolEntry("layer_glow", "glow"),
            ToolEntry("layer_relight", "relight"),
            ToolEntry("layer_blend", "blend"),
            // Mask, 3D & vector/convert
            ToolEntry("layer_mask", "mask"),
            ToolEntry("layer_perspective", "perspective"),
            ToolEntry("3d_rotate", "3d rotate"),
            ToolEntry("text_3d", "3d text"),
            ToolEntry("text_3d_shadow", "3d shadow"),
            ToolEntry("shape_boolean", "pathfinder"),
            ToolEntry("shape_builder", "shape builder"),
            ToolEntry("text_to_shape", "to shape"),
            ToolEntry("to_image", "to image")
        )
        ToolArea.IMAGE_EMPTY -> listOf(
            ToolEntry("img_import", "import"),
            ToolEntry("img_stickers", "stickers"),
            ToolEntry("draw", "paint")
        )
        ToolArea.IMAGE_SELECTED -> listOf(
            // Core quick actions
            ToolEntry("img_reselect", "reselect"),
            ToolEntry("delete", "delete"),
            ToolEntry("copy", "copy"),
            ToolEntry("img_crop", "crop"),
            // Layering
            ToolEntry("to_front", "to front"),
            ToolEntry("to_back", "to back"),
            ToolEntry("layer_up", "layer up"),
            ToolEntry("layer_down", "layer down"),
            // Position & size
            ToolEntry("position", "position"),
            ToolEntry("rel_position", "relative position"),
            ToolEntry("rel_size", "relative size"),
            ToolEntry("fit_size", "fit size"),
            ToolEntry("rotate", "rotate"),
            ToolEntry("layer_padding", "padding"),
            ToolEntry("layer_radius", "radius"),
            // Color & filters
            ToolEntry("shape_color", "color"),
            ToolEntry("img_eyedropper_pos", "eyedropper"),
            ToolEntry("color_palette", "color palette"),
            ToolEntry("img_filters", "filters"),
            ToolEntry("layer_color_grading", "color grade"),
            ToolEntry("opacity", "opacity"),
            ToolEntry("img_blur", "blur"),
            ToolEntry("grad_crop", "Grad Crop"),
            // Cutout & retouch
            ToolEntry("img_auto_bg", "auto bg remover"),
            ToolEntry("img_cutout", "cutout"),
            ToolEntry("img_eraser", "eraser"),
            ToolEntry("img_remove_color", "erase color"),
            ToolEntry("img_retouch", "retouch"),
            ToolEntry("img_retouch_opacity", "retouch opacity"),
            ToolEntry("img_warp", "warp"),
            ToolEntry("layer_mask", "mask"),
            // Border, shadow, lighting & 3D
            ToolEntry("shape_stroke", "stroke"),
            ToolEntry("shape_shadow", "shadow"),
            ToolEntry("realistic_shadow", "Realistic Shadow"),
            ToolEntry("shape_inner_shadow", "inner shadow"),
            ToolEntry("img_emboss", "emboss"),
            ToolEntry("img_reflection", "reflection"),
            ToolEntry("layer_shining", "shining"),
            ToolEntry("layer_glow", "glow"),
            ToolEntry("layer_relight", "relight"),
            ToolEntry("layer_rim_light", "rim light"),
            ToolEntry("layer_blend", "blend"),
            ToolEntry("layer_perspective", "perspective"),
            ToolEntry("3d_rotate", "3d rotate"),
            ToolEntry("img_3d", "3d image"),
            ToolEntry("img_3d_shadow", "3d shadow")
        )
        ToolArea.SHAPES_EMPTY -> listOf(
            ToolEntry("shape_styles", "styles"),
            ToolEntry("img_shapes", "shapes"),
            ToolEntry("shape_shaper", "shaper"),
                ToolEntry("shape_input_svg", "input svg"),
            ToolEntry("shape_import_files", "import files"),
            ToolEntry("shape_paste_svg", "paste svg"),
            ToolEntry("img_bezier", "bezier"),
            ToolEntry("img_arrow", "arrow")
        )
        ToolArea.SHAPES_SELECTED -> listOf(
            // Core quick actions
            ToolEntry("shape_styles", "styles"),
            ToolEntry("pick_shape", "edit"),
            ToolEntry("shape_edit_points", "edit points"),
            ToolEntry("delete", "delete"),
            ToolEntry("copy", "copy"),
            // Layering
            ToolEntry("to_front", "to front"),
            ToolEntry("to_back", "to back"),
            ToolEntry("layer_up", "layer up"),
            ToolEntry("layer_down", "layer down"),
            // Position & size
            ToolEntry("position", "position"),
            ToolEntry("rel_position", "relative position"),
            ToolEntry("rel_size", "relative size"),
            ToolEntry("fit_size", "fit size"),
            ToolEntry("rotate", "rotate"),
            ToolEntry("layer_padding", "padding"),
            ToolEntry("layer_radius", "radius"),
            // Color, fill & vector ops
            ToolEntry("shape_color", "color"),
            ToolEntry("shape_eyedropper", "eyedropper"),
            ToolEntry("color_palette", "color palette"),
            ToolEntry("shape_texture", "texture"),
            ToolEntry("shape_stroke", "stroke"),
            ToolEntry("grad_crop", "Grad Crop"),
            ToolEntry("opacity", "opacity"),
            ToolEntry("shape_boolean", "pathfinder"),
            ToolEntry("shape_builder", "shape builder"),
            ToolEntry("shape_shaper", "shaper"),
                // Effects, lighting, mask, 3D & convert
            ToolEntry("img_blur", "blur"),
            ToolEntry("shape_shadow", "shadow"),
            ToolEntry("realistic_shadow", "Realistic Shadow"),
            ToolEntry("shape_inner_shadow", "inner shadow"),
            ToolEntry("img_emboss", "emboss"),
            ToolEntry("img_reflection", "reflection"),
            ToolEntry("layer_shining", "shining"),
            ToolEntry("layer_glow", "glow"),
            ToolEntry("layer_relight", "relight"),
            ToolEntry("layer_rim_light", "rim light"),
            ToolEntry("layer_blend", "blend"),
            ToolEntry("layer_mask", "mask"),
            ToolEntry("layer_perspective", "perspective"),
            ToolEntry("3d_rotate", "3d rotate"),
            ToolEntry("img_3d", "3d shape"),
            ToolEntry("img_3d_shadow", "3d shadow"),
            ToolEntry("to_image", "to image")
        )
        ToolArea.BACKGROUND -> listOf(
            // Core canvas actions
            ToolEntry("bg_color", "color"),
            ToolEntry("bg_eyedropper", "eyedropper"),
            ToolEntry("bg_transparent", "transparent"),
            ToolEntry("bg_gallery", "from gallery"),
            ToolEntry("bg_image_size", "image size"),
            // Canvas adjustments
            ToolEntry("bg_advance_size", "advance size"),
            ToolEntry("bg_crop", "crop"),
            ToolEntry("bg_presets", "preset bg"),
            ToolEntry("bg_blur", "bg blur"),
            ToolEntry("bg_rotate", "rotate bg"),
            ToolEntry("bg_radius", "radius"),
            // Artboard controls
            ToolEntry("bg_add_artboard", "add artboard"),
            ToolEntry("bg_select_artboard", "select artboard"),
            ToolEntry("bg_layout", "layout"),
            ToolEntry("bg_artboard_crop", "crop artboard"),
            ToolEntry("bg_delete_artboard", "Delete Artboard")
        )
        ToolArea.EFFECTS -> listOf(
            ToolEntry("fx_vignette", "vignette"),
            ToolEntry("fx_noise", "noise"),
            ToolEntry("fx_stripes", "stripes"),
            ToolEntry("fx_brightness", "brightness"),
            ToolEntry("fx_contrast", "contrast"),
            ToolEntry("fx_hue", "hue"),
            ToolEntry("fx_saturation", "saturation"),
            ToolEntry("fx_color_grading", "color grade")
        )
        ToolArea.FOOTER -> listOf(
            ToolEntry("footer_themes", "templates", visible = true),
            ToolEntry("footer_text", "text", visible = true),
            ToolEntry("footer_image", "image", visible = true),
            ToolEntry("footer_shapes", "shapes", visible = true),
            ToolEntry("footer_bg", "bg", visible = true),
            ToolEntry("footer_effects", "effects", visible = true)
        )
        ToolArea.MAIN_TOOLS -> listOf(
            ToolEntry("main_undo", "undo", visible = true),
            ToolEntry("main_redo", "redo", visible = true),
            ToolEntry("main_grid", "grid", visible = true),
            ToolEntry("main_hand_tool", "hand tool", visible = true),
            ToolEntry("main_layers", "layers", visible = true),
            ToolEntry("main_zoom_pill", "zoom pill", visible = true)
        )
    }

    /**
     * Reconciles a persisted/incoming list against the canonical default list:
     * - Drops removed/unknown IDs safely
     * - Auto-discovers newly introduced default tools cleanly
     * - Enforces locked invariants (styles at 0, edit at 1, always visible)
     */
    fun reconcileAreaTools(area: ToolArea, incoming: List<ToolEntry>?): List<ToolEntry> {
        val defaults = defaultToolsFor(area)
        if (incoming.isNullOrEmpty()) return defaults

        val defMap = defaults.associateBy { it.id }
        val seen = HashSet<String>(defaults.size)
        val result = ArrayList<ToolEntry>(defaults.size)

        if (area == ToolArea.TEXT_SELECTED) {
            for (lockedId in LOCKED_TEXT_SELECTED_IDS) {
                defMap[lockedId]?.let { spec ->
                    result.add(spec.copy(visible = true, locked = true))
                    seen.add(lockedId)
                }
            }
        }

        for (item in incoming) {
            val spec = defMap[item.id] ?: continue
            if (!seen.add(item.id)) continue
            result.add(
                spec.copy(
                    visible = if (spec.locked) true else item.visible,
                    locked = spec.locked
                )
            )
        }

        // Auto-discover any default tools missing from saved config
        for (spec in defaults) {
            if (seen.add(spec.id)) {
                val anchorIdx = when (spec.id) {
                    "layer_up" -> {
                        val backIdx = result.indexOfFirst { it.id == "to_back" }
                        if (backIdx >= 0) backIdx else result.indexOfFirst { it.id == "to_front" }
                    }
                    "layer_down" -> {
                        val upIdx = result.indexOfFirst { it.id == "layer_up" }
                        if (upIdx >= 0) upIdx else result.indexOfFirst { it.id == "to_back" }
                    }
                    "fit_size" -> {
                        val relSizeIdx = result.indexOfFirst { it.id == "rel_size" }
                        if (relSizeIdx >= 0) relSizeIdx else result.indexOfFirst { it.id == "rel_position" }
                    }
                    "shape_edit_points" -> {
                        result.indexOfFirst { it.id == "pick_shape" }
                    }
                    "shape_eyedropper" -> {
                        result.indexOfFirst { it.id == "shape_color" }
                    }
                    "img_auto_bg" -> {
                        val cutoutIdx = result.indexOfFirst { it.id == "img_cutout" }
                        if (cutoutIdx > 0) cutoutIdx - 1 else result.indexOfFirst { it.id == "img_filters" }
                    }
                    "layer_shining" -> {
                        val textRefl = result.indexOfFirst { it.id == "text_reflection" }
                        if (textRefl >= 0) textRefl else result.indexOfFirst { it.id == "img_reflection" }
                    }
                    "layer_glow" -> result.indexOfFirst { it.id == "layer_shining" }
                    "layer_relight" -> result.indexOfFirst { it.id == "layer_glow" }
                    "layer_rim_light" -> result.indexOfFirst { it.id == "layer_relight" }
                    "layer_color_grading" -> result.indexOfFirst { it.id == "layer_rim_light" }
                    "layer_blend" -> {
                        val cgIdx = result.indexOfFirst { it.id == "layer_color_grading" }
                        if (cgIdx >= 0) cgIdx else {
                            val rimIdx = result.indexOfFirst { it.id == "layer_rim_light" }
                            if (rimIdx >= 0) rimIdx else result.indexOfFirst { it.id == "layer_relight" }
                        }
                    }
                    "bg_artboard_crop" -> result.indexOfFirst { it.id == "bg_layout" }
                    "layer_padding" -> {
                        val fitIdx = result.indexOfFirst { it.id == "fit_size" }
                        if (fitIdx >= 0) fitIdx else result.indexOfFirst { it.id == "rel_size" }
                    }
                    "fx_color_grading" -> result.indexOfFirst { it.id == "fx_saturation" }
                    "color_palette" -> when (area) {
                        ToolArea.TEXT_SELECTED -> {
                            val idx = result.indexOfFirst { it.id == "eyedropper" }
                            if (idx >= 0) idx else result.indexOfFirst { it.id == "text_color" }
                        }
                        ToolArea.IMAGE_SELECTED -> {
                            val idx = result.indexOfFirst { it.id == "img_eyedropper_pos" }
                            if (idx >= 0) idx else result.indexOfFirst { it.id == "shape_color" }
                        }
                        ToolArea.SHAPES_SELECTED -> {
                            val idx = result.indexOfFirst { it.id == "shape_eyedropper" }
                            if (idx >= 0) idx else result.indexOfFirst { it.id == "shape_color" }
                        }
                        else -> -1
                    }
                    "grad_crop" -> result.indexOfFirst { it.id == "color_palette" }
                    "realistic_shadow" -> when (area) {
                        ToolArea.TEXT_SELECTED -> result.indexOfFirst { it.id == "text_shadow" }
                        ToolArea.IMAGE_SELECTED, ToolArea.SHAPES_SELECTED -> result.indexOfFirst { it.id == "shape_shadow" }
                        else -> -1
                    }
                    else -> -1
                }
                if (anchorIdx >= 0) {
                    result.add(anchorIdx + 1, spec)
                } else {
                    result.add(spec)
                }
            }
        }
        return result
    }

    fun moveToolItem(area: ToolArea, list: List<ToolEntry>, fromPos: Int, toPos: Int): List<ToolEntry> {
        if (fromPos !in list.indices || toPos !in list.indices || fromPos == toPos) return list
        if (list[fromPos].locked || list[toPos].locked) return list
        val minUnlockedIndex = if (area == ToolArea.TEXT_SELECTED) LOCKED_TEXT_SELECTED_IDS.size else 0
        if (fromPos < minUnlockedIndex || toPos < minUnlockedIndex) return list

        val mutable = list.toMutableList()
        val item = mutable.removeAt(fromPos)
        mutable.add(toPos, item)
        return mutable
    }

    fun setToolVisible(list: List<ToolEntry>, toolId: String, visible: Boolean): List<ToolEntry> {
        return list.map { entry ->
            if (entry.id == toolId && !entry.locked) entry.copy(visible = visible) else entry
        }
    }

    fun encodeToJson(map: Map<ToolArea, List<ToolEntry>>): JSONObject {
        val root = JSONObject()
        root.put("version", FORMAT_VERSION)
        val areasObj = JSONObject()
        for (area in ToolArea.values()) {
            val list = reconcileAreaTools(area, map[area])
            val arr = JSONArray()
            for (entry in list) {
                arr.put(JSONObject().apply {
                    put("id", entry.id)
                    put("visible", entry.visible)
                })
            }
            areasObj.put(area.key, arr)
        }
        root.put("areas", areasObj)
        return root
    }

    fun decodeFromJson(root: JSONObject?): Map<ToolArea, List<ToolEntry>> {
        val out = LinkedHashMap<ToolArea, List<ToolEntry>>(ToolArea.values().size)
        val areasObj = root?.optJSONObject("areas")
        for (area in ToolArea.values()) {
            val arr = areasObj?.optJSONArray(area.key)
            val parsed = if (arr != null) {
                val tmp = ArrayList<ToolEntry>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isNotBlank()) {
                        tmp.add(ToolEntry(id = id, label = id, visible = obj.optBoolean("visible", true)))
                    }
                }
                tmp
            } else null
            out[area] = reconcileAreaTools(area, parsed)
        }
        return out
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (initialized) return
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedSchemaRev = runCatching { prefs.getInt(KEY_PART_A_SCHEMA_REV, 0) }.getOrDefault(0)
        val raw = runCatching { prefs.getString(KEY_JSON, null) }.getOrNull()
        val parsed = if (!raw.isNullOrBlank()) {
            runCatching { decodeFromJson(JSONObject(raw)) }.getOrNull()
        } else null
        areaCache.clear()
        for (area in ToolArea.values()) {
            areaCache[area] = reconcileAreaTools(area, parsed?.get(area))
        }
        if (savedSchemaRev < 20) {
            val lineupAreas = listOf(
                ToolArea.TEXT_SELECTED,
                ToolArea.IMAGE_SELECTED,
                ToolArea.SHAPES_SELECTED,
                ToolArea.BACKGROUND
            )
            for (area in lineupAreas) {
                val visMap = parsed?.get(area)?.associate { it.id to it.visible }.orEmpty()
                areaCache[area] = defaultToolsFor(area).map { spec ->
                    val vis = if (spec.locked) true else (visMap[spec.id] ?: spec.visible)
                    spec.copy(visible = vis)
                }
            }
        }
        if (savedSchemaRev < CURRENT_PART_A_SCHEMA_REV) {
            runCatching {
                prefs.edit().putInt(KEY_PART_A_SCHEMA_REV, CURRENT_PART_A_SCHEMA_REV).apply()
                if (!raw.isNullOrBlank()) {
                    prefs.edit()
                        .putString(KEY_JSON, encodeToJson(areaCache).toString())
                        .putInt(KEY_PART_A_SCHEMA_REV, CURRENT_PART_A_SCHEMA_REV)
                        .apply()
                }
            }
        }
        initialized = true
    }

    @Synchronized
    fun getTools(context: Context, area: ToolArea): List<ToolEntry> {
        ensureLoaded(context)
        return areaCache[area] ?: defaultToolsFor(area)
    }

    @Synchronized
    fun getVisibleTools(context: Context, area: ToolArea): List<ToolEntry> {
        return getTools(context, area).filter { it.visible || it.locked }
    }

    @Synchronized
    fun setAreaTools(context: Context, area: ToolArea, tools: List<ToolEntry>) {
        ensureLoaded(context)
        areaCache[area] = reconcileAreaTools(area, tools)
        persistLocked(context)
    }

    @Synchronized
    fun moveTool(context: Context, area: ToolArea, fromPos: Int, toPos: Int): List<ToolEntry> {
        ensureLoaded(context)
        val cur = areaCache[area] ?: defaultToolsFor(area)
        val updated = moveToolItem(area, cur, fromPos, toPos)
        if (updated !== cur) {
            areaCache[area] = updated
            persistLocked(context)
        }
        return updated
    }

    @Synchronized
    fun setToolVisibility(context: Context, area: ToolArea, toolId: String, visible: Boolean): List<ToolEntry> {
        ensureLoaded(context)
        val cur = areaCache[area] ?: defaultToolsFor(area)
        val updated = setToolVisible(cur, toolId, visible)
        areaCache[area] = updated
        persistLocked(context)
        return updated
    }

    @Synchronized
    fun resetArea(context: Context, area: ToolArea): List<ToolEntry> {
        ensureLoaded(context)
        val defaults = defaultToolsFor(area)
        areaCache[area] = defaults
        persistLocked(context)
        return defaults
    }

    @Synchronized
    fun resetAll(context: Context) {
        areaCache.clear()
        for (area in ToolArea.values()) {
            areaCache[area] = defaultToolsFor(area)
        }
        initialized = true
        persistLocked(context)
    }

    @Synchronized
    fun exportJson(context: Context): JSONObject {
        ensureLoaded(context)
        return encodeToJson(areaCache)
    }

    @Synchronized
    fun importJson(context: Context, json: JSONObject) {
        val decoded = decodeFromJson(json)
        areaCache.clear()
        for (area in ToolArea.values()) {
            areaCache[area] = decoded[area] ?: defaultToolsFor(area)
        }
        initialized = true
        persistLocked(context)
    }

    private fun persistLocked(context: Context) {
        revision++
        val jsonStr = runCatching { encodeToJson(areaCache).toString() }.getOrNull() ?: return
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_JSON, jsonStr)
                .putInt(KEY_PART_A_SCHEMA_REV, CURRENT_PART_A_SCHEMA_REV)
                .apply()
        }
    }
}
