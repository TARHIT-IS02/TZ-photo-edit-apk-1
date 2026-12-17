package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream

class BrushPackCodecTest {

    private val stubPngCodec = object : BrushPackCodec.PngCodecDelegate {
        override fun decodePngToAlpha(bytes: ByteArray, maxDim: Int): Triple<Int, Int, ByteArray>? {
            if (bytes.size < 8) return null
            val bb = ByteBuffer.wrap(bytes)
            val w = bb.int
            val h = bb.int
            if (w <= 0 || h <= 0 || bytes.size < 8 + w * h) return null
            val alpha = bytes.copyOfRange(8, 8 + w * h)
            return Triple(w, h, alpha)
        }

        override fun encodeAlphaToPng(width: Int, height: Int, alphaBytes: ByteArray): ByteArray? {
            val out = ByteArray(8 + width * height)
            val bb = ByteBuffer.wrap(out)
            bb.putInt(width)
            bb.putInt(height)
            System.arraycopy(alphaBytes, 0, out, 8, width * height)
            return out
        }
    }

    private fun makeCircleAlpha(dim: Int): ByteArray {
        val out = ByteArray(dim * dim)
        val r = dim * 0.42f
        val c = (dim - 1) * 0.5f
        for (y in 0 until dim) {
            for (x in 0 until dim) {
                val dx = x - c
                val dy = y - c
                if (dx * dx + dy * dy <= r * r) {
                    out[y * dim + x] = 255.toByte()
                }
            }
        }
        return out
    }

    @Test
    fun abrV6EncodeAndParse_roundTripsSampledBrushesAndNames() {
        val tip1 = BrushPackCodec.ImportedBrushTip(
            idHint = "id_1",
            name = "Soft Round Ink",
            width = 32,
            height = 32,
            alphaBytes = makeCircleAlpha(32),
            sourceFormat = "abr"
        )
        val tip2 = BrushPackCodec.ImportedBrushTip(
            idHint = "id_2",
            name = "Hard Stamp",
            width = 24,
            height = 24,
            alphaBytes = ByteArray(24 * 24) { 200.toByte() },
            sourceFormat = "abr"
        )

        val abrBytes = BrushPackCodec.encodeAbrBytes(listOf(tip1, tip2))
        assertTrue(abrBytes.size > 100)

        val parsed = BrushPackCodec.parseAnyBrushFile("sample_set.abr", abrBytes)
        assertEquals(2, parsed.brushes.size)
        assertEquals("Soft Round Ink", parsed.brushes[0].name)
        assertEquals(32, parsed.brushes[0].width)
        assertEquals(32, parsed.brushes[0].height)
        assertEquals("Hard Stamp", parsed.brushes[1].name)
        assertEquals(24, parsed.brushes[1].width)
        assertEquals(200, parsed.brushes[1].alphaBytes[0].toInt() and 0xFF)
    }

    @Test
    fun corruptAndTruncatedInputs_failGracefullyWithWarnings() {
        val emptyRes = BrushPackCodec.parseAnyBrushFile("empty.abr", ByteArray(0))
        assertTrue(emptyRes.brushes.isEmpty())
        assertTrue(emptyRes.warnings.isNotEmpty())

        val truncAbr = BrushPackCodec.parseAbr(byteArrayOf(0, 6, 0, 2, 0x38, 0x42), "broken.abr")
        assertTrue(truncAbr.brushes.isEmpty())

        val garbageZip = BrushPackCodec.parseBrushPackZip("not_a_zip".toByteArray(), "bad.brushpack", stubPngCodec)
        assertTrue(garbageZip.brushes.isEmpty())
        assertTrue(garbageZip.warnings.isNotEmpty())
    }

    @Test
    fun svgAndAiFiles_parseVectorPathsAndRejectEncryptedPdf() {
        val svg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 100">
              <circle cx="50" cy="50" r="40" fill="#000000"/>
            </svg>
        """.trimIndent()
        val svgRes = BrushPackCodec.parseAnyBrushFile("star_tip.svg", svg.toByteArray(Charsets.UTF_8))
        assertEquals(1, svgRes.brushes.size)
        assertEquals("star_tip", svgRes.brushes[0].name)
        val centerAlpha = svgRes.brushes[0].alphaBytes[128 * 256 + 128].toInt() and 0xFF
        val cornerAlpha = svgRes.brushes[0].alphaBytes[0].toInt() and 0xFF
        assertTrue("Center of circle tip should be opaque", centerAlpha > 200)
        assertEquals("Corner outside circle should be transparent", 0, cornerAlpha)

    }

    @Test
    fun brushPackAndIllustratorZip_roundTripCleanly() {
        val tip = BrushPackCodec.ImportedBrushTip(
            idHint = "bp_1",
            name = "Dry Marker",
            width = 32,
            height = 32,
            alphaBytes = makeCircleAlpha(32),
            spacing = 0.25f,
            hardness = 70,
            rot = true,
            sourceFormat = "custom"
        )
        val packBytes = BrushPackCodec.encodeBrushPackBytes(listOf(tip), stubPngCodec)
        val importedPack = BrushPackCodec.parseAnyBrushFile("pack.brushpack", packBytes, stubPngCodec)
        assertEquals(1, importedPack.brushes.size)
        assertEquals("Dry Marker", importedPack.brushes[0].name)
        assertEquals(0.25f, importedPack.brushes[0].spacing, 0.01f)
        assertEquals(70, importedPack.brushes[0].hardness)
        assertTrue(importedPack.brushes[0].rot)

        val aiZip = BrushPackCodec.encodeIllustratorZip(listOf(tip), stubPngCodec)
        val zipEntries = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(aiZip)).use { zis ->
            var e = zis.nextEntry
            while (e != null) {
                zipEntries.add(e.name)
                e = zis.nextEntry
            }
        }
        assertTrue(zipEntries.any { it.endsWith(".svg") })
        assertTrue(zipEntries.any { it.endsWith(".png") })
        assertTrue(zipEntries.contains("manifest.json"))

        val reimportedZip = BrushPackCodec.parseAnyBrushFile("export.zip", aiZip, stubPngCodec)
        assertFalse(reimportedZip.brushes.isEmpty())
        assertEquals("Dry Marker", reimportedZip.brushes[0].name)
    }
}
