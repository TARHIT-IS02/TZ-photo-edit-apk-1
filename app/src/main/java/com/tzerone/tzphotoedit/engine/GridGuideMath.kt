package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.GridState
import kotlin.math.roundToInt

/**
 * Pure, framework-free math helpers for grid guide counts, axis operations, and position stepping.
 */
object GridGuideMath {

    const val MAX_GUIDE_COUNT = 500

    fun makeEqualGuides(count: Int): List<Float> {
        val c = count.coerceIn(0, MAX_GUIDE_COUNT)
        if (c <= 0) return emptyList()
        return (1..c).map { it.toFloat() / (c + 1) }
    }

    fun normalizeActiveGuide(
        grid: GridState,
        preferHorizontal: Boolean,
        currentIndex: Int
    ): Pair<Boolean, Int> {
        val primaryList = if (preferHorizontal) grid.hGuides else grid.vGuides
        if (currentIndex in primaryList.indices) {
            return preferHorizontal to currentIndex
        }
        return when {
            grid.hGuides.isNotEmpty() -> true to 0
            grid.vGuides.isNotEmpty() -> false to 0
            else -> preferHorizontal to -1
        }
    }

    fun applyAxisCount(
        grid: GridState,
        horizontal: Boolean,
        count: Int,
        preferHorizontal: Boolean,
        currentIndex: Int
    ): Triple<GridState, Boolean, Int> {
        val clamped = count.coerceIn(0, MAX_GUIDE_COUNT)
        val nextList = makeEqualGuides(clamped)
        val nextGrid = if (horizontal) {
            grid.copy(enabled = true, showGuides = true, hGuides = nextList)
        } else {
            grid.copy(enabled = true, showGuides = true, vGuides = nextList)
        }
        val nextPreferredAxis = if (nextList.isNotEmpty()) horizontal else preferHorizontal
        val candidateIdx = if (nextPreferredAxis == horizontal && nextList.isNotEmpty()) {
            currentIndex.coerceIn(0, nextList.lastIndex)
        } else {
            currentIndex
        }
        val (normHoriz, normIdx) = normalizeActiveGuide(nextGrid, nextPreferredAxis, candidateIdx)
        return Triple(nextGrid, normHoriz, normIdx)
    }

    fun applySymmetricPreset(
        grid: GridState,
        count: Int
    ): Triple<GridState, Boolean, Int> {
        val guides = makeEqualGuides(count)
        val nextGrid = grid.copy(
            enabled = true,
            showGuides = true,
            hGuides = guides,
            vGuides = guides
        )
        return if (guides.isNotEmpty()) {
            Triple(nextGrid, true, 0)
        } else {
            Triple(nextGrid, true, -1)
        }
    }

    fun clearAxis(
        grid: GridState,
        horizontal: Boolean,
        preferHorizontal: Boolean,
        currentIndex: Int
    ): Triple<GridState, Boolean, Int> {
        val nextGrid = if (horizontal) {
            grid.copy(hGuides = emptyList())
        } else {
            grid.copy(vGuides = emptyList())
        }
        val (normHoriz, normIdx) = normalizeActiveGuide(nextGrid, preferHorizontal, currentIndex)
        return Triple(nextGrid, normHoriz, normIdx)
    }

    fun updateGuidePositionPct(
        grid: GridState,
        horizontal: Boolean,
        index: Int,
        pct: Int
    ): GridState {
        val list = if (horizontal) grid.hGuides else grid.vGuides
        if (index !in list.indices) return grid
        val clampedPct = pct.coerceIn(1, 99)
        val norm = clampedPct / 100f
        val updated = list.toMutableList().apply { set(index, norm) }
        return if (horizontal) {
            grid.copy(hGuides = updated)
        } else {
            grid.copy(vGuides = updated)
        }
    }

    fun stepGuideSelection(
        grid: GridState,
        currentHorizontal: Boolean,
        currentIndex: Int,
        delta: Int
    ): Pair<Boolean, Int> {
        val all = ArrayList<Pair<Boolean, Int>>(grid.hGuides.size + grid.vGuides.size)
        for (i in grid.hGuides.indices) all.add(true to i)
        for (i in grid.vGuides.indices) all.add(false to i)
        if (all.isEmpty()) return currentHorizontal to -1
        val curPos = all.indexOfFirst { it.first == currentHorizontal && it.second == currentIndex }
        val base = if (curPos >= 0) curPos else 0
        val nextPos = ((base + delta) % all.size + all.size) % all.size
        return all[nextPos]
    }

    fun activeGuidePositionPct(
        grid: GridState,
        horizontal: Boolean,
        index: Int
    ): Int? {
        val list = if (horizontal) grid.hGuides else grid.vGuides
        val pos = list.getOrNull(index) ?: return null
        return (pos * 100f).roundToInt().coerceIn(1, 99)
    }
}
