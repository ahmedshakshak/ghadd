package com.ghadd.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** Decision 0048: the address check before a test lookup. */
class DnsServerUrlTest {
    private fun valid(input: String): DnsServerUrl = (DnsServerUrl.check(input) as DnsServerUrlCheck.Valid).server

    private fun problem(input: String): DnsServerUrlProblem? = (DnsServerUrl.check(input) as? DnsServerUrlCheck.Invalid)?.problem

    @Test
    fun `a name with a path is valid and kept in its normal form`() {
        assertEquals(DnsServerUrl("https://dns.example.com/dns-query", "dns.example.com"), valid("https://dns.example.com/dns-query"))
        assertEquals("https://dns.example.com/dns-query", valid("  HTTPS://DNS.Example.COM/dns-query  ").url)
        assertEquals("https://dns.example.com/Path/abc123", valid("https://dns.example.com/Path/abc123").url)
    }

    @Test
    fun `a port is kept unless it is 443`() {
        assertEquals("https://dns.example.com:8443/dns-query", valid("https://dns.example.com:8443/dns-query").url)
        assertEquals("https://dns.example.com/dns-query", valid("https://dns.example.com:443/dns-query").url)
    }

    @Test
    fun `IP literals are valid`() {
        assertEquals(DnsServerUrl("https://192.0.2.53/dns-query", "192.0.2.53"), valid("https://192.0.2.53/dns-query"))
        assertEquals(DnsServerUrl("https://[2001:db8::53]/dns-query", "2001:db8::53"), valid("https://[2001:DB8::53]/dns-query"))
        assertEquals("https://[2001:db8::53]:8443/q", valid("https://[2001:db8::53]:8443/q").url)
        assertEquals("::ffff:192.0.2.1", valid("https://[::ffff:192.0.2.1]/q").host)
    }

    @Test
    fun `the RFC 8484 template suffix is dropped`() {
        assertEquals("https://dns.example.com/dns-query", valid("https://dns.example.com/dns-query{?dns}").url)
    }

    @Test
    fun `names in other scripts become their ASCII form`() {
        assertEquals("xn--mgbh0fb.example", valid("https://مثال.example/dns-query").host)
    }

    @Test
    fun `only https is accepted`() {
        assertEquals(DnsServerUrlProblem.NOT_HTTPS, problem("http://dns.example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.NOT_HTTPS, problem("tls://dns.example.com"))
        assertEquals(DnsServerUrlProblem.NOT_HTTPS, problem("https:/dns.example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.NOT_HTTPS, problem("sdns:AgcAAAAAAAAA"))
    }

    @Test
    fun `an address with no protocol gets https`() {
        assertEquals("https://dns.example.com/dns-query", valid(" dns.example.com/dns-query{?dns} ").url)
        assertEquals("https://dns.example.com:8443/dns-query", valid("dns.example.com:8443/dns-query").url)
        assertEquals("https://router:8443/dns-query", valid("router:8443/dns-query").url)
        assertEquals("https://192.0.2.53/dns-query", valid("192.0.2.53/dns-query").url)
        assertEquals("https://[2001:db8::53]/dns-query", valid("[2001:db8::53]/dns-query").url)
        assertEquals(DnsServerUrlProblem.NO_PATH, problem("dns.example.com"))
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("dns.example.com:/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("fe80::1/dns-query"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("not an address"))
    }

    @Test
    fun `an empty address is refused`() {
        assertEquals(DnsServerUrlProblem.EMPTY, problem(""))
        assertEquals(DnsServerUrlProblem.EMPTY, problem("   "))
    }

    @Test
    fun `a path is required`() {
        assertEquals(DnsServerUrlProblem.NO_PATH, problem("https://dns.example.com"))
        assertEquals(DnsServerUrlProblem.NO_PATH, problem("https://dns.example.com/"))
        assertEquals(DnsServerUrlProblem.NO_PATH, problem("https://dns.example.com:8443"))
    }

    @Test
    fun `bad hosts are refused`() {
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https:///dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://dns..example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://-dns.example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://dns_x.example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://192.0.2.300/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://2001:db8::53/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://[2001:db8::53/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://[dns.example.com]/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://[1:2:3:4:5:6:7:8:9]/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://[2001:db8::53]x/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_HOST, problem("https://${"a".repeat(64)}.example/dns-query"))
    }

    @Test
    fun `bad ports are refused`() {
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("https://dns.example.com:0/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("https://dns.example.com:65536/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("https://dns.example.com:/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("https://dns.example.com:+443/dns-query"))
        assertEquals(DnsServerUrlProblem.BAD_PORT, problem("https://[2001:db8::53]:99999/dns-query"))
    }

    @Test
    fun `spaces, user names, queries, fragments and long addresses are refused`() {
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/dns query"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://user:pass@dns.example.com/dns-query"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/dns-query?dns=x"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/dns-query#x"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/dns-query/%zz"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/<x>"))
        assertEquals(DnsServerUrlProblem.INVALID, problem("https://dns.example.com/" + "a".repeat(DnsServerUrl.MAX_LENGTH)))
    }

    @Test
    fun `a stored address is parsed again, and a broken one reads as none`() {
        assertEquals("dns.example.com", DnsServerUrl.parse("https://dns.example.com/dns-query")?.host)
        assertNull(DnsServerUrl.parse("http://dns.example.com/dns-query"))
        assertNull(DnsServerUrl.parse(null))
    }
}
