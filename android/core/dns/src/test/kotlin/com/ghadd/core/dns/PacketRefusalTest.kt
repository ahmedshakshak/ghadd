package com.ghadd.core.dns

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.random.Random

class PacketRefusalTest {
    private fun refuse(packet: String): Refusal = requireNotNull(PacketRefusal.refuse(hex(packet)))

    @Test
    fun `resets an IPv4 SYN byte for byte`() {
        val refusal = refuse(RefusalFixtures.V4_SYN)
        assertEquals(RefusalKind.TCP_RESET, refusal.kind)
        assertEquals(RefusalFixtures.V4_SYN_RST, refusal.packet.toHex())
        assertV4Checksums(refusal.packet, TCP)
    }

    @Test
    fun `resets a segment of an unknown connection with its own ack as our seq`() {
        val refusal = refuse(RefusalFixtures.V4_DATA)
        assertEquals(RefusalFixtures.V4_DATA_RST, refusal.packet.toHex())
        assertV4Checksums(refusal.packet, TCP)
    }

    @Test
    fun `resets an IPv6 SYN byte for byte`() {
        val refusal = refuse(RefusalFixtures.V6_SYN)
        assertEquals(RefusalKind.TCP_RESET, refusal.kind)
        assertEquals(RefusalFixtures.V6_SYN_RST, refusal.packet.toHex())
        assertV6Checksum(refusal.packet, TCP)
    }

    @Test
    fun `answers IPv4 UDP with ICMP port unreachable byte for byte`() {
        val refusal = refuse(RefusalFixtures.V4_QUIC)
        assertEquals(RefusalKind.PORT_UNREACHABLE, refusal.kind)
        assertEquals(RefusalFixtures.V4_QUIC_UNREACHABLE, refusal.packet.toHex())
        assertV4Checksums(refusal.packet, ICMP)
    }

    @Test
    fun `answers IPv6 UDP with ICMPv6 port unreachable byte for byte`() {
        val refusal = refuse(RefusalFixtures.V6_DOQ)
        assertEquals(RefusalKind.PORT_UNREACHABLE, refusal.kind)
        assertEquals(RefusalFixtures.V6_DOQ_UNREACHABLE, refusal.packet.toHex())
        assertV6Checksum(refusal.packet, ICMPV6)
    }

    @Test
    fun `the ack wraps around and counts FIN and data`() {
        val syn = hex(RefusalFixtures.V4_SYN)
        // seq 0xffffffff: SYN counts one, so the ack wraps to 0.
        for (i in 24 until 28) syn[i] = 0xff.toByte()
        assertEquals(0L, u32(refuseBytes(syn), 28))
        // FIN without ACK and 10 data bytes: ack = seq + 11.
        val fin = hex(RefusalFixtures.V4_DATA).also { it[33] = 0x01 }
        val reset = refuseBytes(fin)
        assertEquals(0x01020304L + 11, u32(reset, 28))
        assertEquals(0x14, reset[33].toInt())
        assertV4Checksums(reset, TCP)
    }

    @Test
    fun `skips an IPv6 hop-by-hop header`() {
        val plain = hex(RefusalFixtures.V6_SYN)
        val bytes = plain.copyOfRange(0, 40) + hex("0600010400000000") + plain.copyOfRange(40, plain.size)
        bytes[6] = 0
        bytes[5] = (bytes[5] + 8).toByte()
        assertEquals(RefusalFixtures.V6_SYN_RST, refuseBytes(bytes).toHex())
    }

    @Test
    fun `quotes at most 576 bytes for IPv4 and 1280 for IPv6`() {
        val v4 = bigUdp(IpVersion.V4, 1300)
        val icmp = refuseBytes(v4)
        assertEquals(576, icmp.size)
        assertEquals(v4.copyOf(548).toHex(), icmp.copyOfRange(28, 576).toHex())
        assertV4Checksums(icmp, ICMP)

        val v6 = bigUdp(IpVersion.V6, 1400)
        val icmp6 = refuseBytes(v6)
        assertEquals(1280, icmp6.size)
        assertEquals(v6.copyOf(1232).toHex(), icmp6.copyOfRange(48, 1280).toHex())
        assertV6Checksum(icmp6, ICMPV6)
    }

    @Test
    fun `never refuses resets, ICMP, fragments, multicast or broken headers`() {
        val syn = hex(RefusalFixtures.V4_SYN)
        val udp = hex(RefusalFixtures.V4_QUIC)
        val reset = hex(RefusalFixtures.V4_SYN_RST)
        val unreachable = hex(RefusalFixtures.V4_QUIC_UNREACHABLE)
        val cases =
            mapOf(
                "a reset" to reset,
                "an IPv6 reset" to hex(RefusalFixtures.V6_SYN_RST),
                "ICMP" to unreachable,
                "ICMPv6" to hex(RefusalFixtures.V6_DOQ_UNREACHABLE),
                "a first fragment" to udp.copyOf().also { it[6] = 0x20 },
                "a later fragment" to syn.copyOf().also { it[7] = 0x10 },
                "IPv4 multicast" to udp.copyOf().also { it[16] = 239.toByte() },
                "IPv6 multicast" to hex(RefusalFixtures.V6_DOQ).also { it[24] = 0xff.toByte() },
                "another protocol" to syn.copyOf().also { it[9] = 47 },
                "a short TCP header" to syn.copyOf(39).also { it[3] = 39 },
                "a bad data offset" to syn.copyOf().also { it[32] = 0x40 },
                "a data offset past the end" to syn.copyOf().also { it[32] = 0xf0.toByte() },
                "a total length past the end" to syn.copyOf(30),
                "an empty buffer" to ByteArray(0),
                "an unknown version" to hex("50"),
            )
        for ((name, bytes) in cases) assertNull(PacketRefusal.refuse(bytes), name)
    }

    @Test
    fun `reads only the given length`() {
        val syn = hex(RefusalFixtures.V4_SYN)
        val buffer = syn + ByteArray(50) { 0x55 }
        assertEquals(RefusalFixtures.V4_SYN_RST, requireNotNull(PacketRefusal.refuse(buffer, syn.size)).packet.toHex())
        assertNull(PacketRefusal.refuse(buffer, syn.size - 1))
        assertNull(PacketRefusal.refuse(syn, syn.size + 1))
    }

    @Test
    fun `never throws on random bytes`() {
        val random = Random(26)
        val seeds = listOf(RefusalFixtures.V4_SYN, RefusalFixtures.V6_SYN, RefusalFixtures.V4_QUIC, RefusalFixtures.V6_DOQ).map(::hex)
        repeat(20_000) {
            val bytes =
                if (it % 2 == 0) {
                    random.nextBytes(random.nextInt(0, 120))
                } else {
                    seeds[it % 8 / 2].copyOf().also { b -> repeat(3) { b[random.nextInt(b.size)] = random.nextInt().toByte() } }
                }
            PacketRefusal.refuse(bytes, random.nextInt(0, bytes.size + 1))
        }
    }

    private fun refuseBytes(packet: ByteArray): ByteArray = requireNotNull(PacketRefusal.refuse(packet)).packet

    /** A UDP datagram from the tunnel to a resolver with [size] payload bytes. */
    private fun bigUdp(
        version: IpVersion,
        size: Int,
    ): ByteArray {
        val (source, destination) =
            if (version == IpVersion.V4) {
                hex("0a6fde01") to hex("08080808")
            } else {
                hex("fdc46768616400000000000000000001") to hex("262000fe0000000000000000000000fe")
            }
        return PacketCodec.build(UdpPacket(version, source, destination, 50_000, 443, ByteArray(size) { it.toByte() }))
    }

    private fun assertV4Checksums(
        packet: ByteArray,
        protocol: Int,
    ) {
        assertEquals(0xffff, foldedSum(packet, 0, 20), "IPv4 header checksum")
        assertEquals(protocol, packet[9].toInt())
        val length = packet.size - 20
        val initial =
            if (protocol == ICMP) {
                0L
            } else {
                foldedSum(packet.copyOfRange(12, 20) + byteArrayOf(0, protocol.toByte(), (length ushr 8).toByte(), length.toByte()), 0, 12)
                    .toLong()
            }
        assertEquals(0xffff, foldedSum(packet, 20, packet.size, initial), "transport checksum")
    }

    private fun assertV6Checksum(
        packet: ByteArray,
        protocol: Int,
    ) {
        assertEquals(protocol, packet[6].toInt())
        val length = packet.size - 40
        val pseudo = packet.copyOfRange(8, 40) + byteArrayOf(0, 0, (length ushr 8).toByte(), length.toByte(), 0, 0, 0, protocol.toByte())
        assertEquals(0xffff, foldedSum(packet, 40, packet.size, foldedSum(pseudo, 0, pseudo.size).toLong()), "transport checksum")
    }

    private fun u16(
        b: ByteArray,
        i: Int,
    ) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    private fun u32(
        b: ByteArray,
        i: Int,
    ) = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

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

    private companion object {
        const val ICMP = 1
        const val TCP = 6
        const val ICMPV6 = 58
    }
}
