package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 0060: one peek at a covered ad on Android 11 to 13, as plain steps. */
class AdPeekSequenceTest {
    /** Records each step. Frames take [frameMillis] to reach the screen; Android answers after [answerMillis]. */
    private class FakeSteps(
        val scope: TestScope,
        val frameMillis: Long = 16,
        val answerMillis: Long = 30,
        val result: CaptureResult = CaptureResult.CAPTURED,
    ) : PeekSteps {
        val log = ArrayList<String>()
        var hidden = false
        var answer: CompletableDeferred<Unit>? = null

        private var hiddenAt = 0L
        private var restoredAt = 0L

        override fun hide() {
            hidden = true
            hiddenAt = scope.currentTime
            log.add("hide")
        }

        override fun restore() {
            if (!hidden) return
            hidden = false
            restoredAt = scope.currentTime
            log.add("restore")
        }

        override suspend fun awaitHidden(): Long = shown(hiddenAt, "hidden on screen")

        override suspend fun awaitRestored(): Long = shown(restoredAt, "restored on screen")

        /** The frame drawn at [drawnAt] reaches the screen [frameMillis] later. */
        private suspend fun shown(
            drawnAt: Long,
            what: String,
        ): Long {
            val at = drawnAt + frameMillis
            delay((at - scope.currentTime).coerceAtLeast(0))
            log.add(what)
            return at * 1_000_000L
        }

        override suspend fun screenshot(
            frame: PixelFrame,
            onRequested: () -> Unit,
            onAnswered: () -> Unit,
        ): CaptureResult {
            log.add("request")
            onRequested()
            answer?.await() ?: delay(answerMillis)
            log.add("answer")
            onAnswered()
            frame.reset(10, 10)
            return result
        }

        override fun nanos(): Long = scope.currentTime * 1_000_000L
    }

    private val frame = PixelFrame()

    @Test
    fun `hide, wait for the frame, request, restore at the request, then check`() =
        runTest {
            val steps = FakeSteps(this)
            var checked = false
            val shot =
                AdPeekSequence.run(steps, frame, restoreEarly = true) {
                    checked = true
                    false
                }
            assertEquals(listOf("hide", "hidden on screen", "request", "restore", "answer", "restored on screen"), steps.log)
            assertTrue("the frame is checked for the cover", checked)
            assertTrue(shot.usable)
            assertTrue(shot.restoredEarly)
            assertEquals(30L, shot.screenshotMillis)
            assertEquals("from the hidden frame to the restored one", 16L, shot.uncoveredMillis)
        }

    @Test
    fun `after a failed peek the cover comes back when android answers`() =
        runTest {
            val steps = FakeSteps(this)
            val shot = AdPeekSequence.run(steps, frame, restoreEarly = false) { false }
            assertEquals(listOf("hide", "hidden on screen", "request", "answer", "restore", "restored on screen"), steps.log)
            assertFalse(shot.restoredEarly)
            assertEquals(46L, shot.uncoveredMillis)
        }

    @Test
    fun `the cover in the frame means the peek failed`() =
        runTest {
            val shot = AdPeekSequence.run(FakeSteps(this), frame, restoreEarly = true) { true }
            assertTrue(shot.coverInFrame)
            assertFalse(shot.usable)
        }

    @Test
    fun `a refused screenshot is not checked, and fails`() =
        runTest {
            var checked = false
            val shot =
                AdPeekSequence.run(FakeSteps(this, result = CaptureResult.RATE_LIMITED), frame, restoreEarly = true) {
                    checked = true
                    false
                }
            assertFalse(checked)
            assertFalse(shot.usable)
            assertFalse(shot.coverInFrame)
        }

    @Test
    fun `the cover comes back after half a second even when android never answers`() =
        runTest {
            val steps = FakeSteps(this).apply { answer = CompletableDeferred() }
            val job = launch { AdPeekSequence.run(steps, frame, restoreEarly = false) { false } }
            advanceTimeBy(AdPeekSequence.MAX_UNCOVERED_MILLIS - 1)
            assertTrue(steps.hidden)
            advanceTimeBy(2)
            assertFalse(steps.hidden)
            steps.answer!!.complete(Unit)
            runCurrent()
            job.join()
            assertEquals("restored once", 1, steps.log.count { it == "restore" })
        }

    @Test
    fun `a peek that is cancelled still brings the cover back`() =
        runTest {
            val steps = FakeSteps(this).apply { answer = CompletableDeferred() }
            val job = launch { AdPeekSequence.run(steps, frame, restoreEarly = false) { false } }
            advanceTimeBy(100)
            assertTrue(steps.hidden)
            job.cancel()
            runCurrent()
            assertFalse(steps.hidden)
        }

    @Test
    fun `one call is one peek, with one request and no retry`() =
        runTest {
            val steps = FakeSteps(this)
            AdPeekSequence.run(steps, frame, restoreEarly = true) { true }
            assertEquals(1, steps.log.count { it == "request" })
        }

    @Test
    fun `unknown frame times give no uncovered time`() =
        runTest {
            val steps =
                object : PeekSteps by FakeSteps(this) {
                    override suspend fun awaitHidden(): Long? = null
                }
            assertNull(AdPeekSequence.run(steps, frame, restoreEarly = true) { false }.uncoveredMillis)
        }

    @Test
    fun `the cover shows when most of the area is its slate`() {
        val cover = BoundingBox(0f, 100f, 1000f, 2100f)
        val slate = framed(OverlayRenderer.COVER_COLOR)
        assertTrue(CoverInFrame.shows(slate, cover))
        // A label and an icon in the middle take a few samples.
        for (y in 450 until 550) for (x in 150 until 350) slate.pixels[y * 500 + x] = 0xFFD5DED9.toInt()
        assertTrue(CoverInFrame.shows(slate, cover))
        // A screenshot can shift the colour a little.
        assertTrue(CoverInFrame.shows(framed(0xFF434F4B.toInt()), cover))
        assertFalse(CoverInFrame.shows(framed(0xFF202020.toInt()), cover))
        assertFalse(CoverInFrame.shows(framed(0xFFF4A261.toInt()), cover))
    }

    @Test
    fun `holes in the cover are not sampled`() {
        val cover = BoundingBox(0f, 100f, 1000f, 2100f)
        val frame = framed(0xFFF4A261.toInt())
        // Only the upper half shows the slate; the lower half is a hole (the ad's X, or the open edges).
        for (y in 0 until 550) for (x in 0 until 500) frame.pixels[y * 500 + x] = OverlayRenderer.COVER_COLOR
        assertFalse(CoverInFrame.shows(frame, cover))
        assertTrue(CoverInFrame.shows(frame, cover, listOf(BoundingBox(0f, 1100f, 1000f, 2100f))))
    }

    /** A 500 x 1100 frame of a 1000 x 2200 screen, filled with [color]. */
    private fun framed(color: Int): PixelFrame =
        PixelFrame().apply {
            reset(500, 1100, screenScale = 2f)
            pixels.fill(color)
        }
}
