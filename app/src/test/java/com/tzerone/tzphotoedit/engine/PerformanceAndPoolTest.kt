package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.render.ChromaKeyMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class PerformanceAndPoolTest {

    @Test
    fun cutoutUndoSnapshot_omitsPixelsWhenOnlyMaskChanged() {
        val w = 100
        val h = 100
        val mask = ByteArray(w * h)
        val baseMask = ByteArray(w * h)

        val maskOnly = CutoutEngine.CutoutUndoSnapshot(
            w = w,
            h = h,
            pixels = null,
            mask = mask,
            baseMask = baseMask,
            hasMask = true,
            hasImageChanges = false
        )
        val withPixels = CutoutEngine.CutoutUndoSnapshot(
            w = w,
            h = h,
            pixels = IntArray(w * h),
            mask = mask,
            baseMask = baseMask,
            hasMask = true,
            hasImageChanges = true
        )

        assertEquals(20_000L, maskOnly.estimatedBytes())
        assertEquals(60_000L, withPixels.estimatedBytes())
        assertTrue(maskOnly.estimatedBytes() < withPixels.estimatedBytes() / 2)
    }

    @Test
    fun cutoutMaskOperations_combineAndMagicWandCancelCleanly() {
        assertEquals(200, CutoutEngine.combineMaskValue(120, 200, CutoutEngine.SelectionOp.ADD))
        assertEquals(40, CutoutEngine.combineMaskValue(120, 80, CutoutEngine.SelectionOp.SUB))
        assertEquals(80, CutoutEngine.combineMaskValue(120, 80, CutoutEngine.SelectionOp.INT))
        assertEquals(40, CutoutEngine.combineMaskValue(120, 80, CutoutEngine.SelectionOp.EXC))

        val w = 8
        val h = 8
        val pixels = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        val existing = ByteArray(w * h)

        val cancelled = CutoutEngine.computeMagicWandMask(
            pixels = pixels,
            existingMask = existing,
            w = w,
            h = h,
            tapX = 2,
            tapY = 2,
            tolerance = 10,
            op = CutoutEngine.SelectionOp.NEW,
            isCancelled = { true }
        )
        assertNull(cancelled)

        val completed = CutoutEngine.computeMagicWandMask(
            pixels = pixels,
            existingMask = existing,
            w = w,
            h = h,
            tapX = 2,
            tapY = 2,
            tolerance = 10,
            op = CutoutEngine.SelectionOp.NEW,
            isCancelled = { false }
        )
        assertNotNull(completed)
        assertEquals(255, completed!![0].toInt() and 0xFF)
    }

    @Test
    fun renderCacheManager_submitLatestTaskConflatesAndCancelsStaleGenerations() {
        val slot = "test_slot_${System.nanoTime()}"
        val completedValues = mutableListOf<Int>()
        val startedLatch = CountDownLatch(1)
        val releaseFirstLatch = CountDownLatch(1)
        val firstFinishedLatch = CountDownLatch(1)
        val finishedLastLatch = CountDownLatch(1)
        val firstSawStale = AtomicInteger(0)

        RenderCacheManager.submitLatestTask(slot, invalidateOnDone = false) { isStale ->
            try {
                startedLatch.countDown()
                releaseFirstLatch.await(2, TimeUnit.SECONDS)
                if (isStale()) {
                    firstSawStale.set(1)
                    return@submitLatestTask
                }
                synchronized(completedValues) { completedValues.add(1) }
            } finally {
                firstFinishedLatch.countDown()
            }
        }

        assertTrue(startedLatch.await(2, TimeUnit.SECONDS))

        // Supersede while first task is blocked
        RenderCacheManager.submitLatestTask(slot, invalidateOnDone = false) { isStale ->
            if (!isStale()) {
                synchronized(completedValues) { completedValues.add(2) }
                finishedLastLatch.countDown()
            }
        }
        releaseFirstLatch.countDown()

        assertTrue(firstFinishedLatch.await(2, TimeUnit.SECONDS))
        assertTrue(finishedLastLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, firstSawStale.get())
        assertEquals(listOf(2), completedValues)

        val genBeforeCancel = RenderCacheManager.currentSlotGeneration(slot)
        val genAfterCancel = RenderCacheManager.cancelLatestTask(slot)
        assertTrue(genAfterCancel > genBeforeCancel)
    }

    @Test
    fun vsyncCoalescer_flushAndCancelPreventStaleEmissions() {
        val emitted = mutableListOf<Int>()
        val coalescer = RenderCacheManager.VsyncCoalescer<Int> { emitted.add(it) }

        // In headless JVM Looper.myLooper() is null, so post() flushes immediately,
        // while cancel() and flush() remain no-op safe when nothing is pending.
        coalescer.post(42)
        coalescer.flush()
        coalescer.cancel()
        assertEquals(listOf(42), emitted)
        assertFalse(emitted.isEmpty())
    }

    @Test
    fun chromaKeyMath_buildsCompactDeduplicatedPaletteUpToEight() {
        val colors = ChromaKeyMath.buildTargetColorArray(
            0xFF112233.toInt(),
            listOf(
                0xFF112233.toInt(),
                0xFF445566.toInt(),
                0xFF778899.toInt()
            )
        )
        assertEquals(3, colors.size)
        assertEquals(0xFF112233.toInt(), colors[0])
        assertEquals(0xFF445566.toInt(), colors[1])
        assertEquals(0xFF778899.toInt(), colors[2])
    }
}
