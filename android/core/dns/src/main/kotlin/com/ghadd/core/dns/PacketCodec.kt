package com.ghadd.core.dns

import com.ghadd.core.dns.IgnoreReason.FRAGMENT
import com.ghadd.core.dns.IgnoreReason.MALFORMED
import com.ghadd.core.dns.IgnoreReason.NOT_UDP
import com.ghadd.core.dns.IgnoreReason.TRUNCATED
import com.ghadd.core.dns.IgnoreReason.UNKNOWN_VERSION
import com.ghadd.core.dns.IgnoreReason.UNSUPPORTED_EXTENSION

/** Reads and writes IPv4 and IPv6 packets that carry UDP, as seen on the VPN tunnel. */
object PacketCodec {
    private const val UDP = 17
    private const val HOP_BY_HOP = 0
    private const val IPV4_HEADER = 20
    private const val IPV6_HEADER = 40
    private const val UDP_HEADER = 8
    private const val TTL = 64

    // IPv6 extension headers (RFC 8200, IANA "IPv6 Extension Header Types").
    private val extensionHeaders = setOf(0, 43, 44, 50, 51, 60, 135, 139, 140, 253, 254)

    /** Parses the first [length] bytes of [packet]. Never throws on bad content. */
    fun parse(
        packet: ByteArray,
        length: Int = packet.size,
    ): PacketParseResult {
        require(length in 0..packet.size) { "length $length outside buffer of ${packet.size}" }
        if (length < 1) return PacketParseResult.Ignore(TRUNCATED)
        return when (packet[0].toInt() and 0xff ushr 4) {
            4 -> parseV4(packet, length)
            6 -> parseV6(packet, length)
            else -> PacketParseResult.Ignore(UNKNOWN_VERSION)
        }
    }

    /** Writes [packet] with correct lengths and checksums. */
    fun build(packet: UdpPacket): ByteArray =
        when (packet.ipVersion) {
            IpVersion.V4 -> buildV4(packet)
            IpVersion.V6 -> buildV6(packet)
        }

    private fun parseV4(
        b: ByteArray,
        length: Int,
    ): PacketParseResult {
        if (length < IPV4_HEADER) return PacketParseResult.Ignore(TRUNCATED)
        val headerLength = (b[0].toInt() and 0x0f) * 4
        val totalLength = u16(b, 2)
        if (headerLength < IPV4_HEADER || totalLength < headerLength) return PacketParseResult.Ignore(MALFORMED)
        if (totalLength > length) return PacketParseResult.Ignore(TRUNCATED)
        // More-fragments flag or a non-zero fragment offset.
        if (u16(b, 6) and 0x3fff != 0) return PacketParseResult.Ignore(FRAGMENT)
        if (b[9].toInt() and 0xff != UDP) return PacketParseResult.Ignore(NOT_UDP)
        return parseUdp(b, IpVersion.V4, b.copyOfRange(12, 16), b.copyOfRange(16, 20), headerLength, totalLength)
    }

    private fun parseV6(
        b: ByteArray,
        length: Int,
    ): PacketParseResult {
        if (length < IPV6_HEADER) return PacketParseResult.Ignore(TRUNCATED)
        val payloadLength = u16(b, 4)
        // Zero means a jumbogram (RFC 2675), which never carries DNS.
        if (payloadLength == 0) return PacketParseResult.Ignore(MALFORMED)
        val end = IPV6_HEADER + payloadLength
        if (end > length) return PacketParseResult.Ignore(TRUNCATED)
        var next = b[6].toInt() and 0xff
        var offset = IPV6_HEADER
        if (next == HOP_BY_HOP) {
            if (offset + 8 > end) return PacketParseResult.Ignore(TRUNCATED)
            next = b[offset].toInt() and 0xff
            offset += ((b[offset + 1].toInt() and 0xff) + 1) * 8
            if (offset > end) return PacketParseResult.Ignore(TRUNCATED)
        }
        if (next != UDP) {
            return PacketParseResult.Ignore(if (next in extensionHeaders) UNSUPPORTED_EXTENSION else NOT_UDP)
        }
        return parseUdp(b, IpVersion.V6, b.copyOfRange(8, 24), b.copyOfRange(24, 40), offset, end)
    }

    private fun parseUdp(
        b: ByteArray,
        version: IpVersion,
        source: ByteArray,
        destination: ByteArray,
        start: Int,
        end: Int,
    ): PacketParseResult {
        if (end - start < UDP_HEADER) return PacketParseResult.Ignore(TRUNCATED)
        val udpLength = u16(b, start + 4)
        if (udpLength < UDP_HEADER) return PacketParseResult.Ignore(MALFORMED)
        if (udpLength > end - start) return PacketParseResult.Ignore(TRUNCATED)
        val payload = b.copyOfRange(start + UDP_HEADER, start + udpLength)
        return PacketParseResult.Udp(UdpPacket(version, source, destination, u16(b, start), u16(b, start + 2), payload))
    }

    private fun buildV4(p: UdpPacket): ByteArray {
        val total = IPV4_HEADER + UDP_HEADER + p.payload.size
        require(total <= 0xffff) { "Payload too large for IPv4: ${p.payload.size}" }
        val out = ByteArray(total)
        out[0] = 0x45
        put16(out, 2, total)
        // Identification 0 with Don't Fragment set (RFC 6864).
        put16(out, 6, 0x4000)
        out[8] = TTL.toByte()
        out[9] = UDP.toByte()
        p.sourceAddress.copyInto(out, 12)
        p.destinationAddress.copyInto(out, 16)
        put16(out, 10, InternetChecksum.finish(InternetChecksum.add(0, out, 0, IPV4_HEADER)))
        writeUdp(out, IPV4_HEADER, p, pseudoHeaderSum(p, UDP_HEADER + p.payload.size))
        return out
    }

    private fun buildV6(p: UdpPacket): ByteArray {
        val udpLength = UDP_HEADER + p.payload.size
        require(udpLength <= 0xffff) { "Payload too large for IPv6: ${p.payload.size}" }
        val out = ByteArray(IPV6_HEADER + udpLength)
        out[0] = 0x60
        put16(out, 4, udpLength)
        out[6] = UDP.toByte()
        out[7] = TTL.toByte()
        p.sourceAddress.copyInto(out, 8)
        p.destinationAddress.copyInto(out, 24)
        writeUdp(out, IPV6_HEADER, p, pseudoHeaderSum(p, udpLength))
        return out
    }

    // The pseudo-header sum is the same shape for IPv4 (RFC 768) and IPv6 (RFC 8200 section 8.1).
    private fun pseudoHeaderSum(
        p: UdpPacket,
        udpLength: Int,
    ): Long {
        var sum = InternetChecksum.add(0, p.sourceAddress, 0, p.sourceAddress.size)
        sum = InternetChecksum.add(sum, p.destinationAddress, 0, p.destinationAddress.size)
        return sum + UDP + udpLength
    }

    private fun writeUdp(
        out: ByteArray,
        start: Int,
        p: UdpPacket,
        pseudoSum: Long,
    ) {
        val udpLength = UDP_HEADER + p.payload.size
        put16(out, start, p.sourcePort)
        put16(out, start + 2, p.destinationPort)
        put16(out, start + 4, udpLength)
        p.payload.copyInto(out, start + UDP_HEADER)
        val checksum = InternetChecksum.finish(InternetChecksum.add(pseudoSum, out, start, start + udpLength))
        // A computed zero is sent as all ones; zero means "no checksum" (RFC 768).
        put16(out, start + 6, if (checksum == 0) 0xffff else checksum)
    }

    private fun u16(
        b: ByteArray,
        i: Int,
    ): Int = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    private fun put16(
        b: ByteArray,
        i: Int,
        v: Int,
    ) {
        b[i] = (v ushr 8).toByte()
        b[i + 1] = v.toByte()
    }
}
