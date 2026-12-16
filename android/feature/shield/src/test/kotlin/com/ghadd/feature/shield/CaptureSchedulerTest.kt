package com.ghadd.feature.shield

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureSchedulerTest {
    private class Recorder(
        val scope: TestScope,
        val workMillis: Long = 0,
        val outcomes: ArrayDeque<CaptureOutcome> = ArrayDeque(),
    ) {
        val times = ArrayList<Long>()

        suspend fun capture(): CaptureOutcome {
            times.add(scope.testScheduler.currentTime)
            if (workMillis > 0) delay(workMillis)
            return outcomes.removeFirstOrNull() ?: CaptureOutcome.DONE
        }
    }

    private fun TestScope.scheduler(recorder: Recorder) = CaptureScheduler(this, { testScheduler.currentTime }, capture = recorder::capture)

    @Test
    fun `no change, no capture`() =
        runTest {
            val recorder = Recorder(this)
            scheduler(recorder)
            advanceTimeBy(10_000)
            assertTrue(recorder.times.isEmpty())
        }

    @Test
    fun `one change is captured after the debounce`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged()
            advanceUntilIdle()
            assertEquals(listOf(CaptureScheduler.DEBOUNCE_MILLIS), recorder.times)
            assertTrue(scheduler.isIdle)
        }

    /** Item 25: debug logs say when an event waits for a running capture or for the rate limit. */
    @Test
    fun `it tells when a capture runs and when the next one must wait`() =
        runTest {
            val recorder = Recorder(this, workMillis = 100)
            val scheduler = scheduler(recorder)
            assertTrue(!scheduler.capturing && !scheduler.rateLimited)
            scheduler.onScreenChanged()
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 50)
            assertTrue(scheduler.capturing)
            advanceTimeBy(100)
            assertTrue(!scheduler.capturing && scheduler.rateLimited)
            advanceTimeBy(CaptureScheduler.MIN_INTERVAL_MILLIS)
            assertTrue(!scheduler.rateLimited)
            scheduler.onScreenChanged()
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 50)
            scheduler.stop()
            assertTrue("a stopped capture is not running", !scheduler.capturing)
        }

    /** Item 15c: while a DNS ad hint is fresh, a change is captured at once, still within the rate limit. */
    @Test
    fun `an urgent change skips the debounce but not the rate limit`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged(urgent = true)
            advanceUntilIdle()
            assertEquals(listOf(0L), recorder.times)
            scheduler.onScreenChanged(urgent = true)
            advanceUntilIdle()
            assertEquals(listOf(0L, CaptureScheduler.MIN_INTERVAL_MILLIS), recorder.times)
            advanceTimeBy(1_000)
            val start = testScheduler.currentTime
            scheduler.onScreenChanged()
            advanceUntilIdle()
            assertEquals("a plain change waits for the debounce again", start + CaptureScheduler.DEBOUNCE_MILLIS, recorder.times.last())
        }

    @Test
    fun `motion owes one settle capture after the last scroll event`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            // A short fling: events every 20 ms for 100 ms, then nothing while it coasts.
            repeat(5) {
                scheduler.onScreenChanged(settle = true)
                advanceTimeBy(20)
            }
            advanceUntilIdle()
            val last = 80L
            assertEquals(
                listOf(
                    last + CaptureScheduler.DEBOUNCE_MILLIS,
                    last + CaptureScheduler.DEBOUNCE_MILLIS + CaptureScheduler.MIN_INTERVAL_MILLIS,
                ),
                recorder.times,
            )
            assertTrue(recorder.times.last() >= last + CaptureScheduler.SETTLE_MILLIS)
            assertTrue(scheduler.isIdle)
        }

    @Test
    fun `a capture that already started after the settle time owes nothing more`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged(settle = true)
            advanceTimeBy(CaptureScheduler.SETTLE_MILLIS + 50)
            // A plain change later: its capture starts after the settle time.
            scheduler.onScreenChanged()
            advanceUntilIdle()
            assertEquals(2, recorder.times.size)
            assertEquals(CaptureScheduler.SETTLE_MILLIS + 50 + CaptureScheduler.DEBOUNCE_MILLIS, recorder.times.last())
        }

    @Test
    fun `a burst collapses into one capture after it ends`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            repeat(4) {
                scheduler.onScreenChanged()
                advanceTimeBy(20)
            }
            advanceUntilIdle()
            assertEquals(listOf(60 + CaptureScheduler.DEBOUNCE_MILLIS), recorder.times)
        }

    @Test
    fun `continuous scrolling is captured at most 3 times a second, and once after it stops`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            val job =
                launch {
                    repeat(188) {
                        scheduler.onScreenChanged()
                        delay(16)
                    }
                }
            advanceTimeBy(3_000)
            job.join()
            advanceUntilIdle()
            val times = recorder.times
            assertTrue("captures: $times", times.size in 9..11)
            times.zipWithNext().forEach { (a, b) -> assertTrue("$a then $b", b - a >= CaptureScheduler.MIN_INTERVAL_MILLIS) }
            assertTrue("first capture waits at most maxWait", times.first() <= CaptureScheduler.MAX_WAIT_MILLIS)
            // While it scrolls, captures come as often as Android allows.
            times.dropLast(1).zipWithNext().forEach { (a, b) -> assertEquals(CaptureScheduler.MIN_INTERVAL_MILLIS, b - a) }
            assertTrue("last capture follows the last change", times.last() >= 187 * 16)
        }

    @Test
    fun `changes during a capture lead to exactly one more`() =
        runTest {
            val recorder = Recorder(this, workMillis = 500)
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged()
            advanceTimeBy(CaptureScheduler.DEBOUNCE_MILLIS + 100)
            runCurrent()
            repeat(5) {
                scheduler.onScreenChanged()
                advanceTimeBy(10)
            }
            advanceUntilIdle()
            assertEquals(2, recorder.times.size)
            assertTrue(recorder.times[1] >= recorder.times[0] + 500)
        }

    @Test
    fun `a refused capture is retried after the interval`() =
        runTest {
            val recorder = Recorder(this, outcomes = ArrayDeque(listOf(CaptureOutcome.RETRY)))
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged()
            advanceUntilIdle()
            assertEquals(2, recorder.times.size)
            assertEquals(CaptureScheduler.MIN_INTERVAL_MILLIS, recorder.times[1] - recorder.times[0])
        }

    @Test
    fun `stop drops pending work`() =
        runTest {
            val recorder = Recorder(this)
            val scheduler = scheduler(recorder)
            scheduler.onScreenChanged()
            advanceTimeBy(10)
            scheduler.stop()
            advanceUntilIdle()
            assertTrue(recorder.times.isEmpty())
            assertTrue(scheduler.isIdle)
        }
}
