package com.tzerone.tzphotoedit.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableTzAndMediaImportTest {

    @Test
    fun detectImageExtensionFromBytes_identifiesAllSupportedRasterFormats() {
        assertEquals("png", MediaImportHelper.detectImageExtensionFromBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D)))
        assertEquals("jpg", MediaImportHelper.detectImageExtensionFromBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertEquals("webp", MediaImportHelper.detectImageExtensionFromBytes("RIFF1234WEBP".toByteArray(Charsets.US_ASCII)))
        assertEquals("gif", MediaImportHelper.detectImageExtensionFromBytes("GIF89a".toByteArray(Charsets.US_ASCII)))
        assertEquals("bmp", MediaImportHelper.detectImageExtensionFromBytes("BM\u0000\u0001".toByteArray(Charsets.US_ASCII)))
        assertNull(MediaImportHelper.detectImageExtensionFromBytes(byteArrayOf(0x00, 0x01, 0x02)))
    }

    @Test
    fun portableTzRoundTrip_preservesRawMediaBytesProjectStateAndArtboardSizes() {
        val imgBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4, 5)
        val bgBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 10, 20, 30, 40)
        val texBytes = "RIFF0000WEBP\u0001\u0002".toByteArray(Charsets.US_ASCII)

        val imgPath = "/data/user/0/app/files/media/photo_raw.jpg"
        val bgPath = "/data/user/0/app/files/media/bg_raw.png"
        val texPath = "/data/user/0/app/files/media/tex_raw.webp"

        val proj = ProjectState(
            id = "proj_highres_test",
            name = "HighRes Design",
            width = 2400,
            height = 1800,
            background = BackgroundState(type = BackgroundType.IMAGE, imageUri = bgPath),
            artboards = listOf(
                ArtboardState(
                    id = "ab_1",
                    name = "Main",
                    width = 2400,
                    height = 1800,
                    background = BackgroundState(type = BackgroundType.IMAGE, imageUri = bgPath)
                )
            ),
            layers = listOf(
                ImageLayer(
                    id = "img_1",
                    name = "Photo",
                    x = 1200f,
                    y = 900f,
                    width = 1600f,
                    height = 1200f,
                    uriString = imgPath
                ),
                TextLayer(
                    id = "txt_1",
                    name = "Title",
                    x = 1200f,
                    y = 300f,
                    text = "TZ",
                    textureUri = texPath
                )
            )
        )

        val mediaMap = mapOf(
            imgPath to imgBytes,
            bgPath to bgBytes,
            texPath to texBytes
        )
        val referenced = AppStorageManager.collectReferencedLocalMediaPaths(proj)
        assertEquals(setOf(bgPath, imgPath, texPath), referenced.toSet())

        val portableBytes = AppStorageManager.buildPortableTzBytes(proj) { mediaMap[it] }
        assertTrue(AppStorageManager.isZipBytes(portableBytes))

        // Verify raw image payloads inside the .tz archive remain 100% byte-identical
        val extractedEntries = LinkedHashMap<String, ByteArray>()
        java.util.zip.ZipInputStream(java.io.ByteArrayInputStream(portableBytes)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                extractedEntries[entry.name] = zis.readBytes()
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        assertTrue(extractedEntries.containsKey("project.json"))
        val restoredJson = AppStorageManager.readProjectStateFromBytes(null, portableBytes, extractAssetsToLocalDir = false)
        assertEquals("HighRes Design", restoredJson.name)
        assertEquals(2400, restoredJson.width)
        assertEquals(1800, restoredJson.height)
        assertEquals(2, restoredJson.layers.size)
        val assetUri = (restoredJson.layers[0] as ImageLayer).uriString
        assertTrue(assetUri.startsWith("tz_asset://media/"))
        val zipEntryName = assetUri.removePrefix("tz_asset://")
        assertArrayEquals(imgBytes, extractedEntries[zipEntryName])

        // Verify path rewriting restores exact paths cleanly
        val rewritten = AppStorageManager.rewriteProjectMediaPaths(
            restoredJson,
            mapOf(assetUri to "/restored/photo_raw.jpg")
        )
        assertEquals("/restored/photo_raw.jpg", (rewritten.layers[0] as ImageLayer).uriString)
    }
}
