package com.ghadd.feature.vpn

import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainMatcher
import com.ghadd.core.blocklist.GhblWriter
import com.ghadd.core.dns.DecisionKind
import com.ghadd.core.dns.DnsClass
import com.ghadd.core.dns.DnsEvent
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsQuestion
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.IpVersion
import com.ghadd.core.dns.PacketCodec
import com.ghadd.core.dns.RecordData
import com.ghadd.core.dns.UdpPacket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsQueryHandlerTest {
    private var now = 1_000_000L
    private val upstream = FakeUpstream()
    private val events = mutableListOf<DnsEvent>()
    private val holder = FilterHolder(TestDns.snapshot())
    private val cache = AnswerCache(clock = { now })
    private var pauseOver = 0
    private val handler = DnsQueryHandler(holder, upstream, cache, { events += it }, { now }, { pauseOver++ })

    private fun step(packet: ByteArray) = handler.handle(packet, packet.size)

    /** Runs one query through both steps and returns the parsed reply. */
    private fun ask(packet: ByteArray): DnsMessage =
        when (val step = step(packet)) {
            is Step.Reply -> TestDns.reply(step.packet)
            is Step.Pending -> TestDns.reply(runBlocking { handler.resolve(step) })
            Step.Drop -> error("dropped")
        }

    @Test
    fun blockedNameIsAnsweredLocallyWithTheUnspecifiedAddress() {
        val step = step(TestDns.query("www.bad.com"))
        val reply = TestDns.reply((step as Step.Reply).packet)
        assertEquals(0x1234, reply.id)
        assertEquals(DnsRcode.NOERROR, reply.rcode)
        assertEquals(RecordData.A(TestDns.ipv4("0.0.0.0")), reply.answers.single().data)
        assertTrue(upstream.queries.isEmpty())
        assertEquals(DnsEvent(now, "www.bad.com", DnsType.A, DecisionKind.BLOCK, "hagezi-nsfw", "adult"), events.single())
    }

    @Test
    fun bypassBlockIsNxdomainAndOtherTypesGetNodata() {
        assertEquals(DnsRcode.NXDOMAIN, ask(TestDns.query("dns.google")).rcode)
        val nodata = ask(TestDns.query("bad.com", DnsType.TXT))
        assertEquals(DnsRcode.NOERROR, nodata.rcode)
        assertTrue(nodata.answers.isEmpty())
        assertEquals(DnsType.SOA, nodata.authorities.single().type)
    }

    @Test
    fun forwardSendsTheQueryUpstreamWithIdZeroAndRestoresTheClientId() {
        val reply = ask(TestDns.query("example.org", id = 0x4242))
        assertEquals(0, upstream.queries.single().id)
        assertEquals(
            DnsQuestion("example.org", DnsType.A),
            upstream.queries
                .single()
                .questions
                .single(),
        )
        assertEquals(0x4242, reply.id)
        assertEquals(RecordData.A(TestDns.ipv4("93.184.216.34")), reply.answers.single().data)
        assertEquals(DecisionKind.FORWARD, events.single().kind)
        assertNull(events.single().category)
    }

    @Test
    fun observedNameIsForwardedAndEmitsAnAdEvent() {
        val reply = ask(TestDns.query("ms.applovin.com"))
        assertEquals(1, upstream.queries.size)
        assertEquals(DnsRcode.NOERROR, reply.rcode)
        val event = events.single()
        assertEquals(DnsEvent(now, "ms.applovin.com", DnsType.A, DecisionKind.FORWARD, "ad-sdk-hints", "ads"), event)
        assertTrue(event.isAd)
    }

    @Test
    fun allowedNameIsForwarded() {
        ask(TestDns.query("ok.bad.com"))
        assertEquals(1, upstream.queries.size)
    }

    @Test
    fun rewriteAsksUpstreamForTheTargetAndAnswersWithACname() {
        upstream.respond = { TestDns.answer(it, 120, "216.239.38.120") }
        val reply = ask(TestDns.query("www.google.com"))
        assertEquals(
            DnsQuestion("forcesafesearch.google.com", DnsType.A),
            upstream.queries
                .single()
                .questions
                .single(),
        )
        assertEquals(DnsQuestion("www.google.com", DnsType.A), reply.questions.single())
        assertEquals(RecordData.Cname("forcesafesearch.google.com"), reply.answers[0].data)
        assertEquals(RecordData.A(TestDns.ipv4("216.239.38.120")), reply.answers[1].data)
        assertEquals(DecisionKind.REWRITE, events.single().kind)
        assertEquals("google", events.single().listId)
    }

    @Test
    fun rewriteTargetIsCached() {
        upstream.respond = { TestDns.answer(it, 120, "216.239.38.120") }
        ask(TestDns.query("www.google.com"))
        val second = step(TestDns.query("google.com", id = 7))
        val reply = TestDns.reply((second as Step.Reply).packet)
        assertEquals(1, upstream.queries.size)
        assertEquals(7, reply.id)
        assertEquals(RecordData.Cname("forcesafesearch.google.com"), reply.answers[0].data)
    }

    /** Decision 0048: the user's server is back soon, so its stand-in answers must not stay around. */
    @Test
    fun aStandInForTheUsersServerIsNotCachedAndHasShortTtls() {
        upstream.standIn = true
        upstream.respond = { TestDns.answer(it, 3600) }
        val reply = ask(TestDns.query("example.org"))
        assertEquals(DnsQueryHandler.PAUSED_TTL, reply.answers.single().ttl)
        assertEquals(0, cache.size)
        assertTrue(step(TestDns.query("example.org")) is Step.Pending)

        val rewrite = ask(TestDns.query("www.google.com"))
        assertTrue(rewrite.answers.all { it.ttl <= DnsQueryHandler.PAUSED_TTL })
        assertEquals(0, cache.size)
    }

    @Test
    fun aStaleRefreshThatOnlyGotAStandInKeepsTheOldEntry() {
        upstream.respond = { TestDns.answer(it, 30, "192.0.2.1") }
        ask(TestDns.query("example.org"))
        now += 30_000
        val stale = step(TestDns.query("example.org")) as Step.Reply
        upstream.standIn = true
        upstream.respond = { TestDns.answer(it, 300, "203.0.113.9") }
        runBlocking { handler.refresh(stale.refresh!!) }
        val again = TestDns.reply((step(TestDns.query("example.org")) as Step.Reply).packet)
        assertEquals(RecordData.A(TestDns.ipv4("192.0.2.1")), again.answers.single().data)
    }

    @Test
    fun anAnswerAskedForBeforeTheCacheWasClearedIsNotStored() {
        val pending = step(TestDns.query("example.org")) as Step.Pending
        upstream.respond = {
            cache.clear()
            TestDns.answer(it)
        }
        runBlocking { handler.resolve(pending) }
        assertEquals(0, cache.size)
    }

    @Test
    fun cacheHitIsAnsweredWithoutUpstreamAndTtlsCountDown() {
        upstream.respond = { TestDns.answer(it, 300) }
        ask(TestDns.query("example.org", id = 1))
        now += 100_000
        val step = step(TestDns.query("Example.ORG", id = 2))
        val reply = TestDns.reply((step as Step.Reply).packet)
        assertEquals(1, upstream.queries.size)
        assertEquals(2, reply.id)
        assertEquals(DnsQuestion("Example.ORG", DnsType.A), reply.questions.single())
        assertEquals(200L, reply.answers.single().ttl)
        assertEquals(2, events.size)
    }

    @Test
    fun cacheEntryIsServedStaleForAnHourAfterItsTtl() {
        upstream.respond = { TestDns.answer(it, 30) }
        ask(TestDns.query("example.org"))
        now += 30_000
        assertTrue(step(TestDns.query("example.org")) is Step.Reply)
        now += AnswerCache.STALE_SECONDS * 1000
        assertTrue(step(TestDns.query("example.org")) is Step.Pending)
    }

    @Test
    fun cacheIsCheckedAfterTheFilterSoANewBlockWins() {
        ask(TestDns.query("late.example"))
        holder.snapshot = TestDns.snapshot(DomainMatcher(listOf(BlockList("new", "adult", GhblWriter.setOf("late.example")))))
        val reply = TestDns.reply((step(TestDns.query("late.example")) as Step.Reply).packet)
        assertEquals(RecordData.A(TestDns.ipv4("0.0.0.0")), reply.answers.single().data)
    }

    @Test
    fun matcherReloadChangesDecisions() {
        assertTrue(step(TestDns.query("new.example")) is Step.Pending)
        holder.snapshot = TestDns.snapshot(DomainMatcher(listOf(BlockList("gambling", "gambling", GhblWriter.setOf("new.example")))))
        assertTrue(step(TestDns.query("new.example")) is Step.Reply)
        assertEquals("gambling", events.last().listId)
    }

    @Test
    fun zeroOrSeveralQuestionsGetFormErrAndAreNeverForwarded() {
        val none = TestDns.packet(TestDns.message("x", questions = emptyList()))
        val two = TestDns.packet(TestDns.message("x", questions = listOf(DnsQuestion("a.example", 1), DnsQuestion("b.example", 1))))
        assertEquals(DnsRcode.FORMERR, ask(none).rcode)
        assertEquals(DnsRcode.FORMERR, ask(two).rcode)
        assertTrue(upstream.queries.isEmpty())
        assertTrue(events.isEmpty())
    }

    @Test
    fun otherOpcodesGetNotImplemented() {
        val notify = TestDns.packet(TestDns.message("example.org", flags = 4 shl 11))
        assertEquals(4, ask(notify).rcode)
        assertTrue(upstream.queries.isEmpty())
    }

    @Test
    fun upstreamFailureGivesServfail() {
        upstream.failing = true
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("example.org")).rcode)
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("www.youtube.com")).rcode)
    }

    @Test
    fun rewriteToATargetThatCannotBeEncodedGivesServfail() {
        // Review 2026-12-16: "forcesafesearch..google.com" threw out of resolve and killed the process.
        val pending = step(TestDns.query("www.google.com")) as Step.Pending
        val bad = Step.Pending(pending.packet, pending.query, "forcesafesearch..google.com")
        assertEquals(DnsRcode.SERVFAIL, TestDns.reply(runBlocking { handler.resolve(bad) }).rcode)
    }

    @Test
    fun anyUpstreamBugGivesServfail() {
        upstream.respond = { throw IllegalStateException("bug") }
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("example.org")).rcode)
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("www.youtube.com")).rcode)
    }

    @Test(expected = CancellationException::class)
    fun cancellationIsNotAnAnswer() {
        upstream.respond = { throw CancellationException("tunnel closed") }
        ask(TestDns.query("example.org"))
    }

    @Test
    fun upstreamAnswerForAnotherQuestionGivesServfail() {
        upstream.respond = { q -> TestDns.answer(q.copy(questions = listOf(DnsQuestion("evil.example", DnsType.A)))) }
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("example.org")).rcode)
        assertEquals(0, cache.size)
    }

    @Test
    fun rewriteWithAnUpstreamAnswerForAnotherNameGivesServfailAndIsNotCached() {
        upstream.respond = { q -> TestDns.answer(q.copy(questions = listOf(DnsQuestion("evil.example", DnsType.A)))) }
        assertEquals(DnsRcode.SERVFAIL, ask(TestDns.query("www.google.com")).rcode)
        assertEquals(0, cache.size)
    }

    @Test
    fun negativeAnswersAreForwardedAndNotCachedWithoutSoa() {
        upstream.respond = { TestDns.nxdomain(it) }
        assertEquals(DnsRcode.NXDOMAIN, ask(TestDns.query("nothing.example")).rcode)
        assertEquals(0, cache.size)
    }

    @Test
    fun answerLargerThanTheClientBufferIsTruncated() {
        val many = (1..40).map { "10.0.0.$it" }.toTypedArray()
        upstream.respond = { TestDns.answer(it, 300, *many) }
        val small = ask(TestDns.query("big.example"))
        assertTrue(small.truncated)
        assertTrue(small.answers.isEmpty())
        val large = ask(TestDns.query("big.example", udpSize = 4096))
        assertFalse(large.truncated)
        assertEquals(40, large.answers.size)
    }

    @Test
    fun pausedForwardsEverythingWithoutEvents() {
        holder.paused = true
        val reply = ask(TestDns.query("www.bad.com"))
        assertEquals(RecordData.A(TestDns.ipv4("93.184.216.34")), reply.answers.single().data)
        assertTrue(events.isEmpty())
    }

    @Test
    fun pausedAnswersHaveShortTtlsAndAreNotCached() {
        holder.paused = true
        val reply = ask(TestDns.query("example.org"))
        assertEquals(DnsQueryHandler.PAUSED_TTL, reply.answers.single().ttl)
        assertTrue("paused answers must not be cached", step(TestDns.query("example.org")) is Step.Pending)
        holder.paused = false
        assertTrue("nor served after the resume", step(TestDns.query("example.org")) is Step.Pending)
    }

    @Test
    fun pausedKeepsShorterTtls() {
        holder.paused = true
        upstream.respond = { TestDns.answer(it, ttl = 5) }
        assertEquals(5L, ask(TestDns.query("example.org")).answers.single().ttl)
    }

    @Test
    fun blockedAnswersExpireWithinAMinute() {
        val reply = ask(TestDns.query("www.bad.com"))
        assertTrue(reply.answers.single().ttl <= 60)
        val negative = ask(TestDns.query("dns.google"))
        assertTrue(negative.authorities.single().ttl <= 60)
    }

    @Test
    fun dropsWhatIsNotADnsQuery() {
        val response = TestDns.packet(TestDns.answer(TestDns.message("example.org")))
        val garbage = PacketCodec.build(UdpPacket(IpVersion.V4, TestDns.client, TestDns.server, 1, 53, byteArrayOf(1, 2, 3)))
        assertEquals(Step.Drop, step(response))
        assertEquals(Step.Drop, step(garbage))
        assertEquals(Step.Drop, step(byteArrayOf(0x45, 0)))
    }

    @Test
    fun answersIpv6Clients() {
        val client = ByteArray(16).also { it[0] = 0xfd.toByte() }
        val server = ByteArray(16).also { it[15] = 2 }
        val packet =
            PacketCodec.build(
                UdpPacket(IpVersion.V6, client, server, 5555, 53, TestDns.message("bad.com", DnsType.AAAA).toByteArray()),
            )
        val out = (step(packet) as Step.Reply).packet
        val udp = (PacketCodec.parse(out) as com.ghadd.core.dns.PacketParseResult.Udp).packet
        assertArrayEquals(client, udp.destinationAddress)
        val reply = requireNotNull(DnsMessage.parse(udp.payload))
        assertEquals(DnsRecord("bad.com", DnsType.AAAA, DnsClass.IN, 60, reply.answers.single().data), reply.answers.single())
    }

    @Test
    fun overloadedQueryGetsServfail() {
        val pending = step(TestDns.query("example.org")) as Step.Pending
        assertEquals(DnsRcode.SERVFAIL, TestDns.reply(handler.overloaded(pending)).rcode)
        assertEquals(DecisionKind.FORWARD, events.single().kind)
        assertEquals(0, DnsFlags.TC and TestDns.reply(handler.overloaded(pending)).flags)
    }

    /** www.cloaked.example CNAME tracker.bad.com, A 203.0.113.7, as a resolver would send it. */
    private fun cloaked(query: DnsMessage): ByteArray =
        CompressedAnswer(query).run {
            val target = cname(CompressedAnswer.QUESTION, 300, "tracker.bad.com")
            a(target, 60, "203.0.113.7")
            bytes()
        }

    @Test
    fun cnameToABlockedNameBlocksTheQueriedName() {
        // CNAME cloaking (review 2026-12-16): the queried name is on no list, its target is.
        upstream.respondRaw = ::cloaked
        val reply = ask(TestDns.query("www.cloaked.example"))
        assertEquals(DnsRcode.NOERROR, reply.rcode)
        assertEquals(RecordData.A(TestDns.ipv4("0.0.0.0")), reply.answers.single().data)
        assertEquals(DnsEvent(now, "www.cloaked.example", DnsType.A, DecisionKind.BLOCK, "hagezi-nsfw", "adult"), events.single())

        val cached = TestDns.reply((step(TestDns.query("www.cloaked.example", id = 2)) as Step.Reply).packet)
        assertEquals(RecordData.A(TestDns.ipv4("0.0.0.0")), cached.answers.single().data)
        assertEquals(1, upstream.queries.size)
        assertEquals(DecisionKind.BLOCK, events.last().kind)
        assertEquals("hagezi-nsfw", events.last().listId)
    }

    @Test
    fun anAllowedNameAllowsItsCnameChain() {
        upstream.respondRaw = ::cloaked
        val listed = ask(TestDns.query("ok.bad.com"))
        assertEquals(RecordData.Cname("tracker.bad.com"), listed.answers[0].data)
        assertEquals("allow", events.single().allowedBy)

        holder.snapshot = TestDns.snapshot(settings = FilterSnapshot.DEFAULT_SETTINGS.copy(allowedDomains = setOf("cloaked.example")))
        val byUser = ask(TestDns.query("www.cloaked.example"))
        assertEquals(RecordData.A(TestDns.ipv4("203.0.113.7")), byUser.answers[1].data)
        assertEquals(DecisionKind.FORWARD, events.last().kind)
    }

    @Test
    fun anUnlistedChainIsForwardedWithOneEvent() {
        upstream.respondRaw = { q ->
            CompressedAnswer(q).run {
                val target = cname(CompressedAnswer.QUESTION, 300, "edge.example.net")
                a(target, 60, "203.0.113.8")
                bytes()
            }
        }
        val reply = ask(TestDns.query("www.example.org"))
        assertEquals(RecordData.A(TestDns.ipv4("203.0.113.8")), reply.answers[1].data)
        assertEquals(DnsEvent(now, "www.example.org", DnsType.A, DecisionKind.FORWARD, null, null), events.single())
    }

    @Test
    fun aFailedForwardStillLogsItsDecision() {
        upstream.failing = true
        ask(TestDns.query("example.org"))
        assertEquals(DecisionKind.FORWARD, events.single().kind)
    }

    @Test
    fun aCachedAnswerTooBigToReencodeStillHasAgedTtls() {
        // 30 A records: about 500 bytes compressed, about 800 as our encoder writes them, so the
        // 512-byte client gets upstream's own bytes. Review 2026-12-16: those kept the original TTLs.
        upstream.respondRaw = { q ->
            CompressedAnswer(q).run {
                repeat(30) { a(CompressedAnswer.QUESTION, 300, "10.0.0.$it") }
                bytes()
            }
        }
        assertEquals(30, ask(TestDns.query("big.example")).answers.size)
        now += 100_000
        val cached = TestDns.reply((step(TestDns.query("big.example", id = 2)) as Step.Reply).packet)
        assertEquals(30, cached.answers.size)
        assertEquals(setOf(200L), cached.answers.map { it.ttl }.toSet())
        assertEquals(2, cached.id)
    }

    @Test
    fun cachedTtlsAreCappedLikeTheCache() {
        upstream.respondRaw =
            { q ->
                CompressedAnswer(q).run {
                    repeat(30) { a(CompressedAnswer.QUESTION, 86_400, "10.0.0.$it") }
                    bytes()
                }
            }
        ask(TestDns.query("big.example"))
        now += 100_000
        val cached = TestDns.reply((step(TestDns.query("big.example")) as Step.Reply).packet)
        assertEquals(setOf(AnswerCache.MAX_TTL_SECONDS - 100), cached.answers.map { it.ttl }.toSet())
        upstream.respondRaw = null
        upstream.respond = { TestDns.answer(it, 86_400) }
        ask(TestDns.query("small.example"))
        now += 100_000
        val small = TestDns.reply((step(TestDns.query("small.example")) as Step.Reply).packet)
        assertEquals(AnswerCache.MAX_TTL_SECONDS - 100, small.answers.single().ttl)
    }

    @Test
    fun aQueryAfterThePauseEndAsksForTheResume() {
        // Under lockdown the tunnel stays up while paused; its queries show the pause is over (review 2026-12-16).
        holder.paused = true
        holder.pausedUntil = now + 1_000
        step(TestDns.query("example.org"))
        assertEquals(0, pauseOver)
        now += 1_000
        assertTrue(step(TestDns.query("example.org")) is Step.Pending)
        assertEquals(1, pauseOver)
    }
}
