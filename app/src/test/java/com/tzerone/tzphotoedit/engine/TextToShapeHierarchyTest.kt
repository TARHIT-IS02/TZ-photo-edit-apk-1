package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class TextToShapeHierarchyTest {

    @Test
    fun planWordAndCharHierarchy_splitsSentenceIntoWordsAndCharCounts() {
        val emptyPlan = TextToShapeConverter.planWordAndCharHierarchy("   \n\t  ")
        assertEquals(0, emptyPlan.totalNonWhitespaceChars)
        assertEquals(0, emptyPlan.words.size)

        val singleWord = TextToShapeConverter.planWordAndCharHierarchy("Hello")
        assertEquals(1, singleWord.words.size)
        assertEquals("Hello", singleWord.words[0].text)
        assertEquals(5, singleWord.words[0].charCount)
        assertEquals(5, singleWord.totalNonWhitespaceChars)

        val sentence = TextToShapeConverter.planWordAndCharHierarchy("  TZ  Photo\nEdit! ")
        assertEquals(3, sentence.words.size)
        assertEquals("TZ", sentence.words[0].text)
        assertEquals(2, sentence.words[0].charCount)
        assertEquals("Photo", sentence.words[1].text)
        assertEquals(5, sentence.words[1].charCount)
        assertEquals("Edit!", sentence.words[2].text)
        assertEquals(5, sentence.words[2].charCount)
        assertEquals(12, sentence.totalNonWhitespaceChars)
    }
}
