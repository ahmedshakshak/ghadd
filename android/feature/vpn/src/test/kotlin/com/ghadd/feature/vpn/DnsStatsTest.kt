package com.ghadd.feature.vpn

import com.ghadd.core.dns.RefusalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsStatsTest {
    private var nanos = 0L
    private var logging = false
    private val lines = mutableListOf<String>()
    private val stats = DnsStats({ nanos }, { logging }, { lines += it })

    @Test
    fun summarizesUpstreamTimesAndWinners() {
        assertNull(stats.summary().upstreamP50Millis)
        for (ms in 1L..100L) stats.onUpstreamAnswer(ms, primary = ms % 10 != 0L, hedged = ms > 90)
        stats.onUpstreamFailure(hedged = true)
        val summary = stats.summary()
        assertEquals(100, summary.upstreamSamples)
        assertEquals(50L, summary.upstreamP50Millis)
        assertEquals(95L, summary.upstreamP95Millis)
        assertEquals(90, summary.primaryWins)
        assertEquals(10, summary.secondaryWins)
        assertEquals(11, summary.hedged)
        assertEquals(1, summary.upstreamFailures)
    }

    @Test
    fun keepsTheInFlightPeakAndCountsRefusals() {
        stats.onInFlight(3)
        stats.onInFlight(7)
        stats.onInFlight(2)
        stats.onRefusal(RefusalKind.TCP_RESET)
        stats.onRefusal(RefusalKind.PORT_UNREACHABLE)
        stats.onRefusal(RefusalKind.PORT_UNREACHABLE)
        val summary = stats.summary()
        assertEquals(7, summary.inFlightPeak)
        assertEquals(1, summary.tcpResets)
        assertEquals(2, summary.portUnreachable)
    }

    @Test
    fun logsAtMostOneLineAMinuteAndOnlyInDebugMode() {
        stats.onQuery()
        assertTrue(lines.isEmpty())
        logging = true
        stats.onAnswer(AnswerSource.CACHE)
        stats.onQuery()
        stats.onQuery()
        assertEquals(1, lines.size)
        assertTrue(lines.single(), lines.single().startsWith("dns queries=2 local=0 cache=1 "))
        nanos += DnsStats.LOG_EVERY_NANOS
        stats.onQuery()
        assertEquals(2, lines.size)
        assertFalse("never names", lines.any { "." in it.substringAfter("dns ") })
    }

    @Test
    fun limiterAllowsABurstThenARate() {
        val limiter = RefusalLimiter(burst = 3, perSecond = 2) { nanos }
        repeat(3) { assertTrue(limiter.tryTake()) }
        assertFalse(limiter.tryTake())
        nanos += 500_000_000
        assertTrue(limiter.tryTake())
        assertFalse(limiter.tryTake())
        nanos += 60_000_000_000
        repeat(3) { assertTrue(limiter.tryTake()) }
        assertFalse(limiter.tryTake())
    }
}
