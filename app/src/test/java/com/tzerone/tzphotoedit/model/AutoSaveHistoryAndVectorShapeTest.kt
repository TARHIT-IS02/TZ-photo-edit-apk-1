package com.tzerone.tzphotoedit.model

import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ShapeToImageExporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AutoSaveHistoryAndVectorShapeTest {

    @Test
    fun selectExpiredAutoSaveFilesFifo_enforcesStrict10EntryCap() {
        val dir = Files.createTempDirectory("tz_autosave_fifo_test").toFile()
        try {
            val files = (1..12).map { idx ->
                val f = File(dir, "AutoSave_${idx.toString().padStart(2, '0')}.tz")
                f.writeText("{}", Charsets.UTF_8)
                f.setLastModified(1_700_000_000_000L + idx * 1_000L)
                f
            }.shuffled()

            val newestFirst = AppStorageManager.sortAutoSaveFilesNewestFirst(files)
            assertEquals(12, newestFirst.size)
            assertEquals("AutoSave_12.tz", newestFirst.first().name)
            assertEquals("AutoSave_01.tz", newestFirst.last().name)

            val expired = AppStorageManager.selectExpiredAutoSaveFilesFifo(files, maxEntries = 10)
            assertEquals(2, expired.size)
            assertEquals(listOf("AutoSave_02.tz", "AutoSave_01.tz"), expired.map { it.name })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun sortAutoSaveFilesNewestFirst_breaksEqualTimestampTiesByFilename() {
        val dir = Files.createTempDirectory("tz_autosave_tie_test").toFile()
        try {
            val f1 = File(dir, "AutoSave_20261124_100000_001.tz").apply {
                writeText("{}", Charsets.UTF_8)
                setLastModified(1_700_000_500_000L)
            }
            val f2 = File(dir, "AutoSave_20261124_100000_001_1.tz").apply {
                writeText("{}", Charsets.UTF_8)
                setLastModified(1_700_000_500_000L)
            }
            val sorted = AppStorageManager.sortAutoSaveFilesNewestFirst(listOf(f1, f2))
            assertEquals(listOf(f2.name, f1.name), sorted.map { it.name })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun exportShapeToVectorLayer_mapsAll11ShapeCreatorKindsToVectorShapes() {
        val project = ProjectState(id = "p_vec", name = "VecTest", width = 1000, height = 1000)

        for (kind in ShapeToImageExporter.HtmlShapeKind.entries) {
            val layer = ShapeToImageExporter.exportShapeToVectorLayer(project, kind)
            assertEquals(kind.label, layer.name)
            assertEquals(500f, layer.x, 0.01f)
            assertEquals(500f, layer.y, 0.01f)
            assertTrue(layer.width >= 24f)
            assertTrue(layer.height >= 24f)
        }

        val rrect = ShapeToImageExporter.exportShapeToVectorLayer(project, ShapeToImageExporter.HtmlShapeKind.RRECT)
        assertEquals(BoundedShapeLabel.RECT, rrect.shapeLabel)
        assertEquals(44, rrect.cornerRadius)

        val circle = ShapeToImageExporter.exportShapeToVectorLayer(
            project,
            ShapeToImageExporter.HtmlShapeKind.CIRCLE,
            widthPct = 40,
            heightPct = 20,
            lockedRatio = true
        )
        assertEquals(BoundedShapeLabel.OVAL, circle.shapeLabel)
        assertEquals(400f, circle.width, 0.01f)
        assertEquals(400f, circle.height, 0.01f)

        val line = ShapeToImageExporter.exportShapeToVectorLayer(project, ShapeToImageExporter.HtmlShapeKind.LINE)
        assertEquals(BoundedShapeLabel.LINE, line.shapeLabel)

        val arrow = ShapeToImageExporter.exportShapeToVectorLayer(project, ShapeToImageExporter.HtmlShapeKind.ARROW)
        assertEquals(BoundedShapeLabel.ARROW, arrow.shapeLabel)
    }

    @Test
    fun arrowBoundsHeight_fitsHeadStemAndStrokeTightly() {
        val defaultArrow = ArrowLayer(id = "arr_def", name = "Arrow", x = 400f, y = 400f)
        assertEquals(64f, defaultArrow.height, 0.01f)

        val hNoStroke = ShapePathBuilder.computeArrowBoundsHeight(
            stemWidth = 14f,
            headSize = 44f,
            startStyle = ArrowHeadStyle.NONE,
            endStyle = ArrowHeadStyle.TRIANGLE,
            strokeWidth = 0f
        )
        assertEquals(44f * 1.30f + 6f, hNoStroke, 0.01f)

        val hStroked = ShapePathBuilder.computeArrowBoundsHeight(
            stemWidth = 50f,
            headSize = 20f,
            startStyle = ArrowHeadStyle.CIRCLE,
            endStyle = ArrowHeadStyle.NONE,
            strokeWidth = 10f
        )
        assertEquals(50f + 15f + 6f, hStroked, 0.01f)
    }
}
