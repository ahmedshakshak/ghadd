package com.ghadd.feature.vpn

import com.ghadd.core.dns.DnsClass
import com.ghadd.core.dns.DnsFlags
import com.ghadd.core.dns.DnsMessage
import com.ghadd.core.dns.DnsRcode
import com.ghadd.core.dns.DnsRecord
import com.ghadd.core.dns.DnsType
import com.ghadd.core.dns.RecordData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AnswerCacheTest {
    private var now = 0L
    private val cache = AnswerCache(maxEntries = 2, clock = { now })

    private fun answer(
        name: String,
        ttl: Long = 60,
    ) = TestDns.answer(TestDns.message(name), ttl)

    private fun key(name: String) = AnswerCache.keyFor(TestDns.message(name))

    private fun put(
        name: String,
        ttl: Long = 60,
    ) = answer(name, ttl).let { cache.put(key(name), it, it.toByteArray()) }

    @Test
    fun evictsTheLeastRecentlyUsedEntry() {
        put("a.example")
        put("b.example")
        assertNotNull(cache.get(key("a.example")))
        put("c.example")
        assertNotNull(cache.get(key("a.example")))
        assertNull(cache.get(key("b.example")))
        assertNotNull(cache.get(key("c.example")))
    }

    @Test
    fun ttlCountsDownAndExpires() {
        put("a.example", ttl = 10)
        now = 4_000
        assertEquals(
            6L,
            cache
                .get(key("a.example"))!!
                .message.answers
                .single()
                .ttl,
        )
        now = 10_000
        val stale = cache.get(key("a.example"))!!
        assertTrue(stale.stale)
        now = 10_000 + AnswerCache.STALE_SECONDS * 1000
        assertNull(cache.get(key("a.example")))
    }

    @Test
    fun staleHitsHaveA30SecondTtlAndAskForOneRefreshEvery30Seconds() {
        put("a.example", ttl = 10)
        assertFalse(cache.get(key("a.example"))!!.refresh)
        now = 11_000
        val first = cache.get(key("a.example"))!!
        assertTrue(first.stale)
        assertTrue(first.refresh)
        assertEquals(
            AnswerCache.STALE_TTL_SECONDS,
            first.message.answers
                .single()
                .ttl,
        )
        val raw = DnsMessage.parse(first.raw!!)!!
        assertEquals(AnswerCache.STALE_TTL_SECONDS, raw.answers.single().ttl)
        now = 40_000
        assertFalse(cache.get(key("a.example"))!!.refresh)
        now = 41_000
        assertTrue(cache.get(key("a.example"))!!.refresh)
    }

    @Test
    fun aNewAnswerReplacesAStaleOne() {
        put("a.example", ttl = 10)
        now = 20_000
        assertTrue(cache.get(key("a.example"))!!.stale)
        put("a.example", ttl = 10)
        val fresh = cache.get(key("a.example"))!!
        assertFalse(fresh.stale)
        assertEquals(
            10L,
            fresh.message.answers
                .single()
                .ttl,
        )
    }

    @Test
    fun keyIgnoresCaseButNotTypeOrEdns() {
        assertEquals(key("A.Example."), key("a.example"))
        assertNotEquals(AnswerCache.keyFor(TestDns.message("a.example", DnsType.AAAA)), key("a.example"))
        assertNotEquals(AnswerCache.keyFor(TestDns.message("a.example", udpSize = 1232)), key("a.example"))
    }

    @Test
    fun negativeAnswerUsesTheSoaMinimum() {
        val soaData = ByteArray(2 + 20).also { it[it.size - 1] = 30 }
        val soa = DnsRecord("example", DnsType.SOA, DnsClass.IN, 900, RecordData.Raw(soaData))
        val nx = DnsMessage(0, DnsFlags.QR or DnsRcode.NXDOMAIN, TestDns.message("x.example").questions, authorities = listOf(soa))
        assertEquals(30L, AnswerCache.cacheTtl(nx))
    }

    @Test
    fun doesNotCacheErrorsTruncationOrZeroTtl() {
        val q = TestDns.message("a.example")
        assertNull(AnswerCache.cacheTtl(DnsMessage(0, DnsFlags.QR or DnsRcode.SERVFAIL, q.questions)))
        assertNull(AnswerCache.cacheTtl(answer("a.example").let { it.copy(flags = it.flags or DnsFlags.TC) }))
        assertNull(AnswerCache.cacheTtl(answer("a.example", ttl = 0)))
        assertNull(AnswerCache.cacheTtl(DnsMessage(0, DnsFlags.QR, q.questions)))
    }

    @Test
    fun capsLongTtls() = assertEquals(AnswerCache.MAX_TTL_SECONDS, AnswerCache.cacheTtl(answer("a.example", ttl = 86_400)))
}
