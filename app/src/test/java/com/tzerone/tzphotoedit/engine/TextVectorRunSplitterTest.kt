package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextVectorRunSplitterTest {

    @Test
    fun splitLineSegments_preservesContiguousLatinAndBengaliRuns() {
        val latin = TextVectorRunSplitter.splitLineSegments("Hello Vector World")
        assertEquals(1, latin.size)
        assertEquals("Hello Vector World", latin[0].text)
        assertFalse(latin[0].isPotentialEmoji)

        val bengali = TextVectorRunSplitter.splitLineSegments("সুন্দর বাংলা টেক্সট")
        assertEquals(1, bengali.size)
        assertEquals("সুন্দর বাংলা টেক্সট", bengali[0].text)
        assertFalse(bengali[0].isPotentialEmoji)
    }

    @Test
    fun splitLineSegments_separatesColorEmojiAndTextRuns() {
        val segments = TextVectorRunSplitter.splitLineSegments("Design 🎨 Studio 🚀 Pro")
        assertEquals(5, segments.size)
        assertEquals("Design ", segments[0].text)
        assertFalse(segments[0].isPotentialEmoji)

        assertEquals("🎨", segments[1].text)
        assertTrue(segments[1].isPotentialEmoji)
        assertTrue(TextVectorRunSplitter.containsForcedColorEmoji(segments[1].text))

        assertEquals(" Studio ", segments[2].text)
        assertFalse(segments[2].isPotentialEmoji)

        assertEquals("🚀", segments[3].text)
        assertTrue(segments[3].isPotentialEmoji)

        assertEquals(" Pro", segments[4].text)
        assertFalse(segments[4].isPotentialEmoji)
    }

    @Test
    fun splitLineSegments_handlesKeycapAndSkinToneSequences() {
        val keycap = TextVectorRunSplitter.splitLineSegments("Step 1️⃣ Ready")
        assertEquals(3, keycap.size)
        assertEquals("Step ", keycap[0].text)
        assertFalse(keycap[0].isPotentialEmoji)
        assertEquals("1️⃣", keycap[1].text)
        assertTrue(keycap[1].isPotentialEmoji)
        assertTrue(TextVectorRunSplitter.containsForcedColorEmoji(keycap[1].text))
        assertEquals(" Ready", keycap[2].text)
        assertFalse(keycap[2].isPotentialEmoji)

        assertFalse(TextVectorRunSplitter.containsForcedColorEmoji("Plain ★ Text"))
    }
}
