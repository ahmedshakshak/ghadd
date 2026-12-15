package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test
import kotlin.random.Random

class PacketCodecTest {
    private fun parseUdp(
        bytes: ByteArray,
        length: Int = bytes.size,
    ): UdpPacket = assertInstanceOf(PacketParseResult.Udp::class.java, PacketCodec.parse(bytes, length)).packet

    private fun ignoreReason(bytes: ByteArray): IgnoreReason =
        assertInstanceOf(PacketParseResult.Ignore::class.java, PacketCodec.parse(bytes)).reason

    @Test
    fun `parses a real IPv4 DNS query`() {
        val p = parseUdp(hex(PacketFixtures.V4_QUERY))
        assertEquals(IpVersion.V4, p.ipVersion)
        assertArrayEquals(hex("0a6fde02"), p.sourceAddress)
        assertArrayEquals(hex("0a6fde01"), p.destinationAddress)
        assertEquals(41234, p.sourcePort)
        assertEquals(53, p.destinationPort)
        assertArrayEquals(hex(DnsFixtures.QUERY_A), p.payload)
    }

    @Test
    fun `builds the IPv4 reply byte for byte`() {
        val reply = parseUdp(hex(PacketFixtures.V4_QUERY)).reply(hex(DnsFixtures.RESPONSE_SAFESEARCH_A))
        val bytes = PacketCodec.build(reply)
        assertEquals(PacketFixtures.V4_REPLY, bytes.toHex())
        assertEquals(0xffff, foldedSum(bytes, 0, 20), "IPv4 header checksum")
        assertEquals(0xffff, udpSum(bytes, 20, bytes.copyOfRange(12, 16), bytes.copyOfRange(16, 20)), "UDP checksum")
    }

    @Test
    fun `parses a real IPv6 DNS query`() {
        val p = parseUdp(hex(PacketFixtures.V6_QUERY))
        assertEquals(IpVersion.V6, p.ipVersion)
        assertArrayEquals(hex("fd006768616400000000000000000002"), p.sourceAddress)
        assertEquals(41234, p.sourcePort)
        assertArrayEquals(hex(DnsFixtures.QUERY_A), p.payload)
    }

    @Test
    fun `builds the IPv6 reply byte for byte`() {
        val reply = parseUdp(hex(PacketFixtures.V6_QUERY)).reply(hex(DnsFixtures.RESPONSE_SAFESEARCH_A))
        val bytes = PacketCodec.build(reply)
        assertEquals(PacketFixtures.V6_REPLY, bytes.toHex())
        assertEquals(0xffff, udpSum(bytes, 40, bytes.copyOfRange(8, 24), bytes.copyOfRange(24, 40)), "UDP checksum")
    }

    @Test
    fun `round trips both versions`() {
        for (fixture in listOf(PacketFixtures.V4_QUERY, PacketFixtures.V4_REPLY, PacketFixtures.V6_QUERY, PacketFixtures.V6_REPLY)) {
            val p = parseUdp(hex(fixture))
            assertEquals(p, parseUdp(PacketCodec.build(p)))
        }
    }

    @Test
    fun `writes a computed zero UDP checksum as all ones`() {
        val base = UdpPacket(IpVersion.V4, hex("0a000002"), hex("0a000001"), 1000, 53, ByteArray(2))
        val checksum = u16(PacketCodec.build(base), 26)
        // Adding the old checksum as a payload word makes the sum 0xffff, so the new checksum is zero.
        val forced =
            UdpPacket(
                IpVersion.V4,
                base.sourceAddress,
                base.destinationAddress,
                1000,
                53,
                byteArrayOf((checksum ushr 8).toByte(), checksum.toByte()),
            )
        val bytes = PacketCodec.build(forced)
        assertEquals(0xffff, u16(bytes, 26))
        assertEquals(0xffff, udpSum(bytes, 20, forced.sourceAddress, forced.destinationAddress))
    }

    @Test
    fun `ignores bytes after the IPv4 total length`() {
        val packet = hex(PacketFixtures.V4_QUERY)
        val buffer = packet + ByteArray(100) { 0x55 }
        assertArrayEquals(hex(DnsFixtures.QUERY_A), parseUdp(buffer).payload)
        assertArrayEquals(hex(DnsFixtures.QUERY_A), parseUdp(buffer, packet.size).payload)
        assertEquals(IgnoreReason.TRUNCATED, (PacketCodec.parse(buffer, packet.size - 1) as PacketParseResult.Ignore).reason)
    }

    @Test
    fun `skips an IPv6 hop-by-hop header`() {
        val plain = hex(PacketFixtures.V6_QUERY)
        // Next header UDP, length 0 (8 bytes), PadN option filling the rest.
        val hopByHop = hex("1100010400000000")
        val bytes = plain.copyOfRange(0, 40) + hopByHop + plain.copyOfRange(40, plain.size)
        bytes[6] = 0
        bytes[5] = (bytes[5] + 8).toByte()
        assertEquals(parseUdp(plain), parseUdp(bytes))
    }

    @Test
    fun `ignores IPv6 extension headers other than hop-by-hop`() {
        val bytes = hex(PacketFixtures.V6_QUERY)
        bytes[6] = 44
        assertEquals(IgnoreReason.UNSUPPORTED_EXTENSION, ignoreReason(bytes))
    }

    @Test
    fun `ignores non-UDP packets`() {
        val v4 = hex(PacketFixtures.V4_QUERY).also { it[9] = 6 }
        val v6 = hex(PacketFixtures.V6_QUERY).also { it[6] = 58 }
        assertEquals(IgnoreReason.NOT_UDP, ignoreReason(v4))
        assertEquals(IgnoreReason.NOT_UDP, ignoreReason(v6))
    }

    @Test
    fun `ignores IPv4 fragments`() {
        val moreFragments = hex(PacketFixtures.V4_QUERY).also { it[6] = 0x20 }
        val laterFragment = hex(PacketFixtures.V4_QUERY).also { it[7] = 0x10 }
        assertEquals(IgnoreReason.FRAGMENT, ignoreReason(moreFragments))
        assertEquals(IgnoreReason.FRAGMENT, ignoreReason(laterFragment))
    }

    @Test
    fun `ignores malformed and truncated packets`() {
        val v4 = hex(PacketFixtures.V4_QUERY)
        val v6 = hex(PacketFixtures.V6_QUERY)
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(ByteArray(0)))
        assertEquals(IgnoreReason.UNKNOWN_VERSION, ignoreReason(hex("50")))
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(v4.copyOf(19)))
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(v4.copyOf(v4.size - 1)))
        assertEquals(IgnoreReason.MALFORMED, ignoreReason(v4.copyOf().also { it[0] = 0x44 }))
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(v4.copyOf().also { it[25] = 0x40 }))
        assertEquals(IgnoreReason.MALFORMED, ignoreReason(v4.copyOf().also { it[25] = 0x07 }))
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(v6.copyOf(39)))
        assertEquals(IgnoreReason.TRUNCATED, ignoreReason(v6.copyOf(v6.size - 1)))
        assertEquals(IgnoreReason.MALFORMED, ignoreReason(v6.copyOf().also { it[5] = 0 }))
    }

    @Test
    fun `never throws on random bytes`() {
        val random = Random(4)
        val seeds = listOf(hex(PacketFixtures.V4_QUERY), hex(PacketFixtures.V6_QUERY))
        repeat(20_000) {
            val bytes =
                if (it % 2 == 0) {
                    random.nextBytes(random.nextInt(0, 120))
                } else {
                    seeds[it % 4 / 2].copyOf().also { b -> repeat(3) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }
                }
            PacketCodec.parse(bytes, random.nextInt(0, bytes.size + 1))
        }
    }

    private fun u16(
        b: ByteArray,
        i: Int,
    ) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    /** Sum of 16-bit words, folded. A correct checksum makes it 0xffff. */
    private fun foldedSum(
        b: ByteArray,
        from: Int,
        to: Int,
        initial: Long = 0,
    ): Int {
        val padded = b.copyOf(to + 1)
        var s = initial
        for (i in from until to step 2) s += u16(padded, i)
        while (s ushr 16 != 0L) s = (s and 0xffff) + (s ushr 16)
        return s.toInt()
    }

    private fun udpSum(
        b: ByteArray,
        start: Int,
        source: ByteArray,
        destination: ByteArray,
    ): Int {
        val length = b.size - start
        val pseudo = source + destination + byteArrayOf(0, 17, (length ushr 8).toByte(), length.toByte())
        return foldedSum(b, start, b.size, foldedSum(pseudo, 0, pseudo.size).toLong())
    }
}
