package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BezierSessionGuardTest {

    @Test
    fun newBezierSession_discardsWhenZeroOrOneAnchor() {
        val existing = ShapeLayer(id = "shp_1", name = "Square", x = 100f, y = 100f)
        val snapshotBefore = ProjectState(id = "p1", layers = listOf(existing))
        val newBez = BezierLayer(id = "bez_1", name = "Bezier", x = 200f, y = 200f, anchors = emptyList())
        val current = snapshotBefore.copy(layers = snapshotBefore.layers + newBez)

        assertTrue(BezierSessionGuard.isNewBezierLayer(snapshotBefore, newBez.id))
        assertTrue(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = true, anchorCount = 0))
        assertTrue(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = true, anchorCount = 1))
        assertFalse(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = true, anchorCount = 2))

        val restored = BezierSessionGuard.resolveDiscardedProject(current, snapshotBefore, newBez.id)
        assertEquals(listOf(existing), restored.layers)

        val fallbackRemoved = BezierSessionGuard.resolveDiscardedProject(current, null, newBez.id)
        assertEquals(listOf(existing), fallbackRemoved.layers)
    }

    @Test
    fun existingBezierSession_keepsPathWithTwoOrMoreAnchors_discardsOnlyWhenZero() {
        val existingBez = BezierLayer(
            id = "bez_existing",
            name = "Bezier",
            x = 200f,
            y = 200f,
            anchors = listOf(BezierAnchor(0.1f, 0.2f), BezierAnchor(0.8f, 0.7f))
        )
        val snapshotBefore = ProjectState(id = "p1", layers = listOf(existingBez))

        assertFalse(BezierSessionGuard.isNewBezierLayer(snapshotBefore, existingBez.id))
        assertFalse(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = false, anchorCount = 2))
        assertFalse(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = false, anchorCount = 1))
        assertTrue(BezierSessionGuard.shouldDiscardEmptyBezier(isNewLayer = false, anchorCount = 0))
    }

    @Test
    fun snapEnabled_defaultsToTrue() {
        assertTrue(AppSettingsData().snapEnabled)
        assertTrue(GridState().snap)
    }
}
