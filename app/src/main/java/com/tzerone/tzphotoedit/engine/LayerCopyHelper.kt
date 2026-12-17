package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.CanvasLayer

object LayerCopyHelper {

    private val trailingCopyRegex = Regex("""^(.*?)\s+Copy(?:\s+(\d+))?$""")

    fun nextCopyName(sourceName: String): String {
        val trimmed = sourceName.trim().ifEmpty { "Layer" }
        val match = trailingCopyRegex.matchEntire(trimmed)
        return if (match != null) {
            val base = match.groupValues[1].trim().ifEmpty { "Layer" }
            val num = match.groupValues[2].toIntOrNull() ?: 1
            "$base Copy ${num + 1}"
        } else {
            "$trimmed Copy"
        }
    }

    fun duplicateAsUnlocked(
        source: CanvasLayer,
        newId: String,
        offsetX: Float,
        offsetY: Float,
        maxCenterX: Float? = null,
        maxCenterY: Float? = null
    ): CanvasLayer {
        val rawX = source.x + offsetX
        val rawY = source.y + offsetY
        val nextX = if (maxCenterX != null) rawX.coerceAtMost(maxCenterX) else rawX
        val nextY = if (maxCenterY != null) rawY.coerceAtMost(maxCenterY) else rawY
        return source.copyBase(
            id = newId,
            name = nextCopyName(source.name),
            x = nextX,
            y = nextY,
            locked = false,
            linkGroupId = null
        )
    }
}
