package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.updateLayoutParams
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.BezierSessionGuard
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.GradientCropPreviewSession
import com.tzerone.tzphotoedit.engine.PixelLabRenderer
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.applyCanvasCropAsync
import com.tzerone.tzphotoedit.ui.tools.applyImageLayerCropAsync
import com.tzerone.tzphotoedit.ui.tools.buildGradCropToolUi
import com.tzerone.tzphotoedit.ui.tools.buildRealisticShadowToolUi
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.populateColorPaletteTool
import com.tzerone.tzphotoedit.ui.tools.populateImageAndBgTool
import com.tzerone.tzphotoedit.ui.tools.populateInteractiveCanvasTool
import com.tzerone.tzphotoedit.ui.tools.populateShadowLightingBlurTool
import com.tzerone.tzphotoedit.ui.tools.populateTextStyleAndColorTool
import com.tzerone.tzphotoedit.ui.tools.populateTransformAndArrangeTool
import com.tzerone.tzphotoedit.ui.tools.populateVectorBooleanAndArtboardTool
import com.tzerone.tzphotoedit.view.CanvasStageView

internal fun OptionExpandController.discardOrFinishForExternalActionImpl(commitLiveEdits: Boolean) {
    RenderCacheManager.endInteractiveDragImmediate()
    if (!isOpen() && activeToolId == null) return
    ++toolSessionGen
    val tool = activeToolId
    val prevSel = snapshotSelectedId
    val prevSelIds = snapshotSelectedIds
    if (isDrawTool(tool)) {
        if (commitLiveEdits) {
            val drawing = canvasStage.finishDrawingLayer()
            if (drawing != null) {
                addLayer(drawing)
            }
        } else {
            canvasStage.clearPendingDrawing()
        }
    } else if (tool == "bezier_edit") {
        val curBez = getSelectedLayer() as? BezierLayer
        val discardEmpty = curBez != null && BezierSessionGuard.shouldDiscardEmptyBezier(
            isNewLayer = BezierSessionGuard.isNewBezierLayer(snapshotBeforeEdit, curBez.id),
            anchorCount = curBez.anchors.size
        )
        if (discardEmpty) {
            val restored = BezierSessionGuard.resolveDiscardedProject(getProject(), snapshotBeforeEdit, curBez.id)
            updateProjectLive(restored)
            onRestoreSelection(prevSel)
        } else if (commitLiveEdits) {
            val prev = snapshotBeforeEdit
            if (prev != null && prev != getProject()) {
                pushHistory(prev)
            }
        } else {
            snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            onRestoreSelection(prevSel)
        }
    } else if (tool == "img_crop" || tool == "bg_crop") {
        canvasStage.clearCropState()
        if (commitLiveEdits) {
            val prev = snapshotBeforeEdit
            if (prev != null && prev != getProject()) {
                pushHistory(prev)
            }
        } else {
            snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
        }
    } else if (tool == "img_warp") {
        val curImg = getSelectedLayer() as? ImageLayer
        val snapPrev = snapshotBeforeEdit
        if (commitLiveEdits && curImg != null) {
            val targetId = curImg.id
            canvasStage.commitWarpAsync { res ->
                if (isDestroyedFlag || res == null) return@commitWarpAsync
                val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer ?: return@commitWarpAsync
                PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                snapPrev?.let { prev -> pushHistory(prev) }
                updateSelectedLayerLive(
                    target.copy(
                        uriString = res.uriString,
                        x = res.newX,
                        y = res.newY,
                        width = res.newW,
                        height = res.newH,
                        cropOriginalUri = null,
                        cropLeft = 0f,
                        cropTop = 0f,
                        cropRight = 1f,
                        cropBottom = 1f,
                        cropStraightenAngle = 0f,
                        cropFlipH = false,
                        cropFlipV = false
                    )
                )
            }
        } else {
            canvasStage.clearWarpState()
            if (!commitLiveEdits) {
                snapPrev?.let { prev -> updateProjectLive(prev) }
            }
        }
    } else if (isCutoutFamilyTool(tool)) {
        val curImg = getSelectedLayer() as? ImageLayer
        val snapPrev = snapshotBeforeEdit
        if (commitLiveEdits && curImg != null) {
            val targetId = curImg.id
            canvasStage.commitCutoutAsync { res ->
                if (isDestroyedFlag || res == null) return@commitCutoutAsync
                val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer ?: return@commitCutoutAsync
                PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                snapPrev?.let { prev -> pushHistory(prev) }
                updateSelectedLayerLive(
                    target.copy(
                        uriString = res.uriString,
                        x = res.newX,
                        y = res.newY,
                        width = res.newW,
                        height = res.newH,
                        cropOriginalUri = null,
                        cropLeft = 0f,
                        cropTop = 0f,
                        cropRight = 1f,
                        cropBottom = 1f,
                        cropStraightenAngle = 0f,
                        cropFlipH = false,
                        cropFlipV = false
                    )
                )
            }
        } else {
            canvasStage.clearCutoutState()
            if (!commitLiveEdits) {
                snapPrev?.let { prev -> updateProjectLive(prev) }
            }
        }
    } else if (tool == "img_retouch") {
        val curImg = getSelectedLayer() as? ImageLayer
        val snapPrev = snapshotBeforeEdit
        if (commitLiveEdits && curImg != null) {
            val targetId = curImg.id
            canvasStage.commitRetouchAsync { savedPath ->
                if (isDestroyedFlag || savedPath == null) return@commitRetouchAsync
                val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer ?: return@commitRetouchAsync
                PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                snapPrev?.let { prev -> pushHistory(prev) }
                updateSelectedLayerLive(
                    target.copy(
                        uriString = savedPath,
                        cropOriginalUri = null,
                        cropLeft = 0f,
                        cropTop = 0f,
                        cropRight = 1f,
                        cropBottom = 1f,
                        cropStraightenAngle = 0f,
                        cropFlipH = false,
                        cropFlipV = false
                    )
                )
            }
        } else {
            canvasStage.clearRetouchState()
            if (!commitLiveEdits) {
                snapPrev?.let { prev -> updateProjectLive(prev) }
            }
        }
    } else if (tool == "shape_builder") {
        val hadEdits = canvasStage.getShapeBuilderSession()?.hasEdited == true
        if (commitLiveEdits && hadEdits) {
            val res = canvasStage.commitShapeBuilder()
            if (res != null) {
                snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
                updateProjectLive(res.first)
                onSelectLayerIds(res.second)
                onRestoreSelection(res.second.firstOrNull())
            }
        } else {
            canvasStage.clearShapeBuilderState()
            snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
            if (prevSelIds.size >= 2) {
                onSelectLayerIds(prevSelIds)
            }
        }
    } else if (commitLiveEdits) {
        val prev = snapshotBeforeEdit
        if (prev != null && prev != getProject()) {
            pushHistory(prev)
        }
    } else if (tool == "pick_shape") {
        snapshotBeforeEdit?.let { prev -> updateProjectLive(prev) }
        onRestoreSelection(prevSel)
    }
    snapshotBeforeEdit = null
    snapshotSelectedId = null
    snapshotSelectedIds = emptySet()
    closePanel(immediate = true)
}

internal fun OptionExpandController.cancelCurrentToolImpl() {
    if (isCommittingTool) return
    if (activeToolId == "pick_shape") {
        Dialogs.showConfirmDialog(
            context = context,
            title = "Confirmation",
            message = "Are you sure you want to cancel the current operation ?"
        ) {
            performCancelCurrentTool()
        }
        return
    }
    performCancelCurrentTool()
}

internal fun OptionExpandController.performCancelCurrentToolImpl() {
    ++toolSessionGen
    val prevSel = snapshotSelectedId
    val prevSelIds = snapshotSelectedIds
    if (isDrawTool(activeToolId)) {
        canvasStage.clearPendingDrawing()
    } else {
        when (activeToolId) {
            "img_crop", "bg_crop" -> canvasStage.clearCropState()
            "img_warp" -> canvasStage.clearWarpState()
            "img_cutout", "img_auto_bg" -> canvasStage.clearCutoutState()
            "img_retouch" -> canvasStage.clearRetouchState()
            "shape_builder" -> canvasStage.clearShapeBuilderState()
        }
        snapshotBeforeEdit?.let { prev ->
            updateProjectLive(prev)
        }
    }
    previewingShapeMaskLayerId = null
    GradientCropPreviewSession.maskPreviewLayerId = null
    canvasStage.onShapeMaskChanged = null
    canvasStage.onGradCropChanged = null
    canvasStage.onRealisticShadowLightChanged = null
    canvasStage.onShaperStrokeFinished = null
    canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
    if (prevSelIds.size >= 2) {
        onSelectLayerIds(prevSelIds)
        onRestoreSelection(prevSel ?: prevSelIds.firstOrNull())
    } else {
        onRestoreSelection(prevSel)
    }
    snapshotSelectedId = null
    snapshotSelectedIds = emptySet()
    closePanel()
}

internal fun OptionExpandController.commitCurrentToolImpl() {
    if (isCommittingTool) return
    isCommittingTool = true
    var keepCommittingAsync = false
    try {
        val tool = activeToolId
        val prevSel = snapshotSelectedId
        if (isDrawTool(tool)) {
        val drawing = canvasStage.finishDrawingLayer()
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        if (drawing != null) {
            addLayer(drawing)
        }
    } else if (tool == "img_warp") {
        val curImg = getSelectedLayer() as? ImageLayer
        val targetId = curImg?.id
        val snapPrev = snapshotBeforeEdit
        var finishedSync = false
        keepCommittingAsync = true
        canvasStage.commitWarpAsync { res ->
            finishedSync = true
            if (isDestroyedFlag) {
                isCommittingTool = false
                return@commitWarpAsync
            }
            try {
                if (res != null && targetId != null) {
                    val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer
                    if (target != null) {
                        PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                        snapPrev?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(
                            target.copy(
                                uriString = res.uriString,
                                x = res.newX,
                                y = res.newY,
                                width = res.newW,
                                height = res.newH,
                                cropOriginalUri = null,
                                cropLeft = 0f,
                                cropTop = 0f,
                                cropRight = 1f,
                                cropBottom = 1f,
                                cropStraightenAngle = 0f,
                                cropFlipH = false,
                                cropFlipV = false
                            )
                        )
                    }
                } else if (snapPrev != null && snapPrev != getProject()) {
                    pushHistory(snapPrev)
                }
                snapshotBeforeEdit = null
                snapshotSelectedId = null
                snapshotSelectedIds = emptySet()
                closePanel()
            } finally {
                isCommittingTool = false
            }
        }
        if (finishedSync) {
            keepCommittingAsync = false
        }
        return
    } else if (isCutoutFamilyTool(tool)) {
        val curImg = getSelectedLayer() as? ImageLayer
        val targetId = curImg?.id
        val snapPrev = snapshotBeforeEdit
        var finishedSync = false
        keepCommittingAsync = true
        canvasStage.commitCutoutAsync { res ->
            finishedSync = true
            if (isDestroyedFlag) {
                isCommittingTool = false
                return@commitCutoutAsync
            }
            try {
                if (res != null && targetId != null) {
                    val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer
                    if (target != null) {
                        PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                        snapPrev?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(
                            target.copy(
                                uriString = res.uriString,
                                x = res.newX,
                                y = res.newY,
                                width = res.newW,
                                height = res.newH,
                                cropOriginalUri = null,
                                cropLeft = 0f,
                                cropTop = 0f,
                                cropRight = 1f,
                                cropBottom = 1f,
                                cropStraightenAngle = 0f,
                                cropFlipH = false,
                                cropFlipV = false
                            )
                        )
                    }
                } else if (snapPrev != null && snapPrev != getProject()) {
                    pushHistory(snapPrev)
                }
                snapshotBeforeEdit = null
                snapshotSelectedId = null
                snapshotSelectedIds = emptySet()
                closePanel()
            } finally {
                isCommittingTool = false
            }
        }
        if (finishedSync) {
            keepCommittingAsync = false
        }
        return
    } else if (tool == "img_retouch") {
        val curImg = getSelectedLayer() as? ImageLayer
        val targetId = curImg?.id
        val snapPrev = snapshotBeforeEdit
        var finishedSync = false
        keepCommittingAsync = true
        canvasStage.commitRetouchAsync { savedPath ->
            finishedSync = true
            if (isDestroyedFlag) {
                isCommittingTool = false
                return@commitRetouchAsync
            }
            try {
                if (savedPath != null && targetId != null) {
                    val target = getProject().layers.firstOrNull { it.id == targetId } as? ImageLayer
                    if (target != null) {
                        PixelLabRenderer.invalidateLayer(target.id, target.uriString)
                        snapPrev?.let { prev -> pushHistory(prev) }
                        updateSelectedLayerLive(
                            target.copy(
                                uriString = savedPath,
                                cropOriginalUri = null,
                                cropLeft = 0f,
                                cropTop = 0f,
                                cropRight = 1f,
                                cropBottom = 1f,
                                cropStraightenAngle = 0f,
                                cropFlipH = false,
                                cropFlipV = false
                            )
                        )
                    }
                } else if (snapPrev != null && snapPrev != getProject()) {
                    pushHistory(snapPrev)
                }
                snapshotBeforeEdit = null
                snapshotSelectedId = null
                snapshotSelectedIds = emptySet()
                closePanel()
            } finally {
                isCommittingTool = false
            }
        }
        if (finishedSync) {
            keepCommittingAsync = false
        }
        return
    } else if (tool == "img_crop") {
        if (cropFeatureEnabled) {
            var finishedSync = false
            toolHost.applyImageLayerCropAsync { applied ->
                finishedSync = true
                if (isDestroyedFlag) {
                    isCommittingTool = false
                    return@applyImageLayerCropAsync
                }
                try {
                    canvasStage.clearCropState()
                    if (!applied) {
                        val prev = snapshotBeforeEdit
                        if (prev != null && prev != getProject()) {
                            pushHistory(prev)
                        }
                    }
                    snapshotBeforeEdit = null
                    snapshotSelectedId = null
                    snapshotSelectedIds = emptySet()
                    closePanel()
                } finally {
                    isCommittingTool = false
                }
            }
            if (!finishedSync) {
                keepCommittingAsync = true
            }
            return
        }
        canvasStage.clearCropState()
        val prev = snapshotBeforeEdit
        if (prev != null && prev != getProject()) {
            pushHistory(prev)
        }
    } else if (tool == "bg_crop") {
        if (cropFeatureEnabled) {
            var finishedSync = false
            toolHost.applyCanvasCropAsync { applied ->
                finishedSync = true
                if (isDestroyedFlag) {
                    isCommittingTool = false
                    return@applyCanvasCropAsync
                }
                try {
                    canvasStage.clearCropState()
                    if (!applied) {
                        val prev = snapshotBeforeEdit
                        if (prev != null && prev != getProject()) {
                            pushHistory(prev)
                        }
                    }
                    snapshotBeforeEdit = null
                    snapshotSelectedId = null
                    snapshotSelectedIds = emptySet()
                    closePanel()
                } finally {
                    isCommittingTool = false
                }
            }
            if (!finishedSync) {
                keepCommittingAsync = true
            }
            return
        }
        canvasStage.clearCropState()
        val prev = snapshotBeforeEdit
        if (prev != null && prev != getProject()) {
            pushHistory(prev)
        }
    } else if (tool == "shape_edit_points") {
        canvasStage.onShapeNodeSelectionChanged = null
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        val prev = snapshotBeforeEdit
        if (prev != null && prev != getProject()) {
            pushHistory(prev)
        }
    } else if (tool == "bezier_edit") {
        val curBez = getSelectedLayer() as? BezierLayer
        val discardEmpty = curBez != null && BezierSessionGuard.shouldDiscardEmptyBezier(
            isNewLayer = BezierSessionGuard.isNewBezierLayer(snapshotBeforeEdit, curBez.id),
            anchorCount = curBez.anchors.size
        )
        if (discardEmpty) {
            val restored = BezierSessionGuard.resolveDiscardedProject(getProject(), snapshotBeforeEdit, curBez.id)
            updateProjectLive(restored)
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            onRestoreSelection(prevSel)
        } else {
            val prev = snapshotBeforeEdit
            if (prev != null && prev != getProject()) {
                pushHistory(prev)
            }
        }
    } else if (tool == "shape_builder") {
        val hadEdits = canvasStage.getShapeBuilderSession()?.hasEdited == true
        val res = if (hadEdits) canvasStage.commitShapeBuilder() else null.also { canvasStage.clearShapeBuilderState() }
        canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
        if (res != null) {
            snapshotBeforeEdit?.let { prev -> pushHistory(prev) }
            updateProjectLive(res.first)
            onSelectLayerIds(res.second)
            onRestoreSelection(res.second.firstOrNull())
        }
    } else {
        val prev = snapshotBeforeEdit
        if (prev != null && prev != getProject()) {
            pushHistory(prev)
        }
    }
        snapshotBeforeEdit = null
        snapshotSelectedId = null
        snapshotSelectedIds = emptySet()
        closePanel()
    } finally {
        if (!keepCommittingAsync) {
            isCommittingTool = false
        }
    }
}
