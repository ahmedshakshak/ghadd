package com.ghadd.feature.vpn

import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.DnsRcode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class TunnelLoopTest {
    /** Packets go in through [incoming]; an empty array closes the device. */
    private class FakeDevice : PacketDevice {
        val incoming = LinkedBlockingQueue<ByteArray>()
        val outgoing = LinkedBlockingQueue<ByteArray>()

        override fun read(buffer: ByteArray): Int {
            val packet = incoming.take()
            if (packet.isEmpty()) return -1
            packet.copyInto(buffer)
            return packet.size
        }

        override fun write(packet: ByteArray) {
            outgoing.put(packet)
        }

        fun next() = requireNotNull(outgoing.poll(5, TimeUnit.SECONDS)) { "no reply" }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val device = FakeDevice()
    private val events = CopyOnWriteArrayList<DnsEvent>()

    @After
    fun tearDown() = scope.cancel()

    private var now = 0L
    private val stats = DnsStats()

    private fun start(
        upstream: DnsUpstream,
        maxInFlight: Int = 8,
    ): Thread {
        val handler =
            DnsQueryHandler(
                FilterHolder(TestDns.snapshot()),
                upstream,
                AnswerCache(clock = { now }),
                { events += it },
                { now },
                stats = stats,
            )
        val loop = TunnelLoop(device, handler, scope, maxInFlight, stats)
        return thread { loop.run() }
    }

    /** An upstream that holds every query until [gate] opens, and counts arrivals in [arrived]. */
    private fun gated(
        gate: CompletableDeferred<Unit>,
        arrived: CountDownLatch = CountDownLatch(0),
    ) = object : DnsUpstream {
        override suspend fun exchange(query: ByteArray): ByteArray {
            arrived.countDown()
            gate.await()
            return FakeUpstream().exchange(query)
        }
    }

    @Test
    fun answersBlocksAndForwardsThenStopsWhenTheDeviceCloses() {
        val runner = start(FakeUpstream())
        device.incoming.put(TestDns.query("bad.com", id = 1))
        assertEquals(1, TestDns.reply(device.next()).id)
        device.incoming.put(TestDns.query("example.org", id = 2))
        val forwarded = TestDns.reply(device.next())
        assertEquals(2, forwarded.id)
        assertEquals(DnsRcode.NOERROR, forwarded.rcode)
        device.incoming.put(ByteArray(0))
        runner.join(5_000)
        assertTrue(!runner.isAlive)
        assertEquals(listOf(DecisionKind.BLOCK, DecisionKind.FORWARD), events.map { it.kind })
    }

    @Test
    fun slowUpstreamDoesNotHoldBackLocalAnswers() {
        val gate = CompletableDeferred<Unit>()
        start(gated(gate))
        device.incoming.put(TestDns.query("example.org", id = 1))
        device.incoming.put(TestDns.query("bad.com", id = 2))
        assertEquals(2, TestDns.reply(device.next()).id)
        gate.complete(Unit)
        assertEquals(1, TestDns.reply(device.next()).id)
        device.incoming.put(ByteArray(0))
    }

    @Test
    fun queriesBeyondTheInFlightBoundGetServfailAtOnce() {
        val gate = CompletableDeferred<Unit>()
        start(gated(gate), maxInFlight = 1)
        device.incoming.put(TestDns.query("one.example", id = 1))
        device.incoming.put(TestDns.query("two.example", id = 2))
        val shed = TestDns.reply(device.next())
        assertEquals(2, shed.id)
        assertEquals(DnsRcode.SERVFAIL, shed.rcode)
        gate.complete(Unit)
        assertEquals(DnsRcode.NOERROR, TestDns.reply(device.next()).rcode)
        device.incoming.put(ByteArray(0))
    }

    @Test
    fun queriesInFlightRunTogetherAndThePeakIsCounted() {
        val gate = CompletableDeferred<Unit>()
        val arrived = CountDownLatch(3)
        start(gated(gate, arrived))
        for (id in 1..3) device.incoming.put(TestDns.query("q$id.example", id = id))
        assertTrue("all three reach the upstream before any answer", arrived.await(5, TimeUnit.SECONDS))
        assertEquals(3, stats.summary().inFlightPeak)
        gate.complete(Unit)
        assertEquals(setOf(1, 2, 3), (1..3).map { TestDns.reply(device.next()).id }.toSet())
        device.incoming.put(ByteArray(0))
    }

    @Test
    fun aStaleAnswerGoesOutAtOnceAndIsRefreshedInTheBackground() {
        val upstream = FakeUpstream { TestDns.answer(it, ttl = 10) }
        start(upstream)
        device.incoming.put(TestDns.query("example.org", id = 1))
        assertEquals(
            10L,
            TestDns
                .reply(device.next())
                .answers
                .single()
                .ttl,
        )
        now = 11_000
        device.incoming.put(TestDns.query("example.org", id = 2))
        val stale = TestDns.reply(device.next())
        assertEquals(2, stale.id)
        assertEquals(AnswerCache.STALE_TTL_SECONDS, stale.answers.single().ttl)
        val deadline = System.nanoTime() + 5_000_000_000
        while (upstream.queries.size < 2 && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(2, upstream.queries.size)
        assertEquals(1, stats.summary().refreshes)
        device.incoming.put(ByteArray(0))
    }

    @Test
    fun badPacketsAreSkipped() {
        start(FakeUpstream())
        device.incoming.put(byteArrayOf(0x60, 1, 2))
        device.incoming.put(TestDns.query("bad.com", id = 9))
        assertEquals(9, TestDns.reply(device.next()).id)
        device.incoming.put(ByteArray(0))
    }

    @Test
    fun aFailedAnswerIsLoggedAndTheScopeKeepsWorking() {
        // Review 2026-12-16: the tunnel scope had no handler, so one bad answer killed the process.
        val errors = CopyOnWriteArrayList<Throwable>()
        val safe = TunnelLoop.newScope(Dispatchers.IO) { errors += it }
        try {
            runBlocking {
                safe.launch { throw IllegalStateException("bug") }.join()
                assertEquals(1, errors.size)
                val next = CompletableDeferred<Int>()
                safe.launch { next.complete(42) }
                assertEquals(42, next.await())
            }
        } finally {
            safe.cancel()
        }
    }
}
