package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TextCaseFormatterTest {

    @Test
    fun uppercase_and_lowercase_transformAllCharacters() {
        val sample = "Hello, TZ Photo Edit! v2.9"
        assertEquals("HELLO, TZ PHOTO EDIT! V2.9", TextCaseFormatter.format(sample, TextCaseMode.UPPERCASE, Locale.US))
        assertEquals("hello, tz photo edit! v2.9", TextCaseFormatter.format(sample, TextCaseMode.LOWERCASE, Locale.US))
    }

    @Test
    fun sentenceCase_capitalizesFirstLetterAndAfterSentenceEndingsOrNewlines() {
        val sample = "HELLO WORLD. this IS a TEST! are you READY?\nyes WE ARE."
        val expected = "Hello world. This is a test! Are you ready?\nYes we are."
        assertEquals(expected, TextCaseFormatter.format(sample, TextCaseMode.SENTENCE, Locale.US))
    }

    @Test
    fun sentenceCase_handlesLeadingPunctuationWhitespaceAndNumbers() {
        assertEquals("  \"Hello world.", TextCaseFormatter.format("  \"HELLO WORLD.", TextCaseMode.SENTENCE, Locale.US))
        assertEquals("1st place winner. Next round", TextCaseFormatter.format("1ST PLACE WINNER. NEXT ROUND", TextCaseMode.SENTENCE, Locale.US))
        assertEquals("", TextCaseFormatter.format("", TextCaseMode.SENTENCE, Locale.US))
    }
}
