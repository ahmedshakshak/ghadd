package com.ghadd.feature.vpn

import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class DnsActivityLogTest {
    private fun event(i: Int) = DnsEvent(i.toLong(), "n$i.example", 1, DecisionKind.BLOCK, "list", "adult")

    @Test
    fun keepsTheNewestEventsFirst() {
        val log = DnsActivityLog(capacity = 3)
        (1..2).forEach { log.record(event(it)) }
        assertEquals(listOf(2L, 1L), log.snapshot().map { it.timestampMillis })
        (3..5).forEach { log.record(event(it)) }
        assertEquals(listOf(5L, 4L, 3L), log.snapshot().map { it.timestampMillis })
    }

    @Test
    fun versionChangesOnRecordAndClear() {
        val log = DnsActivityLog(capacity = 3)
        val start = log.version.value
        log.record(event(1))
        val afterRecord = log.version.value
        assertNotEquals(start, afterRecord)
        log.clear()
        assertNotEquals(afterRecord, log.version.value)
        assertEquals(emptyList<DnsEvent>(), log.snapshot())
    }

    @Test
    fun switchingRecordingOffClearsAndStopsRecording() {
        val log = DnsActivityLog(capacity = 3)
        log.record(event(1))
        val before = log.version.value
        log.setRecording(false)
        assertFalse(log.recording)
        assertEquals(emptyList<DnsEvent>(), log.snapshot())
        assertNotEquals(before, log.version.value)
        log.record(event(2))
        assertEquals(emptyList<DnsEvent>(), log.snapshot())
    }

    @Test
    fun switchingRecordingBackOnRecordsFromThen() {
        val log = DnsActivityLog(capacity = 3, recording = false)
        log.record(event(1))
        log.setRecording(true)
        assertTrue(log.recording)
        log.record(event(2))
        assertEquals(listOf(2L), log.snapshot().map { it.timestampMillis })
    }

    @Test
    fun leavesOutReverseLookups() {
        val log = DnsActivityLog(capacity = 10)
        listOf("4.3.2.1.in-addr.arpa", "1.0.0.0.ip6.arpa.", "B.A.IP6.ARPA", "in-addr.arpa").forEach {
            log.record(DnsEvent(1, it, 12, DecisionKind.FORWARD, null, null))
        }
        log.record(DnsEvent(2, "arpa.example", 1, DecisionKind.FORWARD, null, null))
        log.record(DnsEvent(3, "in-addr.arpa.example", 1, DecisionKind.BLOCK, "list", "adult"))
        assertEquals(listOf("in-addr.arpa.example", "arpa.example"), log.snapshot().map { it.queryName })
    }

    @Test
    fun defaultCapacityIs500() {
        val log = DnsActivityLog()
        (1..600).forEach { log.record(event(it)) }
        assertEquals(500, log.snapshot().size)
        assertEquals(600L, log.snapshot().first().timestampMillis)
        assertEquals(101L, log.snapshot().last().timestampMillis)
    }

    @Test
    fun recordsFromManyThreads() {
        val log = DnsActivityLog(capacity = 1_000)
        val threads = (0 until 4).map { t -> thread { repeat(200) { log.record(event(t * 1_000 + it)) } } }
        threads.forEach { it.join() }
        assertEquals(800, log.snapshot().size)
    }
}
