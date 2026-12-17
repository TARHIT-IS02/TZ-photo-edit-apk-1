package com.tzerone.tzphotoedit.engine

/**
 * Splits a single line of text into contiguous non-emoji text runs (preserving ligatures,
 * kerning, and complex script shaping such as Bengali/Arabic) and potential emoji/symbol runs.
 */
object TextVectorRunSplitter {

    data class Segment(
        val text: String,
        val isPotentialEmoji: Boolean
    )

    fun isEmojiOrSymbolCodePoint(cp: Int): Boolean {
        return cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp == 0x200D ||
            cp == 0xFE0F ||
            cp == 0xFE0E ||
            cp == 0x20E3 ||
            cp in 0x1F3FB..0x1F3FF ||
            cp in 0xE0020..0xE007F
    }

    fun isForcedColorEmojiCodePoint(cp: Int): Boolean {
        return cp in 0x1F000..0x1FAFF ||
            cp == 0xFE0F ||
            cp == 0x20E3 ||
            cp in 0x1F3FB..0x1F3FF ||
            cp == 0x200D ||
            cp in 0xE0020..0xE007F
    }

    fun containsForcedColorEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (isForcedColorEmojiCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    fun hasPotentialEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = Character.codePointAt(text, i)
            if (isEmojiOrSymbolCodePoint(cp)) return true
            i += Character.charCount(cp)
        }
        return false
    }

    fun splitLineSegments(line: String): List<Segment> {
        if (line.isEmpty()) return emptyList()
        if (!hasPotentialEmoji(line)) return listOf(Segment(line, isPotentialEmoji = false))

        val out = ArrayList<Segment>(4)
        val buf = StringBuilder()
        var currentEmoji: Boolean? = null
        var i = 0
        while (i < line.length) {
            val cp = Character.codePointAt(line, i)
            val cc = Character.charCount(cp)
            val nextIdx = i + cc
            val nextCp = if (nextIdx < line.length) Character.codePointAt(line, nextIdx) else -1
            val isKeycapBase = (cp in '0'.code..'9'.code || cp == '#'.code || cp == '*'.code) &&
                (nextCp == 0xFE0F || nextCp == 0x20E3)
            val segIsEmoji = isKeycapBase || isEmojiOrSymbolCodePoint(cp)

            if (currentEmoji != null && currentEmoji != segIsEmoji && buf.isNotEmpty()) {
                out.add(Segment(buf.toString(), isPotentialEmoji = currentEmoji))
                buf.setLength(0)
            }
            currentEmoji = segIsEmoji
            buf.append(line, i, nextIdx)
            i = nextIdx
        }
        if (buf.isNotEmpty() && currentEmoji != null) {
            out.add(Segment(buf.toString(), isPotentialEmoji = currentEmoji))
        }
        return out
    }
}
