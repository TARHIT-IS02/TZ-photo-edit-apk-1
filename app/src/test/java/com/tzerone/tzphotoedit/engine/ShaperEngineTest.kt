package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ShaperEngineTest {

    @Test
    fun analyzeStroke_recognizesCircle() {
        val pts = ArrayList<ShaperPoint>()
        val steps = 48
        for (i in 0..steps) {
            val a = (2.0 * PI * i) / steps
            pts.add(ShaperPoint((300 + 100 * cos(a)).toFloat(), (300 + 100 * sin(a)).toFloat()))
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        val rec = gesture as ShaperGesture.Recognized
        assertEquals(RecognizedShaperKind.CIRCLE, rec.kind)
    }

    @Test
    fun analyzeStroke_recognizesTriangle() {
        val a = ShaperPoint(200f, 100f)
        val b = ShaperPoint(340f, 320f)
        val c = ShaperPoint(60f, 320f)
        val pts = interpolatePoly(listOf(a, b, c, a), stepsPerEdge = 10)
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesImperfectHandDrawnTriangle() {
        // Imperfect triangle with slightly bowed base and small closure offset
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(200f, 100f),
                ShaperPoint(340f, 315f),
                ShaperPoint(210f, 335f),
                ShaperPoint(65f, 320f),
                ShaperPoint(200f, 105f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesRectangle() {
        val a = ShaperPoint(100f, 100f)
        val b = ShaperPoint(360f, 100f)
        val c = ShaperPoint(360f, 220f)
        val d = ShaperPoint(100f, 220f)
        val pts = interpolatePoly(listOf(a, b, c, d, a), stepsPerEdge = 10)
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.RECTANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_doesNotMisclassifyBowedSquareAsCircle() {
        val pts = ArrayList<ShaperPoint>()
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(100f + 200f * t, 100f - 12f * sin(PI * t).toFloat()))
        }
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(300f + 12f * sin(PI * t).toFloat(), 100f + 200f * t))
        }
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(300f - 200f * t, 300f + 12f * sin(PI * t).toFloat()))
        }
        for (i in 0..12) {
            val t = i / 12f
            pts.add(ShaperPoint(100f - 12f * sin(PI * t).toFloat(), 300f - 200f * t))
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.SQUARE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesCrookedRectangle() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(100f, 100f),
                ShaperPoint(365f, 108f),
                ShaperPoint(355f, 225f),
                ShaperPoint(105f, 218f),
                ShaperPoint(100f, 100f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.RECTANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesDiamond() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(200f, 80f),
                ShaperPoint(320f, 200f),
                ShaperPoint(200f, 320f),
                ShaperPoint(80f, 200f),
                ShaperPoint(200f, 80f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.DIAMOND, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesStraightLine() {
        val pts = (0..20).map { i -> ShaperPoint(100f + i * 12f, 200f + i * 2f) }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.LINE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_detectsScribble() {
        val pts = ArrayList<ShaperPoint>()
        for (i in 0..8) {
            val x = if (i % 2 == 0) 150f else 260f
            val y = 150f + i * 18f
            pts.add(ShaperPoint(x, y))
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Scribble)
    }

    private fun interpolatePoly(vertices: List<ShaperPoint>, stepsPerEdge: Int): List<ShaperPoint> {
        val out = ArrayList<ShaperPoint>()
        for (i in 0 until vertices.size - 1) {
            val p0 = vertices[i]
            val p1 = vertices[i + 1]
            for (s in 0 until stepsPerEdge) {
                val t = s.toFloat() / stepsPerEdge
                out.add(ShaperPoint(p0.x + (p1.x - p0.x) * t, p0.y + (p1.y - p0.y) * t))
            }
        }
        out.add(vertices.last())
        return out
    }
}
