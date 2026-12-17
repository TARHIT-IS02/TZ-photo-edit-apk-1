package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.ProjectState

/**
 * Guards Bezier editing sessions so confirming or exiting without drawing a path
 * never leaves behind an empty or unrendered Bezier layer.
 */
object BezierSessionGuard {

    fun isNewBezierLayer(snapshotBeforeEdit: ProjectState?, layerId: String): Boolean {
        return snapshotBeforeEdit == null || snapshotBeforeEdit.layers.none { it.id == layerId }
    }

    fun shouldDiscardEmptyBezier(isNewLayer: Boolean, anchorCount: Int): Boolean {
        return anchorCount <= 0 || (isNewLayer && anchorCount < 2)
    }

    fun resolveDiscardedProject(
        currentProject: ProjectState,
        snapshotBeforeEdit: ProjectState?,
        bezierLayerId: String
    ): ProjectState {
        if (snapshotBeforeEdit != null) return snapshotBeforeEdit
        return currentProject.copy(
            layers = currentProject.layers.filterNot { it.id == bezierLayerId }
        )
    }
}
