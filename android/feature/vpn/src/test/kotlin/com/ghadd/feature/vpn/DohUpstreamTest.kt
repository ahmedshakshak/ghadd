package com.ghadd.feature.vpn

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

class DohUpstreamTest {
    private val primary = MockWebServer()
    private val fallback = MockWebServer()
    private val query = TestDns.message("example.org", id = 0).toByteArray()
    private val answer = TestDns.answer(TestDns.message("example.org", id = 0)).toByteArray()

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

    private fun upstream() = DohUpstream(OkHttpClient(), listOf(primary.url("/dns-query"), fallback.url("/dns-query")))

    private fun ok(
        body: ByteArray = answer,
        type: String = "application/dns-message",
    ) = MockResponse
        .Builder()
        .code(200)
        .addHeader("Content-Type", type)
        .body(Buffer().write(body))
        .build()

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
