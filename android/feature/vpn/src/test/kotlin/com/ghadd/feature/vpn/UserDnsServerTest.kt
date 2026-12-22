package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsClass
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.RecordData
import com.ghadd.core.model.DnsServerUrl
import com.ghadd.core.model.DnsServerUrlCheck
import com.ghadd.core.model.DnsServerUrlProblem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** Decision 0048: the user's own DNS server, its stand-in and the switch between servers. */
class UserDnsServerTest {
    private val userServer = MockWebServer()
    private val defaultServer = MockWebServer()
    private val query = TestDns.message("example.org", id = 0).toByteArray()
    private val userAnswer = TestDns.answer(TestDns.message("example.org", id = 0), 300, "192.0.2.1").toByteArray()
    private val defaultAnswer = TestDns.answer(TestDns.message("example.org", id = 0), 300, "203.0.113.9").toByteArray()
    private val stats = DnsStats()
    private val cache = AnswerCache(clock = { 0L })
    private val failing = mutableListOf<Boolean>()

    @Before
    fun setUp() {
        userServer.start()
        defaultServer.start()
    }

    @After
    fun tearDown() {
        userServer.close()
        defaultServer.close()
    }

    private fun ok(body: ByteArray) =
        MockResponse
            .Builder()
            .code(200)
            .addHeader("Content-Type", "application/dns-message")
            .body(Buffer().write(body))

    private fun defaultUpstream() = DohUpstream(OkHttpClient(), listOf(defaultServer.url("/dns-query")), stats = stats)

    private fun userUpstream() = DohUpstream(OkHttpClient(), listOf(userServer.url("/dns-query")), stats = DnsStats())

    /** Any valid address leads to the user's mock server; the address check still applies. */
    private fun selector() =
        UpstreamSelector(defaultUpstream(), cache, stats, { url -> DnsServerUrl.parse(url)?.let { userUpstream() } }, { failing += it })

    @Test
    fun `the user's server answers once it is chosen, and the default servers get nothing`() {
        userServer.enqueue(ok(userAnswer).build())
        val selector = selector()
        assertTrue(selector.use(URL))
        val answer = runBlocking { selector.answer(query) }
        assertArrayEquals(userAnswer, answer.bytes)
        assertFalse(answer.standIn)
        assertEquals(1, userServer.requestCount)
        assertEquals(0, defaultServer.requestCount)
        assertEquals(1, stats.summary().userServerAnswers)
        assertEquals(URL, selector.serverUrl)
    }

    @Test
    fun `without a choice the default servers answer`() {
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        assertFalse(selector.use(null))
        assertArrayEquals(defaultAnswer, runBlocking { selector.exchange(query) })
        assertEquals(0, userServer.requestCount)
        assertNull(selector.serverUrl)
    }

    @Test
    fun `a stored address that is not valid uses the default servers`() {
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        assertFalse(selector.use("http://dns.example.com/dns-query"))
        assertArrayEquals(defaultAnswer, runBlocking { selector.exchange(query) })
        assertEquals(0, userServer.requestCount)
    }

    @Test
    fun `a slow user server is never raced against the default servers`() {
        userServer.enqueue(ok(userAnswer).headersDelay(600, TimeUnit.MILLISECONDS).build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        selector.use(URL)
        val start = System.nanoTime()
        assertArrayEquals(userAnswer, runBlocking { selector.exchange(query) })
        assertTrue("answered before the user's server did", System.nanoTime() - start >= 500_000_000L)
        assertEquals(0, defaultServer.requestCount)
        assertEquals(0, stats.summary().hedged)
    }

    @Test
    fun `a failing user server falls back to the default servers for that query, and it is counted`() {
        userServer.enqueue(MockResponse.Builder().code(503).build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        selector.use(URL)
        val answer = runBlocking { selector.answer(query) }
        assertArrayEquals(defaultAnswer, answer.bytes)
        assertTrue(answer.standIn)
        assertEquals(1, stats.summary().userServerFallbacks)
        assertEquals(0, stats.summary().userServerAnswers)
    }

    @Test
    fun `an answer that is not DNS falls back too`() {
        userServer.enqueue(ok(byteArrayOf(1, 2, 3)).build())
        userServer.enqueue(ok(userAnswer).addHeader("Content-Type", "text/html").build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        selector.use(URL)
        assertTrue(runBlocking { selector.answer(query) }.standIn)
        assertTrue(runBlocking { selector.answer(query) }.standIn)
        assertEquals(2, stats.summary().userServerFallbacks)
    }

    @Test
    fun `a servfail or refused answer is the user's server's own answer, not a failure`() {
        val refused = DnsMessage(0, DnsFlags.QR or DnsFlags.RA or 5, TestDns.message("example.org").questions).toByteArray()
        userServer.enqueue(ok(refused).build())
        val selector = selector()
        selector.use(URL)
        val answer = runBlocking { selector.answer(query) }
        assertArrayEquals(refused, answer.bytes)
        assertFalse(answer.standIn)
        assertEquals(0, defaultServer.requestCount)
    }

    @Test
    fun `changing the server clears the answer cache, and a late answer from the old one is dropped`() {
        val key = AnswerCache.keyFor(TestDns.message("example.org"))
        val message = TestDns.answer(TestDns.message("example.org"))
        cache.put(key, message, message.toByteArray())
        val before = cache.generation
        val selector = selector()
        assertTrue(selector.use(URL))
        assertEquals(0, cache.size)
        cache.put(key, message, message.toByteArray(), generation = before)
        assertEquals("an answer asked for before the change", 0, cache.size)

        cache.put(key, message, message.toByteArray())
        assertFalse("the same server again", selector.use(URL))
        assertEquals(1, cache.size)
        assertTrue("back to the default servers", selector.use(null))
        assertEquals(0, cache.size)
        assertEquals(listOf(false, false), failing)
    }

    @Test
    fun `a new server applies to the next query`() {
        userServer.enqueue(ok(userAnswer).build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        selector.use(null)
        assertArrayEquals(defaultAnswer, runBlocking { selector.exchange(query) })
        selector.use(URL)
        assertArrayEquals(userAnswer, runBlocking { selector.exchange(query) })
    }

    @Test
    fun `warm-up opens the user's server and the default servers`() {
        userServer.enqueue(ok(userAnswer).build())
        defaultServer.enqueue(ok(defaultAnswer).build())
        val selector = selector()
        selector.use(URL)
        runBlocking { selector.warmUp(force = true) }
        assertEquals(1, userServer.requestCount)
        assertEquals(1, defaultServer.requestCount)
    }

    @Test
    fun `before the stored choice is known a query waits for it`() {
        userServer.enqueue(ok(userAnswer).build())
        val selector = selector()
        val answer =
            runBlocking {
                val pending = async(Dispatchers.IO) { selector.exchange(query) }
                Thread.sleep(100)
                selector.use(URL)
                pending.await()
            }
        assertArrayEquals(userAnswer, answer)
        assertEquals(0, defaultServer.requestCount)
    }

    // The rest after failures in a row, with fakes and a fake clock.

    private var nanos = 0L
    private val server = FakeUpstream { TestDns.answer(it, 300, "192.0.2.1") }
    private val fallback = FakeUpstream { TestDns.answer(it, 300, "203.0.113.9") }

    private fun userFirst() = UserServerUpstream(server, fallback, stats, { nanos }) { failing += it }

    @Test
    fun `three failures in a row rest the server, then one query checks it again`() {
        val upstream = userFirst()
        server.failing = true
        repeat(UserServerUpstream.FAILURES_TO_REST) { assertTrue(runBlocking { upstream.answer(query) }.standIn) }
        assertEquals(3, server.queries.size)
        assertEquals(listOf(true), failing)
        assertTrue(upstream.failing)

        // Resting: straight to the stand-in, no wait for the server.
        assertTrue(runBlocking { upstream.answer(query) }.standIn)
        assertEquals(3, server.queries.size)
        assertEquals(4, stats.summary().userServerFallbacks)

        // After the rest, one query asks the server again. It is back.
        nanos += UserServerUpstream.REST_NANOS
        server.failing = false
        assertFalse(runBlocking { upstream.answer(query) }.standIn)
        assertEquals(4, server.queries.size)
        assertEquals(listOf(true, false), failing)
        assertFalse(upstream.failing)
    }

    @Test
    fun `a check after the rest that fails rests the server again`() {
        val upstream = userFirst()
        server.failing = true
        repeat(UserServerUpstream.FAILURES_TO_REST) { runBlocking { upstream.answer(query) } }
        nanos += UserServerUpstream.REST_NANOS
        assertTrue(runBlocking { upstream.answer(query) }.standIn)
        assertEquals(4, server.queries.size)
        assertTrue(runBlocking { upstream.answer(query) }.standIn)
        assertEquals("rests again at once", 4, server.queries.size)
        assertEquals(listOf(true), failing)
    }

    @Test
    fun `one success between failures keeps the server in use`() {
        val upstream = userFirst()
        server.failing = true
        repeat(2) { runBlocking { upstream.answer(query) } }
        server.failing = false
        runBlocking { upstream.answer(query) }
        server.failing = true
        repeat(2) { runBlocking { upstream.answer(query) } }
        assertFalse(upstream.failing)
        assertTrue(failing.isEmpty())
    }

    @Test
    fun `when the stand-in fails too the query fails`() {
        val upstream = userFirst()
        server.failing = true
        fallback.failing = true
        assertThrows(IOException::class.java) { runBlocking { upstream.answer(query) } }
    }

    @Test
    fun `the failing signal of a server the user left is ignored`() {
        val selector =
            UpstreamSelector(FakeConnected(fallback), cache, stats, { FakeConnected(server) }, { failing += it }, { nanos })
        selector.use(URL)
        server.failing = true
        repeat(UserServerUpstream.FAILURES_TO_REST) { runBlocking { selector.answer(query) } }
        assertEquals(listOf(false, true), failing)
        selector.use(null)
        assertEquals(listOf(false, true, false), failing)
    }

    @Test
    fun `after the filter stops a late failure reports nothing`() {
        val gate = CompletableDeferred<Unit>()
        val slowFailure =
            object : ConnectedUpstream {
                override suspend fun exchange(query: ByteArray): ByteArray {
                    gate.await()
                    throw IOException("down")
                }

                override suspend fun warmUp(force: Boolean) = Unit

                override fun onNetworkChanged() = Unit
            }
        val selector = UpstreamSelector(FakeConnected(fallback), cache, stats, { slowFailure }, { failing += it }, { nanos })
        selector.use(URL)
        runBlocking {
            val pending = List(UserServerUpstream.FAILURES_TO_REST) { async(Dispatchers.IO) { selector.answer(query) } }
            delay(100)
            selector.close()
            gate.complete(Unit)
            assertTrue(pending.awaitAll().all { it.standIn })
        }
        assertEquals(listOf(false), failing)
        assertFalse("a closed selector uses the default servers", runBlocking { selector.answer(query) }.standIn)
    }

    // Bootstrap: the user's server name resolves over the default DoH servers.

    @Test
    fun `the user's server name resolves over DoH, both families`() {
        val upstream =
            FakeUpstream { q ->
                val question = q.questions.single()
                val record =
                    if (question.type == DnsType.A) {
                        RecordData.A(TestDns.ipv4("192.0.2.53"))
                    } else {
                        RecordData.Aaaa(InetAddress.getByName("2001:db8::53") as java.net.Inet6Address)
                    }
                DnsMessage(
                    q.id,
                    DnsFlags.QR or DnsFlags.RA,
                    q.questions,
                    listOf(DnsRecord(question.name, question.type, DnsClass.IN, 60, record)),
                )
            }
        val found = DohDns(upstream).lookup("DNS.Example.com.")
        assertEquals(listOf(InetAddress.getByName("192.0.2.53"), InetAddress.getByName("2001:db8::53")), found)
        assertEquals(setOf("dns.example.com"), upstream.queries.map { it.questions.single().name }.toSet())
        assertEquals(setOf(DnsType.A, DnsType.AAAA), upstream.queries.map { it.questions.single().type }.toSet())
    }

    @Test
    fun `an unknown server name fails the lookup`() {
        val nx = FakeUpstream { TestDns.nxdomain(it) }
        assertThrows(UnknownHostException::class.java) { DohDns(nx).lookup("nope.example") }
        val down = FakeUpstream().apply { failing = true }
        assertThrows(UnknownHostException::class.java) { DohDns(down).lookup("dns.example.com") }
    }

    @Test
    fun `the default DoH hosts keep their fixed addresses`() {
        val upstream = FakeUpstream()
        val dns = BootstrapDns.of(DohEndpoints.DEFAULT, DohDns(upstream))
        assertEquals(InetAddress.getByName("1.1.1.1"), dns.lookup("cloudflare-dns.com").first())
        assertTrue(upstream.queries.isEmpty())
    }

    /**
     * Decision 0048 with 0028: a routed resolver IP can be the user's server. Our app is outside the
     * VPN, so its own requests never meet those routes; the address needs no lookup either.
     */
    @Test
    fun `a routed resolver IP is a valid server address`() {
        for (ip in TunnelConfig.DOH_RESOLVER_IPS) {
            val host = if (TunnelConfig.isIpv6(ip)) "[$ip]" else ip
            val checked = DnsServerUrl.check("https://$host/dns-query")
            assertTrue(ip, checked is DnsServerUrlCheck.Valid)
        }
    }

    // The check before saving.

    private fun check(timeoutMillis: Long = DnsServerCheck.TIMEOUT_MILLIS) = DnsServerCheck({ userUpstream() }, timeoutMillis)

    @Test
    fun `a server that answers the test lookup passes, in its normal form`() {
        userServer.enqueue(ok(TestDns.answer(TestDns.message(DnsServerCheck.TEST_NAME, id = 0)).toByteArray()).build())
        val result = runBlocking { check().check(" HTTPS://DNS.example.com/dns-query ") }
        assertEquals(DnsServerCheckResult.Ok(URL), result)
        val asked = requireNotNull(DnsMessage.parse(userServer.takeRequest().body!!.toByteArray()))
        assertEquals(DnsServerCheck.TEST_NAME, asked.questions.single().name)
        assertEquals(DnsType.A, asked.questions.single().type)
    }

    @Test
    fun `a bad address is refused before any lookup`() {
        assertEquals(
            DnsServerCheckResult.BadAddress(DnsServerUrlProblem.NOT_HTTPS),
            runBlocking { check().check("http://dns.example.com/dns-query") },
        )
        assertEquals(0, userServer.requestCount)
    }

    @Test
    fun `a wrong path, a refusal and a timeout each fail with their reason`() {
        userServer.enqueue(MockResponse.Builder().code(404).build())
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.NOT_DNS), runBlocking { check().check(URL) })

        val refused = DnsMessage(0, DnsFlags.QR or DnsFlags.RA or 5, TestDns.message(DnsServerCheck.TEST_NAME).questions)
        userServer.enqueue(ok(refused.toByteArray()).build())
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.REFUSED), runBlocking { check().check(URL) })

        val servfail = DnsMessage(0, DnsFlags.QR or DnsFlags.RA or DnsRcode.SERVFAIL, refused.questions)
        userServer.enqueue(ok(servfail.toByteArray()).build())
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.REFUSED), runBlocking { check().check(URL) })

        userServer.enqueue(ok(userAnswer).headersDelay(2, TimeUnit.SECONDS).build())
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.NO_ANSWER), runBlocking { check(200).check(URL) })
    }

    @Test
    fun `a server that cannot be reached fails with no answer`() {
        val down = DnsServerCheck({ FakeUpstream().apply { failing = true } })
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.NO_ANSWER), runBlocking { down.check(URL) })
    }

    // No path: try /dns-query (decision 0048, change 15).

    @Test
    fun `an address with no path passes with the default path and is saved with it`() {
        for (typed in listOf(
            "https://dns.example.com",
            "https://dns.example.com/",
            " https://dns.example.com{?dns}",
            "dns.example.com",
            "dns.example.com/",
        )) {
            val asked = mutableListOf<String>()
            val result = runBlocking { defaultPathCheck(asked, answers = true).check(typed) }
            assertEquals(typed, DnsServerCheckResult.Ok(URL), result)
            assertEquals(typed, listOf(URL), asked)
        }
    }

    @Test
    fun `an address with a port and no path keeps the port`() {
        val asked = mutableListOf<String>()
        val result = runBlocking { defaultPathCheck(asked, answers = true).check("https://dns.example.com:8443") }
        assertEquals(DnsServerCheckResult.Ok("https://dns.example.com:8443/dns-query"), result)
        assertEquals(listOf("https://dns.example.com:8443/dns-query"), asked)
    }

    @Test
    fun `no path and a failed check gives the missing path problem`() {
        for (typed in listOf("https://dns.example.com", "https://dns.example.com/")) {
            val asked = mutableListOf<String>()
            val result = runBlocking { defaultPathCheck(asked, answers = false).check(typed) }
            assertEquals(DnsServerCheckResult.BadAddress(DnsServerUrlProblem.NO_PATH), result)
            assertEquals(listOf(URL), asked)
        }
    }

    @Test
    fun `a typed path is never changed, even when its check fails`() {
        val asked = mutableListOf<String>()
        val result = runBlocking { defaultPathCheck(asked, answers = false).check("https://dns.example.com/other") }
        assertEquals(DnsServerCheckResult.Failed(DnsServerCheckFailure.NO_ANSWER), result)
        assertEquals(listOf("https://dns.example.com/other"), asked)
    }

    private fun defaultPathCheck(
        asked: MutableList<String>,
        answers: Boolean,
    ) = DnsServerCheck({ url ->
        asked += url
        FakeUpstream().apply { failing = !answers }
    })

    private companion object {
        const val URL = "https://dns.example.com/dns-query"
    }
}

/** A [ConnectedUpstream] around a fake, for selector tests. */
private class FakeConnected(
    private val fake: FakeUpstream,
) : ConnectedUpstream {
    var warmUps = 0

    override suspend fun exchange(query: ByteArray): ByteArray = fake.exchange(query)

    override suspend fun warmUp(force: Boolean) {
        warmUps++
    }

    override fun onNetworkChanged() = Unit
}
