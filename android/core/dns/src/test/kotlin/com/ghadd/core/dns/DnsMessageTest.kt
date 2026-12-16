package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetAddress

class DnsMessageTest {
    private fun parse(hexString: String): DnsMessage = requireNotNull(DnsMessage.parse(hex(hexString)))

    private val opt = DnsRecord("", DnsType.OPT, 4096, 0, RecordData.Raw(ByteArray(0)))

    @Test
    fun `parses a real A query`() {
        val m = parse(DnsFixtures.QUERY_A)
        assertEquals(0x1815, m.id)
        assertFalse(m.isResponse)
        assertTrue(m.recursionDesired)
        assertEquals(0, m.opcode)
        assertEquals(listOf(DnsQuestion("www.google.com", DnsType.A)), m.questions)
        assertEquals(listOf(opt), m.additionals)
    }

    @ParameterizedTest
    @ValueSource(strings = [DnsFixtures.QUERY_A, DnsFixtures.QUERY_AAAA, DnsFixtures.QUERY_HTTPS])
    fun `re-encodes real queries byte for byte`(fixture: String) = assertEquals(fixture, parse(fixture).toByteArray().toHex())

    @Test
    fun `builds the captured query from scratch`() {
        val m = DnsMessage(0x1815, DnsFlags.RD or DnsFlags.AD, listOf(DnsQuestion("www.google.com", DnsType.A)), additionals = listOf(opt))
        assertEquals(DnsFixtures.QUERY_A, m.toByteArray().toHex())
    }

    @Test
    fun `reads question types`() {
        assertEquals(DnsQuestion("www.youtube.com", DnsType.AAAA), parse(DnsFixtures.QUERY_AAAA).questions.single())
        assertEquals(DnsQuestion("www.google.com", DnsType.HTTPS), parse(DnsFixtures.QUERY_HTTPS).questions.single())
    }

    @Test
    fun `follows compression in a real CNAME chain`() {
        val m = parse(DnsFixtures.RESPONSE_CNAME_CHAIN)
        assertTrue(m.isResponse)
        assertEquals(DnsRcode.NOERROR, m.rcode)
        val expected =
            listOf(
                DnsRecord("www.microsoft.com", DnsType.CNAME, DnsClass.IN, 1651, RecordData.Cname("www.microsoft.com-c-3.edgekey.net")),
                DnsRecord(
                    "www.microsoft.com-c-3.edgekey.net",
                    DnsType.CNAME,
                    DnsClass.IN,
                    847,
                    RecordData.Cname("e13678.dscb.akamaiedge.net"),
                ),
                DnsRecord("e13678.dscb.akamaiedge.net", DnsType.A, DnsClass.IN, 20, a("2.16.189.232")),
            )
        assertEquals(expected, m.answers)
        assertEquals(512, m.additionals.single().dnsClass)
    }

    @Test
    fun `round trips a compressed response without compression`() {
        val m = parse(DnsFixtures.RESPONSE_CNAME_CHAIN)
        val bytes = m.toByteArray()
        assertTrue(bytes.size > hex(DnsFixtures.RESPONSE_CNAME_CHAIN).size)
        assertEquals(m, DnsMessage.parse(bytes))
    }

    @Test
    fun `keeps unknown record data raw`() {
        val record = parse(DnsFixtures.RESPONSE_HTTPS).answers.single()
        assertEquals(DnsType.HTTPS, record.type)
        assertEquals(RecordData.Raw(hex("00010000010006026832026833")), record.data)
    }

    @Test
    fun `reads AAAA records`() {
        val record = parse(DnsFixtures.RESPONSE_SAFESEARCH_AAAA).answers.single()
        assertEquals(RecordData.Aaaa(InetAddress.getByName("2001:4860:4802:32::78") as java.net.Inet6Address), record.data)
        assertEquals(21600, record.ttl)
    }

    @Test
    fun `expands compressed names inside well-known record data`() {
        // MX for example.com with exchange "mail" + pointer to example.com at offset 12.
        val bytes =
            hex(
                "000181800001000100000000076578616d706c6503636f6d00000f0001" +
                    "c00c000f00010000003c0009000a046d61696cc00c",
            )
        val mx = requireNotNull(DnsMessage.parse(bytes)).answers.single()
        assertEquals(RecordData.Raw(hex("000a046d61696c076578616d706c6503636f6d00")), mx.data)
    }

    @Test
    fun `escapes dots and backslashes inside labels`() {
        val bytes = hex("000001000001000000000000" + "03612e62015c03636f6d00" + "00010001")
        val m = requireNotNull(DnsMessage.parse(bytes))
        assertEquals("a\\.b.\\\\.com", m.questions.single().name)
        assertEquals(bytes.toHex(), m.toByteArray().toHex())
    }

    @Test
    fun `rejects compression loops and forward pointers`() {
        val header = "000001000001000000000000"
        assertNull(DnsMessage.parse(hex(header + "c00c00010001")), "pointer to itself")
        assertNull(DnsMessage.parse(hex(header + "c00e" + "c00c" + "00010001")), "forward pointer")
        assertNull(DnsMessage.parse(hex(header + "0161c00c00010001")), "pointer back into the same name")
        assertNull(DnsMessage.parse(hex(header + "4161" + "00010001")), "extended label type")
    }

    @Test
    fun `rejects names longer than 255 bytes`() {
        val label = "3f" + "61".repeat(63)
        assertNull(DnsMessage.parse(hex("000001000001000000000000" + label.repeat(4) + "00" + "00010001")))
    }

    @Test
    fun `rejects every truncation of a real response`() {
        val bytes = hex(DnsFixtures.RESPONSE_CNAME_CHAIN)
        for (n in 0 until bytes.size) assertNull(DnsMessage.parse(bytes.copyOf(n)), "length $n")
    }

    @Test
    fun `rejects bad address and CNAME lengths`() {
        val header = "000081800001000100000000" + "0161" + "00" + "00010001"
        assertNull(DnsMessage.parse(hex(header + "c00c" + "00010001" + "0000003c" + "0005" + "0102030405")))
        assertNull(DnsMessage.parse(hex(header + "c00c" + "00050001" + "0000003c" + "0004" + "016200" + "00")))
    }

    @Test
    fun `refuses to encode invalid names`() {
        for (name in listOf("a..b", ".a", "a".repeat(64) + ".com", List(130) { "a" }.joinToString("."), "cafā.com")) {
            assertThrows<IllegalArgumentException>(name) { DnsMessage(1, 0, listOf(DnsQuestion(name, DnsType.A))).toByteArray() }
        }
    }

    @Test
    fun `encodes root and trailing dots`() {
        assertEquals("00", DnsWriter.encodeName("").toHex())
        assertEquals("00", DnsWriter.encodeName(".").toHex())
        assertEquals("016100", DnsWriter.encodeName("a.").toHex())
    }

    private fun a(ip: String) = RecordData.A(InetAddress.getByName(ip) as java.net.Inet4Address)

    @Test
    fun `rewrites record TTLs in place and leaves OPT alone`() {
        val a =
            DnsRecord(
                "www.example.org",
                DnsType.A,
                DnsClass.IN,
                300,
                RecordData.A(InetAddress.getByName("192.0.2.1") as java.net.Inet4Address),
            )
        val bytes =
            DnsMessage(
                7,
                DnsFlags.QR,
                listOf(DnsQuestion("www.example.org", DnsType.A)),
                answers = listOf(a),
                additionals = listOf(opt),
            ).toByteArray()
        val out = requireNotNull(DnsMessage.withTtls(bytes) { it - 100 })
        val parsed = requireNotNull(DnsMessage.parse(out))
        assertEquals(200L, parsed.answers.single().ttl)
        assertEquals(opt, parsed.additionals.single())
        assertEquals(bytes.size, out.size)
        assertNull(DnsMessage.withTtls(bytes.copyOf(bytes.size - 3)) { it })
    }
}
