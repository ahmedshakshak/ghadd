package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsRcode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DohUpstreamTest {
    private val primary = MockWebServer()
    private val fallback = MockWebServer()
    private val query = TestDns.message("example.org", id = 0).toByteArray()
    private val answer = TestDns.answer(TestDns.message("example.org", id = 0)).toByteArray()
    private val other = TestDns.answer(TestDns.message("example.org", id = 0), 300, "203.0.113.9").toByteArray()
    private val servfail =
        DnsMessage(
            0,
            DnsFlags.QR or DnsFlags.RA or DnsRcode.SERVFAIL,
            TestDns.message("example.org").questions,
        ).toByteArray()
    private val stats = DnsStats()
    private var nanos = 0L

    @Before
    fun setUp() {
        primary.start()
        fallback.start()
    }

    @After
    fun tearDown() {
        primary.close()
        fallback.close()
    }

    /** A long head start by default, so only the race tests race. */
    private fun upstream(
        headStartMillis: Long = 10_000,
        client: OkHttpClient = OkHttpClient(),
    ) = DohUpstream(client, listOf(primary.url("/dns-query"), fallback.url("/dns-query")), headStartMillis, stats) { nanos }

    private fun okBuilder(
        body: ByteArray = answer,
        type: String = "application/dns-message",
    ) = MockResponse
        .Builder()
        .code(200)
        .addHeader("Content-Type", type)
        .body(Buffer().write(body))

    private fun ok(
        body: ByteArray = answer,
        type: String = "application/dns-message",
    ) = okBuilder(body, type).build()

    private fun slow(body: ByteArray) = okBuilder(body).headersDelay(2, TimeUnit.SECONDS).build()

    private fun millisSince(start: Long) = (System.nanoTime() - start) / 1_000_000

    @Test
    fun postsTheQueryAsDnsMessage() {
        primary.enqueue(ok())
        assertArrayEquals(answer, runBlocking { upstream().exchange(query) })
        val request = primary.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/dns-query", request.url.encodedPath)
        assertEquals("application/dns-message", request.headers["Content-Type"])
        assertEquals("application/dns-message", request.headers["Accept"])
        assertArrayEquals(query, request.body!!.toByteArray())
    }

    @Test
    fun fallsBackToTheNextEndpointAndPrefersItAfterwards() {
        primary.enqueue(MockResponse.Builder().code(503).build())
        fallback.enqueue(ok())
        fallback.enqueue(ok())
        val upstream = upstream()
        assertArrayEquals(answer, runBlocking { upstream.exchange(query) })
        assertArrayEquals(answer, runBlocking { upstream.exchange(query) })
        assertEquals(1, primary.requestCount)
        assertEquals(2, fallback.requestCount)
    }

    @Test
    fun failsWhenEveryEndpointFails() {
        primary.enqueue(MockResponse.Builder().code(500).build())
        fallback.enqueue(ok(type = "text/html"))
        assertThrows(IOException::class.java) { runBlocking { upstream().exchange(query) } }
    }

    @Test
    fun rejectsAnAnswerLargerThanADnsMessage() {
        primary.enqueue(ok(ByteArray(70_000)))
        fallback.enqueue(ok(ByteArray(70_000)))
        assertThrows(IOException::class.java) { runBlocking { upstream().exchange(query) } }
    }

    @Test
    fun aFastLeaderAnswersAlone() {
        primary.enqueue(ok())
        assertArrayEquals(answer, runBlocking { upstream().exchange(query) })
        assertEquals(0, fallback.requestCount)
        val summary = stats.summary()
        assertEquals(1, summary.primaryWins)
        assertEquals(0, summary.hedged)
        assertEquals(1, summary.upstreamSamples)
    }

    @Test
    fun aSlowLeaderIsRacedTheFirstAnswerWinsAndTheLoserIsCancelled() {
        val client = OkHttpClient()
        primary.enqueue(slow(answer))
        fallback.enqueue(ok(other))
        val upstream = upstream(headStartMillis = 50, client = client)
        val start = System.nanoTime()
        assertArrayEquals(other, runBlocking { upstream.exchange(query) })
        assertTrue("waited for the slow leader", millisSince(start) < 1_500)
        assertEquals(1, primary.requestCount)
        val deadline = System.nanoTime() + 1_000_000_000
        while (client.dispatcher.runningCallsCount() > 0 && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals("the loser is cancelled", 0, client.dispatcher.runningCallsCount())

        // Slow is not failed: the primary still leads.
        primary.enqueue(ok())
        assertArrayEquals(answer, runBlocking { upstream.exchange(query) })
        assertEquals(1, fallback.requestCount)
        val summary = stats.summary()
        assertEquals(1, summary.primaryWins)
        assertEquals(1, summary.secondaryWins)
        assertEquals(1, summary.hedged)
    }

    @Test
    fun aServfailAsksTheOtherAtOnceAndIsUsedOnlyIfNothingBetterComes() {
        primary.enqueue(ok(servfail))
        fallback.enqueue(ok(other))
        val start = System.nanoTime()
        assertArrayEquals(other, runBlocking { upstream().exchange(query) })
        assertTrue("waited for the head start", millisSince(start) < 5_000)

        primary.enqueue(ok(servfail))
        fallback.enqueue(ok(servfail))
        assertArrayEquals(servfail, runBlocking { upstream().exchange(query) })
    }

    @Test
    fun anAnswerThatIsNotADnsResponseLetsTheOtherWin() {
        primary.enqueue(ok(byteArrayOf(1, 2, 3)))
        fallback.enqueue(ok(other))
        assertArrayEquals(other, runBlocking { upstream().exchange(query) })
    }

    @Test
    fun timeoutsAreCountedAndAllFailingThrows() {
        val client = OkHttpClient.Builder().callTimeout(200, TimeUnit.MILLISECONDS).build()
        primary.enqueue(slow(answer))
        fallback.enqueue(slow(answer))
        assertThrows(IOException::class.java) { runBlocking { upstream(headStartMillis = 50, client = client).exchange(query) } }
        val summary = stats.summary()
        assertEquals(2, summary.timeouts)
        assertEquals(1, summary.upstreamFailures)
        assertEquals(1, summary.hedged)
        assertEquals(0, summary.upstreamSamples)
    }

    @Test
    fun parallelQueriesShareOneHttp2ConnectionAndAreNotQueued() {
        // OkHttp's default allows 5 requests per host; more would wait in its queue, one batch after another.
        val count = 3 * DohUpstream.MAX_IN_FLIGHT / 4
        val arrived = CountDownLatch(count + 1)
        val server = MockWebServer()
        server.protocols = listOf(Protocol.H2_PRIOR_KNOWLEDGE)
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    arrived.countDown()
                    // Answer only once every query is at the server at the same time.
                    if (request.exchangeIndex > 0) arrived.await(5, TimeUnit.SECONDS)
                    return ok()
                }
            }
        server.start()
        try {
            val client = DohUpstream.configure(OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))).build()
            val upstream = DohUpstream(client, listOf(server.url("/dns-query")), stats = stats)
            // The first query opens the connection; the rest must reuse it.
            runBlocking { upstream.exchange(query) }
            val start = System.nanoTime()
            runBlocking(Dispatchers.IO) { (1..count).map { async { upstream.exchange(query) } }.awaitAll() }
            assertEquals("every query reached the server before any answer", 0L, arrived.count)
            assertTrue("answers came together", millisSince(start) < 4_000)
            val connections = (0..count).map { server.takeRequest().connectionIndex }.toSet()
            assertEquals("one HTTP/2 connection", setOf(0), connections)
        } finally {
            server.close()
        }
    }

    @Test
    fun warmUpAsksEachEndpointForTheRootAtMostOnceAMinute() {
        repeat(2) {
            primary.enqueue(ok())
            fallback.enqueue(ok())
        }
        val upstream = upstream()
        runBlocking { upstream.warmUp() }
        assertEquals(1, primary.requestCount)
        assertEquals(1, fallback.requestCount)
        val root = DnsMessage.parse(primary.takeRequest().body!!.toByteArray())!!
        assertEquals("", root.questions.single().name)
        runBlocking { upstream.warmUp() }
        assertEquals(1, primary.requestCount)
        nanos += 60_000_000_000
        runBlocking { upstream.warmUp() }
        assertEquals(2, primary.requestCount)
        assertEquals(2, fallback.requestCount)
    }

    @Test
    fun aNetworkChangeClosesIdleConnections() {
        val client = OkHttpClient()
        primary.enqueue(ok())
        val upstream = upstream(client = client)
        runBlocking { upstream.exchange(query) }
        assertEquals(1, client.connectionPool.idleConnectionCount())
        upstream.onNetworkChanged()
        assertEquals(0, client.connectionPool.idleConnectionCount())
    }

    @Test
    fun bootstrapResolvesDohHostsWithoutDns() {
        val dns = BootstrapDns.of(DohEndpoints.DEFAULT)
        assertEquals(
            listOf("1.1.1.1", "1.0.0.1", "2606:4700:4700::1111", "2606:4700:4700::1001").map { InetAddress.getByName(it) },
            dns.lookup("cloudflare-dns.com"),
        )
        assertEquals(InetAddress.getByName("9.9.9.10"), dns.lookup("DNS10.quad9.net").first())
        assertThrows(UnknownHostException::class.java) { BootstrapDns.ipLiteral("example.org") }
    }

    @Test
    fun defaultEndpointsAreHttpsAndHaveBothFamilies() {
        for (endpoint in DohEndpoints.DEFAULT) {
            assertEquals("https", endpoint.url.substringBefore(':'))
            assertEquals(true, endpoint.bootstrapIps.any { ':' in it })
            assertEquals(true, endpoint.bootstrapIps.any { '.' in it })
        }
    }
}
