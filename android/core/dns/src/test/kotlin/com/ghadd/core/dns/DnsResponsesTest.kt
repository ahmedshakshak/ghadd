package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

class DnsResponsesTest {
    private val queryA = parse(DnsFixtures.QUERY_A)
    private val queryHttps = parse(DnsFixtures.QUERY_HTTPS)
    private val adult = Decision.Block("hagezi-nsfw", "adult")
    private val wwwGoogle = "03777777" + "06676f6f676c65" + "03636f6d" + "00"
    private val soaData =
        "056768616464" + "07696e76616c6964" + "00" +
            "0a686f73746d6173746572" + "056768616464" + "07696e76616c6964" + "00" +
            "00000001" + "00000708" + "00000384" + "00093a80" + "0000003c"

    @Test
    fun `blocks A with 0_0_0_0 byte for byte and drops the client's OPT`() {
        val expected =
            "1815" + "8180" + "0001" + "0001" + "0000" + "0000" + wwwGoogle + "00010001" + wwwGoogle + "00010001" + "0000003c" + "0004" +
                "00000000"
        assertEquals(expected, DnsResponses.block(queryA, adult).toByteArray().toHex())
    }

    @Test
    fun `blocks AAAA with the unspecified address`() {
        val query = parse(DnsFixtures.QUERY_AAAA)
        val answer = DnsResponses.block(query, adult).answers.single()
        assertEquals(DnsRecord("www.youtube.com", DnsType.AAAA, DnsClass.IN, 60, RecordData.Aaaa(ip("::") as Inet6Address)), answer)
    }

    @Test
    fun `blocks other types with NODATA and an SOA byte for byte`() {
        val expected =
            "c35d" + "8180" + "0001" + "0000" + "0001" + "0000" + wwwGoogle + "00410001" + wwwGoogle + "00060001" + "0000003c" + "003d" +
                soaData
        assertEquals(expected, DnsResponses.block(queryHttps, adult).toByteArray().toHex())
        assertEquals(expected, DnsResponses.nodata(queryHttps).toByteArray().toHex())
    }

    @Test
    fun `answers bypass blocks with NXDOMAIN`() {
        val response = DnsResponses.block(queryA, Decision.Block("hagezi-doh", Categories.BYPASS))
        assertEquals(DnsRcode.NXDOMAIN, response.rcode)
        assertEquals(emptyList<DnsRecord>(), response.answers)
        assertEquals(DnsType.SOA, response.authorities.single().type)
        assertEquals(DnsResponses.nxdomain(queryA), response)
    }

    @Test
    fun `echoes id, question, opcode, RD and CD and sets RA`() {
        val query = DnsMessage(0xbeef, DnsFlags.CD, listOf(DnsQuestion("Bad.COM", DnsType.A)))
        val response = DnsResponses.block(query, adult)
        assertEquals(0xbeef, response.id)
        assertEquals(DnsFlags.QR or DnsFlags.RA or DnsFlags.CD, response.flags)
        assertEquals(query.questions, response.questions)
        assertEquals("Bad.COM", response.answers.single().name)
        assertEquals(DnsFlags.QR or DnsFlags.RA or DnsFlags.RD or DnsRcode.SERVFAIL, DnsResponses.servfail(queryA).flags)
        assertEquals(DnsRcode.FORMERR, DnsResponses.formErr(queryA).rcode)
    }

    @Test
    fun `rewrites with a CNAME and the target's address`() {
        val response = DnsResponses.rewrite(queryA, "forcesafesearch.google.com", parse(DnsFixtures.RESPONSE_SAFESEARCH_A))
        val expected =
            listOf(
                DnsRecord("www.google.com", DnsType.CNAME, DnsClass.IN, 21600, RecordData.Cname("forcesafesearch.google.com")),
                DnsRecord("forcesafesearch.google.com", DnsType.A, DnsClass.IN, 21600, RecordData.A(ip("216.239.38.120") as Inet4Address)),
            )
        assertEquals(expected, response.answers)
        assertEquals(DnsRcode.NOERROR, response.rcode)
        assertEquals(0x8180, response.flags)
        assertTrue(response.additionals.isEmpty())
        assertEquals(response, DnsMessage.parse(response.toByteArray()))
    }

    @Test
    fun `rewrites AAAA`() {
        val query = DnsMessage(7, DnsFlags.RD, listOf(DnsQuestion("www.google.com", DnsType.AAAA)))
        val response = DnsResponses.rewrite(query, "forcesafesearch.google.com", parse(DnsFixtures.RESPONSE_SAFESEARCH_AAAA))
        assertEquals(RecordData.Aaaa(ip("2001:4860:4802:32::78") as Inet6Address), response.answers[1].data)
    }

    @Test
    fun `keeps the target's CNAME chain and uses the minimum TTL`() {
        val response = DnsResponses.rewrite(queryA, "www.microsoft.com", parse(DnsFixtures.RESPONSE_CNAME_CHAIN))
        assertEquals(
            listOf("www.google.com", "www.microsoft.com", "www.microsoft.com-c-3.edgekey.net", "e13678.dscb.akamaiedge.net"),
            response.answers.map { it.name },
        )
        assertEquals(listOf(DnsType.CNAME, DnsType.CNAME, DnsType.CNAME, DnsType.A), response.answers.map { it.type })
        assertTrue(response.answers.all { it.ttl == 20L })
    }

    @Test
    fun `answers only the CNAME when the target has no records of the type`() {
        val upstream = DnsMessage(1, DnsFlags.QR or DnsFlags.RA, listOf(DnsQuestion("forcesafesearch.google.com", DnsType.A)))
        val response = DnsResponses.rewrite(queryA, "forcesafesearch.google.com", upstream)
        assertEquals(
            DnsRecord("www.google.com", DnsType.CNAME, DnsClass.IN, 60, RecordData.Cname("forcesafesearch.google.com")),
            response.answers.single(),
        )
    }

    @Test
    fun `fails with SERVFAIL when upstream fails or answers another question`() {
        val good = parse(DnsFixtures.RESPONSE_SAFESEARCH_A)
        val failed = good.copy(flags = good.flags or DnsRcode.SERVFAIL, answers = emptyList())
        val wrongType = parse(DnsFixtures.RESPONSE_SAFESEARCH_AAAA)
        val notResponse = good.copy(flags = 0)
        for (upstream in listOf(failed, wrongType, notResponse)) {
            assertEquals(DnsResponses.servfail(queryA), DnsResponses.rewrite(queryA, "forcesafesearch.google.com", upstream))
        }
        assertEquals(DnsResponses.servfail(queryA), DnsResponses.rewrite(queryA, "restrict.youtube.com", good))
    }

    private fun parse(fixture: String) = requireNotNull(DnsMessage.parse(hex(fixture)))

    private fun ip(literal: String) = InetAddress.getByName(literal)
}
