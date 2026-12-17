package com.tzerone.tzphotoedit.engine

import java.util.Locale

enum class TextCaseMode {
    UPPERCASE,
    LOWERCASE,
    SENTENCE
}

/**
 * Deterministic text casing transformations for the Edit Text popup.
 * Kept free of Android framework dependencies for fast JVM unit testing.
 */
object TextCaseFormatter {

    fun format(
        input: String,
        mode: TextCaseMode,
        locale: Locale = Locale.getDefault()
    ): String {
        if (input.isEmpty()) return input
        return when (mode) {
            TextCaseMode.UPPERCASE -> input.uppercase(locale)
            TextCaseMode.LOWERCASE -> input.lowercase(locale)
            TextCaseMode.SENTENCE -> toSentenceCase(input, locale)
        }
    }

    private fun toSentenceCase(input: String, locale: Locale): String {
        val lowered = input.lowercase(locale)
        val out = StringBuilder(lowered.length)
        var capitalizeNext = true
        var i = 0
        while (i < lowered.length) {
            val cp = lowered.codePointAt(i)
            val charCount = Character.charCount(cp)
            val chunk = lowered.substring(i, i + charCount)

            if (capitalizeNext) {
                when {
                    Character.isLetter(cp) -> {
                        out.append(chunk.uppercase(locale))
                        capitalizeNext = false
                    }
                    Character.isDigit(cp) -> {
                        out.append(chunk)
                        capitalizeNext = false
                    }
                    else -> {
                        out.append(chunk)
                    }
                }
            } else {
                out.append(chunk)
                if (cp == '.'.code || cp == '!'.code || cp == '?'.code || cp == '\n'.code || cp == '\r'.code) {
                    capitalizeNext = true
                }
            }
            i += charCount
        }
        return out.toString()
    }
}
