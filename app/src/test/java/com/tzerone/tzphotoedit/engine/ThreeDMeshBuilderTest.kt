package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class ThreeDMeshBuilderTest {

    @Test
    fun extractContoursFromAlpha_solidSquareYieldsSingleOuterLoop() {
        val w = 24
        val h = 24
        val alpha = IntArray(w * h)
        for (y in 4..19) {
            for (x in 4..19) {
                alpha[y * w + x] = 255
            }
        }
        val loops = ThreeDMeshBuilder.extractContoursFromAlpha(
            alpha = alpha,
            w = w,
            h = h,
            left = -120f,
            top = -120f,
            worldW = 240f,
            worldH = 240f
        )
        assertEquals(1, loops.size)
        assertFalse(loops[0].isHole)
        assertTrue(loops[0].points.size >= 4)
        assertTrue(ThreeDMeshBuilder.signedArea(loops[0].points) > 0f)
    }

    @Test
    fun extractContoursFromAlpha_donutShapeYieldsOuterAndInnerHole() {
        val w = 32
        val h = 32
        val alpha = IntArray(w * h)
        for (y in 3..28) {
            for (x in 3..28) {
                val insideHole = x in 11..20 && y in 11..20
                if (!insideHole) {
                    alpha[y * w + x] = 255
                }
            }
        }
        val loops = ThreeDMeshBuilder.extractContoursFromAlpha(
            alpha = alpha,
            w = w,
            h = h,
            left = -160f,
            top = -160f,
            worldW = 320f,
            worldH = 320f
        )
        assertEquals(2, loops.size)
        assertEquals(1, loops.count { !it.isHole })
        assertEquals(1, loops.count { it.isHole })

        val tris = ThreeDMeshBuilder.triangulatePolygonsWithHoles(loops)
        assertTrue(tris.size >= 12)
        var triAreaSum = 0.0
        var i = 0
        while (i + 5 < tris.size) {
            val ax = tris[i].toDouble(); val ay = tris[i + 1].toDouble()
            val bx = tris[i + 2].toDouble(); val by = tris[i + 3].toDouble()
            val cx = tris[i + 4].toDouble(); val cy = tris[i + 5].toDouble()
            triAreaSum += abs((bx - ax) * (cy - ay) - (by - ay) * (cx - ax)) * 0.5
            i += 6
        }
        val expectedRingArea = abs(ThreeDMeshBuilder.signedArea(loops[0].points)).toDouble() -
            abs(ThreeDMeshBuilder.signedArea(loops[1].points)).toDouble()
        assertEquals(expectedRingArea, triAreaSum, expectedRingArea * 0.08)
    }

    @Test
    fun classifyContoursEvenOdd_handlesNestedIslandInsideHole() {
        val outer = listOf(
            ThreeDMeshBuilder.Vec2(-100f, -100f),
            ThreeDMeshBuilder.Vec2(100f, -100f),
            ThreeDMeshBuilder.Vec2(100f, 100f),
            ThreeDMeshBuilder.Vec2(-100f, 100f)
        )
        val hole = listOf(
            ThreeDMeshBuilder.Vec2(-60f, -60f),
            ThreeDMeshBuilder.Vec2(60f, -60f),
            ThreeDMeshBuilder.Vec2(60f, 60f),
            ThreeDMeshBuilder.Vec2(-60f, 60f)
        )
        val island = listOf(
            ThreeDMeshBuilder.Vec2(-20f, -20f),
            ThreeDMeshBuilder.Vec2(20f, -20f),
            ThreeDMeshBuilder.Vec2(20f, 20f),
            ThreeDMeshBuilder.Vec2(-20f, 20f)
        )
        val classified = ThreeDMeshBuilder.classifyContoursEvenOdd(listOf(island, outer, hole))
        assertEquals(3, classified.size)
        assertFalse(classified[0].isHole) // outer
        assertTrue(classified[1].isHole)  // hole
        assertFalse(classified[2].isHole) // island inside hole
    }

    @Test
    fun buildExtrudedMesh_generatesWatertightCapsSideWallsAndUnitNormals() {
        val outer = listOf(
            ThreeDMeshBuilder.Vec2(-50f, -40f),
            ThreeDMeshBuilder.Vec2(50f, -40f),
            ThreeDMeshBuilder.Vec2(50f, 40f),
            ThreeDMeshBuilder.Vec2(-50f, 40f)
        )
        val loops = ThreeDMeshBuilder.classifyContoursEvenOdd(listOf(outer))
        val mesh = ThreeDMeshBuilder.buildExtrudedMesh(
            loops = loops,
            depthZ = 48f,
            shiftX = 12f,
            shiftY = 8f,
            texLeft = -50f,
            texTop = -40f,
            texW = 100f,
            texH = 80f
        )
        assertEquals(6, mesh.frontCapVertexCount)
        assertEquals(24, mesh.sideWallVertexCount) // 4 edges * 6 verts
        assertEquals(6, mesh.backCapVertexCount)
        assertEquals(36, mesh.totalVertexCount)
        assertEquals(36 * ThreeDMeshBuilder.FLOATS_PER_VERTEX, mesh.vertexData.size)

        // Verify all vertex normals have unit length and finite positions
        val stride = ThreeDMeshBuilder.FLOATS_PER_VERTEX
        for (v in 0 until mesh.totalVertexCount) {
            val base = v * stride
            val nx = mesh.vertexData[base + 3]
            val ny = mesh.vertexData[base + 4]
            val nz = mesh.vertexData[base + 5]
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            assertEquals("Vertex $v normal should be unit length", 1f, nLen, 0.01f)
            assertTrue(mesh.vertexData[base + 6] in 0f..1f)
            assertTrue(mesh.vertexData[base + 7] in 0f..1f)
        }

        // Back cap sits strictly at z = 48f with normal (0, 0, +1)
        val backStart = (mesh.frontCapVertexCount + mesh.sideWallVertexCount) * stride
        for (v in 0 until mesh.backCapVertexCount) {
            val base = backStart + v * stride
            assertEquals(48f, mesh.vertexData[base + 2], 0.001f)
            assertEquals(0f, mesh.vertexData[base + 3], 0.001f)
            assertEquals(0f, mesh.vertexData[base + 4], 0.001f)
            assertEquals(1f, mesh.vertexData[base + 5], 0.001f)
        }
    }

    @Test
    fun buildTiltedQuadMesh_generatesSubdividedGridWithUnitFrontNormals() {
        val verts = ThreeDMeshBuilder.buildTiltedQuadMesh(
            left = -100f,
            top = -50f,
            width = 200f,
            height = 100f,
            z = 0f,
            cols = 4,
            rows = 4
        )
        val expectedVerts = 4 * 4 * 6
        assertEquals(expectedVerts * ThreeDMeshBuilder.FLOATS_PER_VERTEX, verts.size)
        val stride = ThreeDMeshBuilder.FLOATS_PER_VERTEX
        for (v in 0 until expectedVerts) {
            val base = v * stride
            assertEquals(0f, verts[base + 2], 0.001f)
            assertEquals(0f, verts[base + 3], 0.001f)
            assertEquals(0f, verts[base + 4], 0.001f)
            assertEquals(-1f, verts[base + 5], 0.001f)
            assertTrue(verts[base] in -100.01f..100.01f)
            assertTrue(verts[base + 1] in -50.01f..50.01f)
        }
    }
}
