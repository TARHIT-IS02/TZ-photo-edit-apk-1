package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

data class BackgroundState(
    val type: BackgroundType = BackgroundType.GRADIENT,
    val color: Int = Color.parseColor("#95A5A6"),
    val gradient: GradientFill = GradientFill(
        type = GradientDirection.RADIAL,
        stops = listOf(
            GradientStop(0f, Color.parseColor("#B8C6DB")),
            GradientStop(1f, Color.parseColor("#6B7B8C"))
        )
    ),
    val imageUri: String? = null,
    val imageRotation: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    val circular: Boolean = false,
    val cornerRadii: List<Float> = listOf(0f, 0f, 0f, 0f),
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val blur: BlurConfig = BlurConfig(),
    val cropOriginalUri: String? = null,
    val cropLeft: Float = 0f,
    val cropTop: Float = 0f,
    val cropRight: Float = 1f,
    val cropBottom: Float = 1f,
    val cropStraightenAngle: Float = 0f,
    val cropFlipH: Boolean = false,
    val cropFlipV: Boolean = false,
    val cropImageRotation: Int = 0
)

data class SavedBackgroundPreset(
    val id: String,
    val name: String,
    val type: BackgroundType,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val imageUri: String? = null,
    val isCustom: Boolean = false
)

data class EffectsState(
    val vignetteEnabled: Boolean = true,
    val vignetteColor: Int = Color.BLACK,
    val vignetteAlpha: Int = 110,
    val noiseEnabled: Boolean = false,
    val noiseAlpha: Int = 50,
    val noiseScale: Int = 7,
    val stripesEnabled: Boolean = false,
    val stripesAlpha: Int = 90,
    val stripesRepeat: Int = 10,
    val brightness: Int = 0,
    val contrast: Int = 0,
    val hue: Int = 0,
    val saturation: Int = 0,
    val colorGrading: ColorGradingConfig = ColorGradingConfig()
)

data class GridState(
    val enabled: Boolean = false,
    val snap: Boolean = true,
    val artboardSnap: Boolean = true,
    val showGuides: Boolean = true,
    val showPixelGrid: Boolean = false,
    val size: Int = 50,
    val opacity: Int = 85,
    val color: Int = Color.parseColor("#FFFFFF"),
    val snapStrength: Int = 70,
    val magneticField: Int = 14,
    val rows: Int = 3,
    val cols: Int = 3,
    val hGuides: List<Float> = listOf(0.25f, 0.5f, 0.75f),
    val vGuides: List<Float> = listOf(0.25f, 0.5f, 0.75f)
)

data class ArtboardState(
    val id: String = "ab_main",
    val name: String = "Artboard 1",
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Int = 1280,
    val height: Int = 1280,
    val background: BackgroundState = BackgroundState()
)

data class ProjectState(
    val id: String,
    val name: String = "Untitled Design",
    val width: Int = 1280,
    val height: Int = 1280,
    val dpi: Float = 72f,
    val background: BackgroundState = BackgroundState(),
    val effects: EffectsState = EffectsState(),
    val grid: GridState = GridState(),
    val layers: List<CanvasLayer> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    val advanceSize: AdvanceSizeSettings? = null,
    val artboards: List<ArtboardState> = emptyList(),
    val activeArtboardId: String = "ab_main",
    val layerGroups: List<LayerGroup> = emptyList(),
    val colorMode: String = "RGB"
) {
    fun groupMap(): Map<String, LayerGroup> = layerGroups.associateBy { it.id }

    fun isGroupEffectivelyHidden(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): Boolean {
        var curId = groupId
        val visited = HashSet<String>()
        while (curId != null && visited.add(curId)) {
            val g = gMap[curId] ?: break
            if (g.hidden) return true
            curId = g.parentGroupId
        }
        return false
    }

    fun isGroupEffectivelyLocked(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): Boolean {
        var curId = groupId
        val visited = HashSet<String>()
        while (curId != null && visited.add(curId)) {
            val g = gMap[curId] ?: break
            if (g.locked) return true
            curId = g.parentGroupId
        }
        return false
    }

    fun isLayerEffectivelyHidden(layer: CanvasLayer, gMap: Map<String, LayerGroup> = groupMap()): Boolean =
        layer.hidden || isGroupEffectivelyHidden(layer.groupId, gMap)

    fun isLayerEffectivelyLocked(layer: CanvasLayer, gMap: Map<String, LayerGroup> = groupMap()): Boolean =
        layer.locked || isGroupEffectivelyLocked(layer.groupId, gMap)

    fun topAncestorGroupId(groupId: String?, gMap: Map<String, LayerGroup> = groupMap()): String? {
        var curId = groupId ?: return null
        val visited = HashSet<String>()
        var top: String = curId
        while (visited.add(curId)) {
            val g = gMap[curId] ?: break
            top = g.id
            curId = g.parentGroupId ?: break
        }
        return top
    }

    fun descendantGroupIds(rootGroupId: String): Set<String> {
        val result = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(rootGroupId)
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (!result.add(id)) continue
            for (g in layerGroups) {
                if (g.parentGroupId == id && g.id !in result) {
                    queue.add(g.id)
                }
            }
        }
        return result
    }

    fun collectLayerIdsInGroup(groupId: String): Set<String> {
        val gIds = descendantGroupIds(groupId)
        return layers.filter { it.groupId != null && it.groupId in gIds }.mapTo(LinkedHashSet()) { it.id }
    }
    fun effectiveArtboards(): List<ArtboardState> {
        if (artboards.isNotEmpty()) return artboards
        return listOf(
            ArtboardState(
                id = activeArtboardId.ifBlank { "ab_main" },
                name = "Artboard 1",
                x = 0f,
                y = 0f,
                width = width,
                height = height,
                background = background
            )
        )
    }

    fun activeArtboard(): ArtboardState {
        val list = effectiveArtboards()
        return list.firstOrNull { it.id == activeArtboardId } ?: list.first()
    }

    fun withActiveArtboardUpdated(transform: (ArtboardState) -> ArtboardState): ProjectState {
        val currentList = effectiveArtboards()
        val curActive = currentList.firstOrNull { it.id == activeArtboardId } ?: currentList.first()
        val updatedActive = transform(curActive)
        val nextList = currentList.map { if (it.id == curActive.id) updatedActive else it }
        return copy(
            width = updatedActive.width,
            height = updatedActive.height,
            background = updatedActive.background,
            artboards = nextList,
            activeArtboardId = updatedActive.id
        )
    }

    fun selectingArtboard(artboardId: String): ProjectState {
        val currentList = effectiveArtboards()
        val target = currentList.firstOrNull { it.id == artboardId } ?: return this
        return copy(
            width = target.width,
            height = target.height,
            background = target.background,
            artboards = currentList,
            activeArtboardId = target.id
        )
    }

    fun addingArtboard(
        width: Int,
        height: Int,
        name: String? = null,
        bg: BackgroundState = activeArtboard().background.copy(imageUri = null)
    ): ProjectState {
        val existing = effectiveArtboards()
        val safeW = width.coerceIn(64, 8192)
        val safeH = height.coerceIn(64, 8192)
        val (nx, ny) = com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
            .computeNextArtboardOrigin(existing, safeW, safeH)
        val nextIdx = existing.size + 1
        val id = "ab_${System.currentTimeMillis()}_$nextIdx"
        val resolvedName = name?.takeIf { it.isNotBlank() } ?: "Artboard $nextIdx"
        val created = ArtboardState(
            id = id,
            name = resolvedName,
            x = nx,
            y = ny,
            width = safeW,
            height = safeH,
            background = bg
        )
        return copy(
            width = created.width,
            height = created.height,
            background = created.background,
            artboards = existing + created,
            activeArtboardId = created.id
        )
    }

    fun movingArtboard(
        artboardId: String,
        newX: Float,
        newY: Float,
        moveContainedLayers: Boolean = true,
        precomputedContainedIds: Set<String>? = null
    ): ProjectState {
        val currentList = effectiveArtboards()
        val target = currentList.firstOrNull { it.id == artboardId } ?: return this
        val dx = newX - target.x
        val dy = newY - target.y
        if (dx == 0f && dy == 0f) return this
        val containedIds = if (moveContainedLayers) {
            precomputedContainedIds ?: com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
                .findContainedLayerIds(target, layers)
        } else emptySet()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(x = newX, y = newY) else it
        }
        val nextLayers = if (containedIds.isEmpty()) layers else layers.map { l ->
            if (l.id in containedIds) l.copyBase(x = l.x + dx, y = l.y + dy) else l
        }
        return copy(artboards = nextList, layers = nextLayers)
    }

    fun resizingArtboard(
        artboardId: String,
        newWidth: Int,
        newHeight: Int
    ): ProjectState {
        val safeW = newWidth.coerceIn(64, 8192)
        val safeH = newHeight.coerceIn(64, 8192)
        val currentList = effectiveArtboards()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(width = safeW, height = safeH) else it
        }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun resizingArtboardBounds(
        artboardId: String,
        newX: Float,
        newY: Float,
        newWidth: Int,
        newHeight: Int
    ): ProjectState {
        val safeW = newWidth.coerceIn(64, 8192)
        val safeH = newHeight.coerceIn(64, 8192)
        val currentList = effectiveArtboards()
        val nextList = currentList.map {
            if (it.id == artboardId) it.copy(x = newX, y = newY, width = safeW, height = safeH) else it
        }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun deletingArtboard(artboardId: String): ProjectState {
        val currentList = effectiveArtboards()
        if (currentList.size <= 1) return this
        val nextList = currentList.filterNot { it.id == artboardId }
        val active = nextList.firstOrNull { it.id == activeArtboardId } ?: nextList.first()
        return copy(
            width = active.width,
            height = active.height,
            background = active.background,
            artboards = nextList,
            activeArtboardId = active.id
        )
    }

    fun workspaceBounds(): com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.BoundsRect {
        return com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.computeWorkspaceBounds(this)
    }
    fun toJson(): JSONObject = toJsonImpl()

    companion object {
        fun fromJson(obj: JSONObject): ProjectState = fromJsonImpl(obj)
    }
}
