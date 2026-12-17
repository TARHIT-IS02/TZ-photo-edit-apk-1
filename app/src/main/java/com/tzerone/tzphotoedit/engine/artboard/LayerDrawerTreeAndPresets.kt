package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutCategory
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FigmaLayoutPreset
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.FrameSpec
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.GroupTreePos
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.LayoutPreviewBox
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.isSameVisualCluster
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.pruneEmptyFolders
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.ungroupFolder


sealed class LayerDrawerNode {
    abstract val rowId: String
    abstract val depth: Int

    data class GroupNode(
        val group: LayerGroup,
        override val depth: Int,
        val layerCount: Int,
        val effectivelyHidden: Boolean,
        val effectivelyLocked: Boolean,
        val hasChildren: Boolean
    ) : LayerDrawerNode() {
        override val rowId: String = "grp:${group.id}"
    }

    data class LayerNode(
        val layer: CanvasLayer,
        override val depth: Int,
        val effectivelyHidden: Boolean,
        val effectivelyLocked: Boolean,
        val visualGroupId: String? = null,
        val visualGroupName: String? = null,
        val groupLinkPos: GroupTreePos = GroupTreePos.NONE,
        val groupDepth: Int = 0,
        val groupMemberCount: Int = 0
    ) : LayerDrawerNode() {
        override val rowId: String = "lyr:${layer.id}"
    }
}

/**
 * Removes any Folder or Group container that contains no layers (and no non-empty child containers),
 * and cleans up dangling `groupId` / `parentGroupId` references.
 */
internal fun MultiSelectAndArtboardMath.pruneEmptyFoldersImpl(project: ProjectState): ProjectState {
    if (project.layerGroups.isEmpty()) {
        val cleanLayers = if (project.layers.any { it.groupId != null }) {
            project.layers.map { if (it.groupId != null) it.copyBase(groupId = null) else it }
        } else {
            project.layers
        }
        return if (cleanLayers === project.layers) project else project.copy(layers = cleanLayers)
    }

    val remainingGroups = project.layerGroups.toMutableList()
    var changed = true
    while (changed) {
        changed = false
        val validIds = remainingGroups.mapTo(HashSet()) { it.id }
        val nonEmpty = HashSet<String>()
        for (l in project.layers) {
            val gid = l.groupId
            if (gid != null && gid in validIds) {
                nonEmpty.add(gid)
            }
        }
        for (g in remainingGroups) {
            val pid = g.parentGroupId
            if (pid != null && pid in validIds && pid != g.id) {
                nonEmpty.add(pid)
            }
        }
        val iter = remainingGroups.iterator()
        while (iter.hasNext()) {
            val g = iter.next()
            if (g.id !in nonEmpty) {
                iter.remove()
                changed = true
            }
        }
    }

    val survivingIds = remainingGroups.mapTo(HashSet()) { it.id }
    val normalizedGroups = remainingGroups.map { g ->
        val cleanParent = g.parentGroupId?.takeIf { it in survivingIds && it != g.id }
        if (cleanParent == g.parentGroupId) g else g.copy(parentGroupId = cleanParent)
    }
    val normalizedLayers = project.layers.map { l ->
        val cleanGid = l.groupId?.takeIf { it in survivingIds }
        if (cleanGid == l.groupId) l else l.copyBase(groupId = cleanGid)
    }
    return if (normalizedGroups == project.layerGroups && normalizedLayers == project.layers) {
        project
    } else {
        project.copy(layers = normalizedLayers, layerGroups = normalizedGroups)
    }
}

/**
 * Builds the top-to-bottom (front-to-back) flat list for the Layers Drawer:
 * - `LayerContainerKind.FOLDER`: collapsible parent-child folder header rows (`GroupNode`) with indented children.
 * - `LayerContainerKind.GROUP`: NO folder header row; layers link cleanly inline via tree connectors (`groupLinkPos`).
 */
internal fun MultiSelectAndArtboardMath.buildLayerDrawerNodesImpl(project: ProjectState): List<LayerDrawerNode> {
    val gMap = project.groupMap()
    if (project.layerGroups.isEmpty()) {
        return project.layers.asReversed().map { layer ->
            LayerDrawerNode.LayerNode(
                layer = layer,
                depth = 0,
                effectivelyHidden = layer.hidden,
                effectivelyLocked = layer.locked
            )
        }
    }

    val zIndexByLayer = HashMap<String, Int>(project.layers.size)
    project.layers.forEachIndexed { idx, l -> zIndexByLayer[l.id] = idx }

    val validGroupIds = gMap.keys
    val childGroupsByParent = HashMap<String?, MutableList<LayerGroup>>()
    for (g in project.layerGroups) {
        val parentKey = g.parentGroupId?.takeIf { it in validGroupIds && it != g.id }
        childGroupsByParent.getOrPut(parentKey) { ArrayList() }.add(g)
    }
    val childLayersByParent = HashMap<String?, MutableList<CanvasLayer>>()
    for (l in project.layers) {
        val gKey = l.groupId?.takeIf { it in validGroupIds }
        childLayersByParent.getOrPut(gKey) { ArrayList() }.add(l)
    }

    val maxZCache = HashMap<String, Int>()
    val countCache = HashMap<String, Int>()
    fun computeGroupStats(groupId: String, visiting: MutableSet<String>): Pair<Int, Int> {
        maxZCache[groupId]?.let { mz ->
            return mz to (countCache[groupId] ?: 0)
        }
        if (!visiting.add(groupId)) return -1 to 0
        var maxZ = -1
        var count = 0
        for (l in childLayersByParent[groupId].orEmpty()) {
            val z = zIndexByLayer[l.id] ?: -1
            if (z > maxZ) maxZ = z
            count++
        }
        for (cg in childGroupsByParent[groupId].orEmpty()) {
            val (cz, cc) = computeGroupStats(cg.id, visiting)
            if (cz > maxZ) maxZ = cz
            count += cc
        }
        visiting.remove(groupId)
        val resolvedZ = if (maxZ < 0) -1 else maxZ
        maxZCache[groupId] = resolvedZ
        countCache[groupId] = count
        return resolvedZ to count
    }

    for (g in project.layerGroups) {
        computeGroupStats(g.id, HashSet())
    }

    val rawOut = ArrayList<LayerDrawerNode>(project.layers.size + project.layerGroups.size)

    fun emitChildren(
        parentId: String?,
        depth: Int,
        activeVisualGroup: LayerGroup?,
        groupDepth: Int,
        visitedGroups: MutableSet<String>
    ) {
        val subGroups = childGroupsByParent[parentId].orEmpty()
        val subLayers = childLayersByParent[parentId].orEmpty()
        val entries = ArrayList<Pair<Int, Any>>(subGroups.size + subLayers.size)
        for (g in subGroups) {
            entries.add((maxZCache[g.id] ?: -1) to g)
        }
        for (l in subLayers) {
            entries.add((zIndexByLayer[l.id] ?: 0) to l)
        }
        entries.sortByDescending { it.first }

        for ((_, item) in entries) {
            when (item) {
                is LayerGroup -> {
                    if (!visitedGroups.add(item.id)) continue
                    val count = countCache[item.id] ?: 0
                    if (count <= 0) continue
                    val hasChildren = !childGroupsByParent[item.id].isNullOrEmpty() ||
                        !childLayersByParent[item.id].isNullOrEmpty()
                    rawOut.add(
                        LayerDrawerNode.GroupNode(
                            group = item,
                            depth = depth,
                            layerCount = count,
                            effectivelyHidden = project.isGroupEffectivelyHidden(item.id, gMap),
                            effectivelyLocked = project.isGroupEffectivelyLocked(item.id, gMap),
                            hasChildren = hasChildren
                        )
                    )
                    if (item.expanded) {
                        val nextVisualGroup = if (item.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) {
                            item
                        } else {
                            null
                        }
                        val nextGroupDepth = if (nextVisualGroup != null) {
                            if (activeVisualGroup != null) groupDepth + 1 else 1
                        } else 0
                        emitChildren(item.id, depth + 1, nextVisualGroup, nextGroupDepth, visitedGroups)
                    }
                }
                is CanvasLayer -> {
                    rawOut.add(
                        LayerDrawerNode.LayerNode(
                            layer = item,
                            depth = depth,
                            effectivelyHidden = project.isLayerEffectivelyHidden(item, gMap),
                            effectivelyLocked = project.isLayerEffectivelyLocked(item, gMap),
                            visualGroupId = activeVisualGroup?.id,
                            visualGroupName = activeVisualGroup?.name,
                            groupDepth = groupDepth
                        )
                    )
                }
            }
        }
    }

    emitChildren(
        parentId = null,
        depth = 0,
        activeVisualGroup = null,
        groupDepth = 0,
        visitedGroups = HashSet()
    )

    // Compute inline TOP / MIDDLE / BOTTOM / SINGLE tree links for consecutive visualGroupId runs
    // Top ancestor visual group id determines cohesive outer connector bracket for sub-grouped words/sentences
    val out = ArrayList<LayerDrawerNode>(rawOut.size)
    var i = 0
    while (i < rawOut.size) {
        val node = rawOut[i]
        if (node !is LayerDrawerNode.LayerNode || node.visualGroupId == null) {
            out.add(node)
            i++
            continue
        }
        val runGroupId = node.visualGroupId
        var j = i + 1
        while (j < rawOut.size) {
            val next = rawOut[j]
            if (next is LayerDrawerNode.LayerNode && next.visualGroupId != null &&
                isSameVisualCluster(runGroupId, next.visualGroupId, gMap)
            ) {
                j++
            } else {
                break
            }
        }
        val runLen = j - i
        for (k in i until j) {
            val m = rawOut[k] as? LayerDrawerNode.LayerNode ?: continue
            val linkPos = when {
                runLen <= 1 -> GroupTreePos.SINGLE
                k == i -> GroupTreePos.TOP
                k == j - 1 -> GroupTreePos.BOTTOM
                else -> GroupTreePos.MIDDLE
            }
            out.add(m.copy(groupLinkPos = linkPos, groupMemberCount = runLen))
        }
        i = j
    }
    return out
}

internal fun MultiSelectAndArtboardMath.isSameVisualClusterImpl(
        groupA: String,
        groupB: String,
        gMap: Map<String, LayerGroup>
    ): Boolean {
    if (groupA == groupB) return true
    fun topVisualGroup(gid: String): String {
        var cur = gid
        val seen = HashSet<String>()
        while (seen.add(cur)) {
            val g = gMap[cur] ?: break
            val pid = g.parentGroupId ?: break
            val pg = gMap[pid] ?: break
            if (pg.kind != com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) break
            cur = pid
        }
        return cur
    }
    return topVisualGroup(groupA) == topVisualGroup(groupB)
}

internal fun MultiSelectAndArtboardMath.createEmptyFolderImpl(
        project: ProjectState,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzerone.tzphotoedit.model.LayerContainerKind =
            com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState {
    val cleanParent = parentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
    val grp = LayerGroup(
        id = groupId,
        name = groupName.ifBlank { if (kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) "Group" else "Folder" },
        parentGroupId = cleanParent,
        expanded = true,
        kind = kind
    )
    return project.copy(layerGroups = project.layerGroups + grp)
}

internal fun MultiSelectAndArtboardMath.groupLayersImpl(
        project: ProjectState,
        layerIds: Set<String>,
        groupId: String,
        groupName: String,
        parentGroupId: String? = null,
        kind: com.tzerone.tzphotoedit.model.LayerContainerKind =
            com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
    ): ProjectState {
    if (layerIds.isEmpty()) return project
    val targetIndices = project.layers.mapIndexedNotNull { idx, l -> if (l.id in layerIds) idx else null }
    if (targetIndices.isEmpty()) return project
    val cleanParent = parentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
    val newGroup = LayerGroup(
        id = groupId,
        name = groupName.ifBlank { if (kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) "Group" else "Folder" },
        parentGroupId = cleanParent,
        expanded = true,
        kind = kind
    )

    val topIdx = targetIndices.max()
    val beforeTopCount = project.layers.subList(0, topIdx + 1).count { it.id !in layerIds }
    val groupedMoved = project.layers.filter { it.id in layerIds }.map { it.copyBase(groupId = groupId) }
    val remaining = project.layers.filterNot { it.id in layerIds }.toMutableList()
    remaining.addAll(beforeTopCount.coerceIn(0, remaining.size), groupedMoved)
    return pruneEmptyFolders(
        project.copy(
            layers = remaining,
            layerGroups = project.layerGroups + newGroup
        )
    )
}

internal fun MultiSelectAndArtboardMath.ungroupFolderImpl(project: ProjectState, groupId: String): ProjectState {
    val target = project.layerGroups.firstOrNull { it.id == groupId } ?: return project
    val parentId = target.parentGroupId?.takeIf { pid -> pid != groupId && project.layerGroups.any { it.id == pid } }
    val nextLayers = project.layers.map { l ->
        if (l.groupId == groupId) l.copyBase(groupId = parentId) else l
    }
    val nextGroups = project.layerGroups.filterNot { it.id == groupId }.map { g ->
        if (g.parentGroupId == groupId) g.copy(parentGroupId = parentId) else g
    }
    return pruneEmptyFolders(project.copy(layers = nextLayers, layerGroups = nextGroups))
}

internal fun MultiSelectAndArtboardMath.moveLayersToGroupImpl(
        project: ProjectState,
        layerIds: Set<String>,
        targetGroupId: String?
    ): ProjectState {
    if (layerIds.isEmpty()) return project
    val resolvedTarget = targetGroupId?.takeIf { tid -> project.layerGroups.any { it.id == tid } }
    val updated = project.layers.map { l ->
        if (l.id in layerIds) l.copyBase(groupId = resolvedTarget) else l
    }
    return pruneEmptyFolders(project.copy(layers = updated))
}

internal fun MultiSelectAndArtboardMath.moveGroupToParentImpl(
        project: ProjectState,
        groupId: String,
        targetParentGroupId: String?
    ): ProjectState {
    if (project.layerGroups.none { it.id == groupId }) return project
    val cleanParent = targetParentGroupId?.takeIf { pid -> project.layerGroups.any { it.id == pid } }
    if (cleanParent == groupId) return project
    if (cleanParent != null && cleanParent in project.descendantGroupIds(groupId)) return project
    return pruneEmptyFolders(
        project.copy(
            layerGroups = project.layerGroups.map { g ->
                if (g.id == groupId) g.copy(parentGroupId = cleanParent) else g
            }
        )
    )
}

internal fun MultiSelectAndArtboardMath.deleteGroupImpl(project: ProjectState, groupId: String, deleteContents: Boolean): ProjectState {
    if (project.layerGroups.none { it.id == groupId }) return project
    if (!deleteContents) return ungroupFolder(project, groupId)
    val dropGroupIds = project.descendantGroupIds(groupId)
    return pruneEmptyFolders(
        project.copy(
            layers = project.layers.filterNot { it.groupId != null && it.groupId in dropGroupIds },
            layerGroups = project.layerGroups.filterNot { it.id in dropGroupIds }
        )
    )
}

/**
 * Photoshop-style canvas tap resolution for grouped layers:
 * - If the tapped layer is ungrouped, selects it cleanly as a single layer.
 * - If the tapped layer belongs to a group tree and we haven't entered its group via double-tap/drawer,
 *   selects all unlocked visible layers of its top ancestor group so the whole group moves/transforms together.
 * - If we have entered [activeEnteredGroupId] containing the layer, selects the child layer (or immediate sub-group).
 */
internal fun MultiSelectAndArtboardMath.resolveCanvasTapSelectionImpl(
        project: ProjectState,
        tappedLayerId: String,
        activeEnteredGroupId: String?
    ): Pair<Set<String>, String?> {
    val layer = project.layers.firstOrNull { it.id == tappedLayerId } ?: return emptySet<String>() to null
    val gMap = project.groupMap()

    fun resolveLinkedIds(linkId: String?): LinkedHashSet<String> {
        val clean = linkId?.takeIf { it.isNotBlank() } ?: return LinkedHashSet()
        return project.layers.mapNotNullTo(LinkedHashSet()) { l ->
            if (l.linkGroupId == clean &&
                !project.isLayerEffectivelyHidden(l, gMap) &&
                !project.isLayerEffectivelyLocked(l, gMap)
            ) l.id else null
        }
    }

    val rawGroupId = layer.groupId?.takeIf { it in gMap }
    if (rawGroupId == null) {
        val linkedIds = resolveLinkedIds(layer.linkGroupId)
        return if (linkedIds.size >= 2) {
            linkedIds to null
        } else {
            emptySet<String>() to tappedLayerId
        }
    }
    val topGroupId = project.topAncestorGroupId(rawGroupId, gMap) ?: return emptySet<String>() to tappedLayerId

    if (activeEnteredGroupId != null && activeEnteredGroupId in gMap) {
        val enteredDescendants = project.descendantGroupIds(activeEnteredGroupId)
        if (rawGroupId in enteredDescendants) {
            if (rawGroupId == activeEnteredGroupId) {
                val linkedIds = resolveLinkedIds(layer.linkGroupId)
                return if (linkedIds.size >= 2) linkedIds to null else emptySet<String>() to tappedLayerId
            }
            // Find the immediate child group under activeEnteredGroupId containing this layer
            var sub: String = rawGroupId
            val seen = HashSet<String>()
            while (seen.add(sub)) {
                val g = gMap[sub] ?: break
                if (g.parentGroupId == activeEnteredGroupId) break
                sub = g.parentGroupId ?: break
            }
            val subIds = project.collectLayerIdsInGroup(sub)
                .filterTo(LinkedHashSet()) { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
                }
            return if (subIds.size >= 2) subIds to null else emptySet<String>() to tappedLayerId
        }
    }

    val groupIds = project.collectLayerIdsInGroup(topGroupId)
        .filterTo(LinkedHashSet()) { lid ->
            val l = project.layers.firstOrNull { it.id == lid }
            l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
        }
    return if (groupIds.size >= 2) {
        groupIds to null
    } else {
        val linkedIds = resolveLinkedIds(layer.linkGroupId)
        if (linkedIds.size >= 2) linkedIds to null else emptySet<String>() to tappedLayerId
    }
}

/**
 * Moves every layer whose id is in [selectedIds] one z-order step UP (toward front / higher index).
 * Contiguous selected blocks shift together while preserving their relative order.
 * Returns null when no layer could move so callers avoid pushing redundant undo history entries.
 */
internal fun MultiSelectAndArtboardMath.stepLayersUpImpl(
        layers: List<CanvasLayer>,
        selectedIds: Set<String>
    ): List<CanvasLayer>? {
    if (layers.size < 2 || selectedIds.isEmpty()) return null
    val mutable = layers.toMutableList()
    var changed = false
    for (i in mutable.size - 2 downTo 0) {
        if (mutable[i].id in selectedIds && mutable[i + 1].id !in selectedIds) {
            val tmp = mutable[i]
            mutable[i] = mutable[i + 1]
            mutable[i + 1] = tmp
            changed = true
        }
    }
    return if (changed) mutable else null
}

/**
 * Moves every layer whose id is in [selectedIds] one z-order step DOWN (toward back / lower index).
 * Contiguous selected blocks shift together while preserving their relative order.
 * Returns null when no layer could move so callers avoid pushing redundant undo history entries.
 */
internal fun MultiSelectAndArtboardMath.stepLayersDownImpl(
        layers: List<CanvasLayer>,
        selectedIds: Set<String>
    ): List<CanvasLayer>? {
    if (layers.size < 2 || selectedIds.isEmpty()) return null
    val mutable = layers.toMutableList()
    var changed = false
    for (i in 1 until mutable.size) {
        if (mutable[i].id in selectedIds && mutable[i - 1].id !in selectedIds) {
            val tmp = mutable[i]
            mutable[i] = mutable[i - 1]
            mutable[i - 1] = tmp
            changed = true
        }
    }
    return if (changed) mutable else null
}




val figmaLayoutPresets: List<FigmaLayoutPreset> = listOf(
    // Phones
    FigmaLayoutPreset("ph_ip16p", FigmaLayoutCategory.PHONE, "iPhone 16 Pro", "1206 × 2622 • 9:19.5", listOf(FrameSpec("iPhone 16 Pro", 1206, 2622))),
    FigmaLayoutPreset("ph_ip16pm", FigmaLayoutCategory.PHONE, "iPhone 16 Pro Max", "1320 × 2868 • Large", listOf(FrameSpec("iPhone 16 Pro Max", 1320, 2868))),
    FigmaLayoutPreset("ph_android", FigmaLayoutCategory.PHONE, "Android / Pixel 9", "1080 × 2424 • Material 3", listOf(FrameSpec("Android Pixel 9", 1080, 2424))),
    FigmaLayoutPreset("ph_compact", FigmaLayoutCategory.PHONE, "Mobile Compact", "1080 × 1920 • 9:16", listOf(FrameSpec("Mobile HD", 1080, 1920))),
    FigmaLayoutPreset("ph_fold", FigmaLayoutCategory.PHONE, "Foldable Cover / Inner", "1812 × 2176 • Split", listOf(FrameSpec("Foldable Unfolded", 1812, 2176))),
    // Tablets
    FigmaLayoutPreset("tb_ipad11", FigmaLayoutCategory.TABLET, "iPad Pro 11\"", "1668 × 2388 • Portrait", listOf(FrameSpec("iPad Pro 11", 1668, 2388))),
    FigmaLayoutPreset("tb_ipad13", FigmaLayoutCategory.TABLET, "iPad Pro 13\"", "2064 × 2752 • Studio", listOf(FrameSpec("iPad Pro 13", 2064, 2752))),
    FigmaLayoutPreset("tb_android_land", FigmaLayoutCategory.TABLET, "Android Tablet Landscape", "2560 × 1600 • 16:10", listOf(FrameSpec("Tablet Landscape", 2560, 1600))),
    FigmaLayoutPreset("tb_mini", FigmaLayoutCategory.TABLET, "iPad Mini", "1488 × 2266 • Compact", listOf(FrameSpec("iPad Mini", 1488, 2266))),
    // Desktop / PC Screens
    FigmaLayoutPreset("dk_1440", FigmaLayoutCategory.DESKTOP, "Desktop 1440", "1440 × 900 • Standard", listOf(FrameSpec("Desktop 1440", 1440, 900))),
    FigmaLayoutPreset("dk_mbp16", FigmaLayoutCategory.DESKTOP, "MacBook Pro 16\"", "1728 × 1117 • Retina", listOf(FrameSpec("MacBook Pro 16", 1728, 1117))),
    FigmaLayoutPreset("dk_fhd", FigmaLayoutCategory.DESKTOP, "PC Monitor Full HD", "1920 × 1080 • 16:9", listOf(FrameSpec("Desktop 1080p", 1920, 1080))),
    FigmaLayoutPreset("dk_2k", FigmaLayoutCategory.DESKTOP, "PC Display 2K QHD", "2560 × 1440 • 16:9", listOf(FrameSpec("Display 2K QHD", 2560, 1440))),
    FigmaLayoutPreset("dk_ultrawide", FigmaLayoutCategory.DESKTOP, "Ultrawide Monitor", "3440 × 1440 • 21:9", listOf(FrameSpec("Ultrawide 21:9", 3440, 1440))),
    // Social & App Layouts
    FigmaLayoutPreset("sc_ig_post", FigmaLayoutCategory.SOCIAL_APP, "Instagram Post", "1080 × 1080 • 1:1", listOf(FrameSpec("IG Post", 1080, 1080))),
    FigmaLayoutPreset("sc_ig_portrait", FigmaLayoutCategory.SOCIAL_APP, "Instagram Portrait", "1080 × 1350 • 4:5", listOf(FrameSpec("IG Portrait", 1080, 1350))),
    FigmaLayoutPreset("sc_story", FigmaLayoutCategory.SOCIAL_APP, "Story / Reels / TikTok", "1080 × 1920 • 9:16", listOf(FrameSpec("Vertical Story", 1080, 1920))),
    FigmaLayoutPreset("sc_yt", FigmaLayoutCategory.SOCIAL_APP, "YouTube Thumbnail", "1280 × 720 • 16:9", listOf(FrameSpec("YouTube Thumb", 1280, 720))),
    FigmaLayoutPreset("sc_app_icon", FigmaLayoutCategory.SOCIAL_APP, "App Store Icon Sheet", "1024 × 1024 • Square", listOf(FrameSpec("App Icon", 1024, 1024))),
    // Multi-Frame Responsive Packs
    FigmaLayoutPreset(
        "mf_responsive_trio",
        FigmaLayoutCategory.MULTI_FRAME,
        "Responsive Web Trio",
        "Desktop + Tablet + Phone frames",
        listOf(
            FrameSpec("Desktop 1440", 1440, 900),
            FrameSpec("Tablet 1024", 1024, 1366),
            FrameSpec("Mobile 720", 720, 1560)
        )
    ),
    FigmaLayoutPreset(
        "mf_social_kit",
        FigmaLayoutCategory.MULTI_FRAME,
        "Social Campaign Kit",
        "Post 1:1 + Story 9:16 + Banner 16:9",
        listOf(
            FrameSpec("Square Post", 1080, 1080),
            FrameSpec("Vertical Story", 1080, 1920),
            FrameSpec("Hero Banner", 1920, 1080)
        )
    ),
    FigmaLayoutPreset(
        "mf_dual_mobile",
        FigmaLayoutCategory.MULTI_FRAME,
        "Dual Phone UI Flow",
        "iPhone + Android side by side",
        listOf(
            FrameSpec("iOS Screen", 1206, 2622),
            FrameSpec("Android Screen", 1080, 2424)
        )
    ),
    FigmaLayoutPreset(
        "mf_desktop_mobile",
        FigmaLayoutCategory.MULTI_FRAME,
        "Web Landing + Mobile",
        "Desktop HD + Companion Mobile",
        listOf(
            FrameSpec("Landing Desktop", 1920, 1080),
            FrameSpec("Companion Mobile", 1080, 2340)
        )
    )
)


/**
 * Scales single or multi-frame layout wireframes proportionally so the full combined pack
 * fits comfortably inside [maxTotalWidthDp] × [maxTotalHeightDp] without clipping any frame.
 */
internal fun MultiSelectAndArtboardMath.computeLayoutPreviewBoxesImpl(
        frames: List<FrameSpec>,
        maxTotalWidthDp: Float = 48f,
        maxTotalHeightDp: Float = 36f,
        gapDp: Float = 3f,
        minSideDp: Float = 5f
    ): List<LayoutPreviewBox> {
    if (frames.isEmpty()) return emptyList()
    val rawBoxes = frames.map { fs ->
        val w = fs.width.coerceAtLeast(1).toFloat()
        val h = fs.height.coerceAtLeast(1).toFloat()
        val m = max(w, h)
        (w / m) * 28f to (h / m) * 28f
    }
    val gapsTotal = gapDp * max(0, rawBoxes.size - 1)
    val availW = max(8f, maxTotalWidthDp - gapsTotal)
    val rawTotalW = rawBoxes.sumOf { it.first.toDouble() }.toFloat().coerceAtLeast(1f)
    val rawMaxH = rawBoxes.maxOf { it.second }.coerceAtLeast(1f)
    val fitScale = if (rawBoxes.size == 1) {
        min(maxTotalWidthDp / rawTotalW, maxTotalHeightDp / rawMaxH)
    } else {
        min(1f, min(availW / rawTotalW, maxTotalHeightDp / rawMaxH))
    }
    return rawBoxes.map { (rw, rh) ->
        LayoutPreviewBox(
            widthDp = (rw * fitScale).coerceIn(minSideDp, maxTotalWidthDp),
            heightDp = (rh * fitScale).coerceIn(minSideDp, maxTotalHeightDp)
        )
    }
}

/**
 * Computes output dimensions for a target quality preset (e.g. 2K=2048, 4K=3840, 8K=7680)
 * preserving the artboard aspect ratio without exceeding [maxDim].
 */
internal fun MultiSelectAndArtboardMath.computePresetExportDimensionsImpl(
        abW: Int,
        abH: Int,
        targetBase: Int,
        maxDim: Int = 8192
    ): Pair<Int, Int> {
    val safeW = abW.coerceAtLeast(1)
    val safeH = abH.coerceAtLeast(1)
    val asp = safeW.toFloat() / safeH.toFloat()
    return if (safeW >= safeH) {
        val w = targetBase.coerceIn(64, maxDim)
        val h = (w / asp).roundToInt().coerceIn(64, maxDim)
        w to h
    } else {
        val rawH = (targetBase / asp).roundToInt()
        if (rawH <= maxDim) {
            targetBase.coerceIn(64, maxDim) to rawH.coerceIn(64, maxDim)
        } else {
            val h = maxDim.coerceAtLeast(64)
            val w = (h * asp).roundToInt().coerceIn(64, maxDim)
            w to h
        }
    }
}

/**
 * Resolves "Original" export dimensions so background photos or imported image layers
 * export at their true source resolution without downscaling or distortion.
 */
internal fun MultiSelectAndArtboardMath.computeOriginalExportDimensionsImpl(
        abW: Int,
        abH: Int,
        bgImageW: Int = 0,
        bgImageH: Int = 0,
        bgRotationDeg: Int = 0,
        primaryImgW: Int = 0,
        primaryImgH: Int = 0,
        maxDim: Int = 8192
    ): Pair<Int, Int> {
    val safeAbW = abW.coerceIn(64, maxDim)
    val safeAbH = abH.coerceIn(64, maxDim)
    val abAspect = safeAbW.toFloat() / safeAbH.toFloat()

    fun scaleDimToAspect(targetLongEdge: Int): Pair<Int, Int> {
        val clampedLong = targetLongEdge.coerceIn(64, maxDim)
        return if (safeAbW >= safeAbH) {
            val outW = clampedLong
            val outH = (outW / abAspect).roundToInt().coerceIn(64, maxDim)
            outW to outH
        } else {
            val outH = clampedLong
            val outW = (outH * abAspect).roundToInt().coerceIn(64, maxDim)
            outW to outH
        }
    }

    if (bgImageW > 0 && bgImageH > 0) {
        val normRot = ((bgRotationDeg % 360) + 360) % 360
        val swapped = normRot in 45..134 || normRot in 225..314
        val effBgW = if (swapped) bgImageH else bgImageW
        val effBgH = if (swapped) bgImageW else bgImageH
        val bgAspect = effBgW.toFloat() / effBgH.toFloat().coerceAtLeast(1f)
        val aspectMatches = abs(bgAspect - abAspect) <= 0.02f * max(bgAspect, abAspect)
        return if (aspectMatches) {
            if (effBgW <= maxDim && effBgH <= maxDim) {
                effBgW.coerceAtLeast(64) to effBgH.coerceAtLeast(64)
            } else {
                val downScale = min(maxDim.toFloat() / effBgW, maxDim.toFloat() / effBgH)
                (effBgW * downScale).roundToInt().coerceIn(64, maxDim) to
                    (effBgH * downScale).roundToInt().coerceIn(64, maxDim)
            }
        } else {
            scaleDimToAspect(max(effBgW, effBgH))
        }
    }

    if (primaryImgW > 0 && primaryImgH > 0) {
        val imgAspect = primaryImgW.toFloat() / primaryImgH.toFloat().coerceAtLeast(1f)
        val aspectMatches = abs(imgAspect - abAspect) <= 0.02f * max(imgAspect, abAspect)
        if (aspectMatches && primaryImgW >= safeAbW && primaryImgH >= safeAbH) {
            return if (primaryImgW <= maxDim && primaryImgH <= maxDim) {
                primaryImgW to primaryImgH
            } else {
                val downScale = min(maxDim.toFloat() / primaryImgW, maxDim.toFloat() / primaryImgH)
                (primaryImgW * downScale).roundToInt().coerceIn(64, maxDim) to
                    (primaryImgH * downScale).roundToInt().coerceIn(64, maxDim)
            }
        }
        val targetLong = max(max(safeAbW, safeAbH), max(primaryImgW, primaryImgH))
        return scaleDimToAspect(targetLong)
    }

    return safeAbW to safeAbH
}

/**
 * Computes power-of-2 BitmapFactory.Options.inSampleSize so decoded images retain
 * at least [maxDim] pixels along the sampled edge without unnecessary downscaling.
 */
internal fun MultiSelectAndArtboardMath.calculateInSampleSizeImpl(rawW: Int, rawH: Int, maxDim: Int = 2048): Int {
    if (maxDim <= 0) return 1
    var sample = 1
    var w = rawW
    var h = rawH
    while (w / 2 >= maxDim || h / 2 >= maxDim) {
        w /= 2
        h /= 2
        sample *= 2
    }
    return sample.coerceAtLeast(1)
}
