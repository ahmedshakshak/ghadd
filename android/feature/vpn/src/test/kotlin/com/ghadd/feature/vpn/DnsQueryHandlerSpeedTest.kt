package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblWriter
import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.IpVersion
import com.ghadd.core.dns.PacketCodec
import com.ghadd.core.dns.RecordData
import com.ghadd.core.dns.UdpPacket
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Item 26: refusals for routed resolver IPs, serve stale, and the speed counts. */
class DnsQueryHandlerSpeedTest {
    private var now = 1_000_000L
    private var nanos = 0L
    private val upstream = FakeUpstream()
    private val events = mutableListOf<DnsEvent>()
    private val holder = FilterHolder(TestDns.snapshot())
    private val cache = AnswerCache(clock = { now })
    private val stats = DnsStats()
    private val handler =
        DnsQueryHandler(holder, upstream, cache, { events += it }, { now }, stats = stats, refusals = RefusalLimiter(2, 1) { nanos })

    private val cloudflare = byteArrayOf(1, 1, 1, 1)

    private fun step(packet: ByteArray) = handler.handle(packet, packet.size)

    private fun ask(packet: ByteArray): DnsMessage =
        when (val step = step(packet)) {
            is Step.Reply -> TestDns.reply(step.packet)
            is Step.Pending -> TestDns.reply(runBlocking { handler.resolve(step) })
            Step.Drop -> error("dropped")
        }

    /** A TCP SYN from the tunnel to 1.1.1.1:443. */
    private fun syn(): ByteArray {
        val tcp = ByteArray(20)
        tcp[0] = (50_000 ushr 8).toByte()
        tcp[1] = 50_000.toByte()
        tcp[3] = 443.toByte()
        tcp[2] = (443 ushr 8).toByte()
        tcp[7] = 9
        tcp[12] = 0x50
        tcp[13] = 0x02
        val ip = ByteArray(20)
        ip[0] = 0x45
        ip[3] = 40
        ip[8] = 64
        ip[9] = 6
        TestDns.client.copyInto(ip, 12)
        cloudflare.copyInto(ip, 16)
        return ip + tcp
    }

    private fun udpTo(
        destination: ByteArray,
        port: Int,
        payload: ByteArray,
    ) = PacketCodec.build(UdpPacket(IpVersion.V4, TestDns.client, destination, TestDns.CLIENT_PORT, port, payload))

    @Test
    fun aSynToARoutedResolverGetsAResetAtOnce() {
        val reply = (step(syn()) as Step.Reply).packet
        assertEquals(6, reply[9].toInt())
        assertArrayEquals(cloudflare, reply.copyOfRange(12, 16))
        assertArrayEquals(TestDns.client, reply.copyOfRange(16, 20))
        // RST|ACK, acknowledging the SYN: seq 9 + 1.
        assertEquals(0x14, reply[33].toInt())
        assertEquals(10, reply[31].toInt())
        assertEquals(1, stats.summary().tcpResets)
        assertTrue(events.isEmpty())
    }

    @Test
    fun udpToARoutedResolverOffPort53GetsPortUnreachable() {
        val reply = (step(udpTo(cloudflare, 443, ByteArray(40))) as Step.Reply).packet
        assertEquals(1, reply[9].toInt())
        assertEquals(3, reply[20].toInt())
        assertEquals(3, reply[21].toInt())
        assertEquals(1, stats.summary().portUnreachable)
    }

    @Test
    fun plainDnsToARoutedResolverIsStillAnsweredAndFiltered() {
        val step = step(udpTo(cloudflare, 53, TestDns.message("bad.com").toByteArray())) as Step.Reply
        val udp = (PacketCodec.parse(step.packet) as com.ghadd.core.dns.PacketParseResult.Udp).packet
        assertArrayEquals(cloudflare, udp.sourceAddress)
        val reply = requireNotNull(DnsMessage.parse(udp.payload))
        assertEquals(RecordData.A(TestDns.ipv4("0.0.0.0")), reply.answers.single().data)
        assertEquals(0, stats.summary().portUnreachable)
    }

    @Test
    fun refusalsAreRateLimited() {
        assertTrue(step(syn()) is Step.Reply)
        assertTrue(step(syn()) is Step.Reply)
        assertEquals(Step.Drop, step(syn()))
        nanos += 1_000_000_000
        assertTrue(step(syn()) is Step.Reply)
        val summary = stats.summary()
        assertEquals(3, summary.tcpResets)
        assertEquals(1, summary.refusalsHeldBack)
    }

    @Test
    fun anExpiredAnswerIsServedStaleAndRefreshedOnce() {
        upstream.respond = { TestDns.answer(it, 60, "203.0.113.1") }
        ask(TestDns.query("example.org", id = 1))
        now += 61_000

        val first = step(TestDns.query("example.org", id = 2)) as Step.Reply
        val stale = TestDns.reply(first.packet)
        assertEquals(2, stale.id)
        assertEquals(AnswerCache.STALE_TTL_SECONDS, stale.answers.single().ttl)
        assertEquals(RecordData.A(TestDns.ipv4("203.0.113.1")), stale.answers.single().data)
        val refresh = requireNotNull(first.refresh)
        assertEquals(DnsQuestion("example.org", DnsType.A), refresh.question)

        // Within 30 s a second stale hit asks for no second refresh.
        assertNull((step(TestDns.query("example.org", id = 3)) as Step.Reply).refresh)

        upstream.respond = { TestDns.answer(it, 60, "203.0.113.2") }
        runBlocking { handler.refresh(refresh) }
        assertEquals(0, upstream.queries.last().id)
        val fresh = TestDns.reply((step(TestDns.query("example.org", id = 4)) as Step.Reply).packet)
        assertEquals(RecordData.A(TestDns.ipv4("203.0.113.2")), fresh.answers.single().data)
        assertEquals(60L, fresh.answers.single().ttl)

        val summary = stats.summary()
        assertEquals(2, summary.staleHits)
        assertEquals(1, summary.cacheHits)
        assertEquals(1, summary.refreshes)
        assertEquals(DecisionKind.FORWARD, events.last().kind)
    }

    @Test
    fun aFailedRefreshKeepsTheStaleAnswerAndWaitsBeforeTheNext() {
        upstream.respond = { TestDns.answer(it, 60) }
        ask(TestDns.query("example.org"))
        now += 61_000
        val refresh = requireNotNull((step(TestDns.query("example.org")) as Step.Reply).refresh)
        upstream.failing = true
        runBlocking { handler.refresh(refresh) }
        assertNull((step(TestDns.query("example.org")) as Step.Reply).refresh)
        now += AnswerCache.STALE_TTL_SECONDS * 1000
        assertNotNull((step(TestDns.query("example.org")) as Step.Reply).refresh)
    }

    @Test
    fun aStaleAnswerIsNeverServedForANameTheFilterBlocksNow() {
        ask(TestDns.query("late.example"))
        now += 400_000
        holder.snapshot = TestDns.snapshot(DomainMatcher(listOf(BlockList("new", "adult", GhblWriter.setOf("late.example")))))
        val step = step(TestDns.query("late.example")) as Step.Reply
        assertEquals(
            RecordData.A(TestDns.ipv4("0.0.0.0")),
            TestDns
                .reply(step.packet)
                .answers
                .single()
                .data,
        )
        assertNull(step.refresh)
        assertEquals(0, stats.summary().staleHits)
    }

    @Test
    fun aCachedRewriteTargetIsAnsweredAtOnceAndServedStale() {
        upstream.respond = { TestDns.answer(it, 120, "216.239.38.120") }
        ask(TestDns.query("www.google.com"))
        val cached = step(TestDns.query("www.google.com", id = 5)) as Step.Reply
        assertEquals(RecordData.Cname("forcesafesearch.google.com"), TestDns.reply(cached.packet).answers[0].data)
        assertNull(cached.refresh)

        now += 121_000
        val stale = step(TestDns.query("www.google.com", id = 6)) as Step.Reply
        val reply = TestDns.reply(stale.packet)
        assertEquals(6, reply.id)
        assertEquals(AnswerCache.STALE_TTL_SECONDS, reply.answers[1].ttl)
        assertEquals(DnsQuestion("forcesafesearch.google.com", DnsType.A), stale.refresh?.question)
        assertEquals(1, upstream.queries.size)
        assertEquals(listOf(DecisionKind.REWRITE, DecisionKind.REWRITE, DecisionKind.REWRITE), events.map { it.kind })
    }

    @Test
    fun countsWhereEachAnswerCameFrom() {
        ask(TestDns.query("bad.com"))
        ask(TestDns.query("example.org"))
        ask(TestDns.query("example.org"))
        upstream.failing = true
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("down.example")).rcode)
        val summary = stats.summary()
        assertEquals(4, summary.queries)
        assertEquals(1, summary.local)
        assertEquals(1, summary.cacheHits)
        assertEquals(2, summary.upstream)
        assertEquals(1, summary.servfails)
    }

    @Test
    fun anUpstreamServfailIsCounted() {
        upstream.respond = { DnsMessage(it.id, 0x8180 or DnsRcode.SERVFAIL, it.questions) }
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("example.org")).rcode)
        assertEquals(1, stats.summary().servfails)
    }
}
