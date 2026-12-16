package com.ghadd.feature.vpn

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class FilterPauseTest {
    private class FakeTunnel(
        override var lockdown: Boolean = false,
    ) : PausableTunnel {
        val calls = mutableListOf<String>()
        var opens = true

        override fun close() {
            calls += "close"
        }

        override fun open(): Boolean {
            calls += "open"
            return opens
        }

        override fun passThrough(on: Boolean) {
            calls += "passThrough($on)"
        }
    }

    private val wallStart = 1_700_000_000_000L

    private class Harness(
        scope: TestScope,
        wallStart: Long,
        val tunnel: FakeTunnel = FakeTunnel(),
    ) {
        val changes = mutableListOf<Boolean>()
        val pause = FilterPause(scope.backgroundScope, { wallStart + scope.testScheduler.currentTime }, tunnel) { changes += it }
    }

    @Test
    fun `pause closes the tunnel and resume opens a new one`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            assertTrue(h.pause.paused)
            assertEquals(wallStart + 15.minutes.inWholeMilliseconds, h.pause.until)
            assertEquals(listOf("close"), h.tunnel.calls)
            h.pause.resume()
            assertFalse(h.pause.paused)
            assertNull(h.pause.until)
            assertEquals(listOf("close", "open"), h.tunnel.calls)
            assertEquals(listOf(true, true), h.changes)
        }

    @Test
    fun `a pause that outlived the process ends at its old end time`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pauseUntil(wallStart + 10.minutes.inWholeMilliseconds)
            assertEquals(wallStart + 10.minutes.inWholeMilliseconds, h.pause.until)
            advanceTimeBy(10.minutes.inWholeMilliseconds + 1)
            runCurrent()
            assertFalse(h.pause.paused)
            assertEquals(listOf("close", "open"), h.tunnel.calls)
        }

    @Test
    fun `the pause ends by itself when the time is up`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            advanceTimeBy(15.minutes.inWholeMilliseconds - 1)
            runCurrent()
            assertTrue(h.pause.paused)
            advanceTimeBy(2)
            runCurrent()
            assertFalse(h.pause.paused)
            assertEquals(listOf("close", "open"), h.tunnel.calls)
        }

    @Test
    fun `pausing again moves the end without closing twice`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            advanceTimeBy(10.minutes.inWholeMilliseconds)
            h.pause.pause(1.hours)
            assertEquals(wallStart + 10.minutes.inWholeMilliseconds + 1.hours.inWholeMilliseconds, h.pause.until)
            advanceTimeBy(30.minutes.inWholeMilliseconds)
            runCurrent()
            assertTrue("the first timer must not resume", h.pause.paused)
            assertEquals(listOf("close"), h.tunnel.calls)
        }

    @Test
    fun `a manual resume stops the timer`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            h.pause.resume()
            advanceTimeBy(1.hours.inWholeMilliseconds)
            runCurrent()
            assertEquals(listOf("close", "open"), h.tunnel.calls)
        }

    @Test
    fun `resume while filtering does nothing`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.resume()
            assertTrue(h.tunnel.calls.isEmpty())
            assertTrue(h.changes.isEmpty())
        }

    @Test
    fun `under lockdown the tunnel stays up and forwards unfiltered`() =
        runTest {
            val h = Harness(this, wallStart, FakeTunnel(lockdown = true))
            h.pause.pause(15.minutes)
            assertEquals(listOf("passThrough(true)"), h.tunnel.calls)
            h.pause.resume()
            assertEquals(listOf("passThrough(true)", "passThrough(false)"), h.tunnel.calls)
        }

    @Test
    fun `a tunnel that cannot come back is reported`() =
        runTest {
            val h = Harness(this, wallStart)
            h.tunnel.opens = false
            h.pause.pause(15.minutes)
            h.pause.resume()
            assertEquals(listOf(true, false), h.changes)
            assertFalse(h.pause.paused)
        }

    @Test
    fun `cancel forgets the pause and leaves the tunnel alone`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            h.pause.cancel()
            advanceTimeBy(1.hours.inWholeMilliseconds)
            runCurrent()
            assertFalse(h.pause.paused)
            assertEquals(listOf("close"), h.tunnel.calls)
        }

    @Test
    fun `a pause that ended in deep sleep ends at the next check`() =
        runTest {
            // Review 2026-12-16: delay() counts uptime only, so the pause outlived its end after sleep.
            var slept = 0L
            val tunnel = FakeTunnel()
            val changes = mutableListOf<Boolean>()
            val pause = FilterPause(backgroundScope, { wallStart + testScheduler.currentTime + slept }, tunnel) { changes += it }
            pause.pause(15.minutes)
            pause.checkEnd()
            assertTrue("not over yet", pause.paused)

            slept = 1.hours.inWholeMilliseconds
            runCurrent()
            assertTrue("the timer has not fired", pause.paused)
            pause.checkEnd()
            assertFalse(pause.paused)
            assertEquals(listOf("close", "open"), tunnel.calls)
            assertEquals(listOf(true, true), changes)

            pause.checkEnd()
            assertEquals("a second check does nothing", listOf("close", "open"), tunnel.calls)
        }

    @Test
    fun `a pause with no end runs no timer and ends only on resume`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(null)
            assertTrue(h.pause.paused)
            assertNull(h.pause.until)
            advanceTimeBy(48.hours.inWholeMilliseconds)
            runCurrent()
            h.pause.checkEnd()
            assertTrue("no end time, so it never ends by itself", h.pause.paused)
            assertEquals(listOf("close"), h.tunnel.calls)
            h.pause.resume()
            assertFalse(h.pause.paused)
            assertEquals(listOf("close", "open"), h.tunnel.calls)
        }

    @Test
    fun `a timed pause can become a pause with no end, and back`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pause(15.minutes)
            h.pause.pause(null)
            advanceTimeBy(1.hours.inWholeMilliseconds)
            runCurrent()
            assertTrue("the 15-minute timer is gone", h.pause.paused)
            h.pause.pause(30.minutes)
            assertEquals(wallStart + 1.hours.inWholeMilliseconds + 30.minutes.inWholeMilliseconds, h.pause.until)
            advanceTimeBy(30.minutes.inWholeMilliseconds + 1)
            runCurrent()
            assertFalse(h.pause.paused)
            assertEquals(listOf("close", "open"), h.tunnel.calls)
        }

    @Test
    fun `a pause with no end that outlived the process still has no end`() =
        runTest {
            val h = Harness(this, wallStart)
            h.pause.pauseUntil(FilterIntent.UNTIL_RESUMED)
            assertTrue(h.pause.paused)
            assertNull(h.pause.until)
            advanceTimeBy(48.hours.inWholeMilliseconds)
            runCurrent()
            assertTrue(h.pause.paused)
        }

    @Test
    fun `under lockdown a pause with no end forwards unfiltered until resume`() =
        runTest {
            val h = Harness(this, wallStart, FakeTunnel(lockdown = true))
            h.pause.pause(null)
            assertEquals(listOf("passThrough(true)"), h.tunnel.calls)
            h.pause.resume()
            assertEquals(listOf("passThrough(true)", "passThrough(false)"), h.tunnel.calls)
        }
}
