package com.ghadd.core.dns

/** How [PacketRefusal.refuse] answered a packet. */
enum class RefusalKind {
    /** A TCP reset for a TCP segment. */
    TCP_RESET,

    /** An ICMP or ICMPv6 "port unreachable" for a UDP datagram. */
    PORT_UNREACHABLE,
}

/** The packet to write back to the tunnel, and what it is. */
class Refusal(
    val kind: RefusalKind,
    val packet: ByteArray,
)

/**
 * Tells a sender at once that nobody listens (decision 0028, amended for item 26). The tunnel
 * routes public resolver IPs, so encrypted DNS to them must fail. A dropped packet makes the
 * client wait for a timeout before it falls back; a refusal makes it fall back at once.
 *
 * - TCP: a reset, as a closed port answers (RFC 9293 section 3.10.7.1).
 * - UDP: ICMP port unreachable (RFC 792), quoting as much of the datagram as fits in 576 bytes
 *   (RFC 1812 section 4.3.2.3); for IPv6, ICMPv6 port unreachable (RFC 4443 section 3.1), quoting
 *   up to the minimum IPv6 MTU of 1280 bytes.
 *
 * Never refuses a reset, an ICMP message, a fragment or a multicast destination (RFC 1122 section
 * 3.2.2). Never throws on bad content.
 */
object PacketRefusal {
    private const val ICMP = 1
    private const val TCP = 6
    private const val UDP = 17
    private const val ICMPV6 = 58
    private const val HOP_BY_HOP = 0
    private const val IPV4_HEADER = 20
    private const val IPV6_HEADER = 40
    private const val TCP_HEADER = 20
    private const val ICMP_HEADER = 8
    private const val TTL = 64

    private const val TCP_FIN = 0x01
    private const val TCP_SYN = 0x02
    private const val TCP_RST = 0x04
    private const val TCP_ACK = 0x10

    /** Largest ICMP error for IPv4 (RFC 1812) and ICMPv6 error (RFC 4443). */
    private const val IPV4_ERROR_LIMIT = 576
    private const val IPV6_ERROR_LIMIT = 1280

    /** The refusal for the first [length] bytes of [packet], or null when it gets none. */
    fun refuse(
        packet: ByteArray,
        length: Int = packet.size,
    ): Refusal? {
        if (length < 1 || length > packet.size) return null
        val ip =
            when (packet[0].toInt() and 0xff ushr 4) {
                4 -> parseV4(packet, length)
                6 -> parseV6(packet, length)
                else -> null
            } ?: return null
        return when (ip.protocol) {
            TCP -> reset(packet, ip)?.let { Refusal(RefusalKind.TCP_RESET, it) }
            UDP -> unreachable(packet, ip)?.let { Refusal(RefusalKind.PORT_UNREACHABLE, it) }
            else -> null
        }
    }

    /** The parts of an IP header a refusal needs. [end] is where the packet ends. */
    private class Ip(
        val v6: Boolean,
        val source: ByteArray,
        val destination: ByteArray,
        val protocol: Int,
        val transport: Int,
        val end: Int,
    )

    private fun parseV4(
        b: ByteArray,
        length: Int,
    ): Ip? {
        if (length < IPV4_HEADER) return null
        val headerLength = (b[0].toInt() and 0x0f) * 4
        val total = u16(b, 2)
        if (headerLength < IPV4_HEADER || total < headerLength || total > length) return null
        if (u16(b, 6) and 0x3fff != 0) return null
        // Multicast (224/4) and limited broadcast never get an error.
        if (b[16].toInt() and 0xff >= 224) return null
        return Ip(false, b.copyOfRange(12, 16), b.copyOfRange(16, 20), b[9].toInt() and 0xff, headerLength, total)
    }

    private fun parseV6(
        b: ByteArray,
        length: Int,
    ): Ip? {
        if (length < IPV6_HEADER) return null
        val end = IPV6_HEADER + u16(b, 4)
        if (end == IPV6_HEADER || end > length) return null
        if (b[24].toInt() and 0xff == 0xff) return null
        var next = b[6].toInt() and 0xff
        var offset = IPV6_HEADER
        if (next == HOP_BY_HOP) {
            if (offset + 8 > end) return null
            next = b[offset].toInt() and 0xff
            offset += ((b[offset + 1].toInt() and 0xff) + 1) * 8
            if (offset > end) return null
        }
        return Ip(true, b.copyOfRange(8, 24), b.copyOfRange(24, 40), next, offset, end)
    }

    private fun reset(
        b: ByteArray,
        ip: Ip,
    ): ByteArray? {
        val start = ip.transport
        if (ip.end - start < TCP_HEADER) return null
        val dataOffset = (b[start + 12].toInt() and 0xff ushr 4) * 4
        if (dataOffset < TCP_HEADER || dataOffset > ip.end - start) return null
        val flags = b[start + 13].toInt() and 0xff
        if (flags and TCP_RST != 0) return null
        val segment = ByteArray(TCP_HEADER)
        put16(segment, 0, u16(b, start + 2))
        put16(segment, 2, u16(b, start))
        if (flags and TCP_ACK != 0) {
            // Our sequence number is their acknowledgment; no ACK of our own.
            put32(segment, 4, u32(b, start + 8))
            segment[13] = TCP_RST.toByte()
        } else {
            // Acknowledge everything they sent; SYN and FIN count as one each.
            var length = (ip.end - start - dataOffset).toLong()
            if (flags and TCP_SYN != 0) length++
            if (flags and TCP_FIN != 0) length++
            put32(segment, 8, (u32(b, start + 4) + length) and 0xffffffffL)
            segment[13] = (TCP_RST or TCP_ACK).toByte()
        }
        segment[12] = (TCP_HEADER / 4 shl 4).toByte()
        val pseudo = pseudoHeaderSum(ip.destination, ip.source, TCP, TCP_HEADER)
        put16(segment, 16, InternetChecksum.finish(InternetChecksum.add(pseudo, segment, 0, TCP_HEADER)))
        return wrap(ip, TCP, segment)
    }

    private fun unreachable(
        b: ByteArray,
        ip: Ip,
    ): ByteArray? {
        if (ip.end - ip.transport < 8) return null
        val headers = if (ip.v6) IPV6_HEADER + ICMP_HEADER else IPV4_HEADER + ICMP_HEADER
        val limit = if (ip.v6) IPV6_ERROR_LIMIT else IPV4_ERROR_LIMIT
        val quote = minOf(ip.end, limit - headers)
        val message = ByteArray(ICMP_HEADER + quote)
        if (ip.v6) {
            // Destination unreachable, port unreachable (RFC 4443 section 3.1).
            message[0] = 1
            message[1] = 4
        } else {
            // Destination unreachable, port unreachable (RFC 792).
            message[0] = 3
            message[1] = 3
        }
        b.copyInto(message, ICMP_HEADER, 0, quote)
        // ICMPv6 sums a pseudo-header (RFC 4443 section 2.3); ICMP for IPv4 does not.
        val initial = if (ip.v6) pseudoHeaderSum(ip.destination, ip.source, ICMPV6, message.size) else 0L
        put16(message, 2, InternetChecksum.finish(InternetChecksum.add(initial, message, 0, message.size)))
        return wrap(ip, if (ip.v6) ICMPV6 else ICMP, message)
    }

    /** Puts [payload] in an IP packet from the original destination back to its source. */
    private fun wrap(
        ip: Ip,
        protocol: Int,
        payload: ByteArray,
    ): ByteArray {
        if (ip.v6) {
            val out = ByteArray(IPV6_HEADER + payload.size)
            out[0] = 0x60
            put16(out, 4, payload.size)
            out[6] = protocol.toByte()
            out[7] = TTL.toByte()
            ip.destination.copyInto(out, 8)
            ip.source.copyInto(out, 24)
            payload.copyInto(out, IPV6_HEADER)
            return out
        }
        val out = ByteArray(IPV4_HEADER + payload.size)
        out[0] = 0x45
        put16(out, 2, out.size)
        // Identification 0 with Don't Fragment set (RFC 6864), as in PacketCodec.
        put16(out, 6, 0x4000)
        out[8] = TTL.toByte()
        out[9] = protocol.toByte()
        ip.destination.copyInto(out, 12)
        ip.source.copyInto(out, 16)
        put16(out, 10, InternetChecksum.finish(InternetChecksum.add(0, out, 0, IPV4_HEADER)))
        payload.copyInto(out, IPV4_HEADER)
        return out
    }

    // The same shape for IPv4 (RFC 9293 section 3.1) and IPv6 (RFC 8200 section 8.1) while length < 65536.
    private fun pseudoHeaderSum(
        source: ByteArray,
        destination: ByteArray,
        protocol: Int,
        length: Int,
    ): Long {
        var sum = InternetChecksum.add(0, source, 0, source.size)
        sum = InternetChecksum.add(sum, destination, 0, destination.size)
        return sum + protocol + length
    }

    private fun u16(
        b: ByteArray,
        i: Int,
    ): Int = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)

    private fun u32(
        b: ByteArray,
        i: Int,
    ): Long = (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()

    private fun put16(
        b: ByteArray,
        i: Int,
        v: Int,
    ) {
        b[i] = (v ushr 8).toByte()
        b[i + 1] = v.toByte()
    }

    private fun put32(
        b: ByteArray,
        i: Int,
        v: Long,
    ) {
        put16(b, i, (v ushr 16).toInt() and 0xffff)
        put16(b, i + 2, v.toInt() and 0xffff)
    }
}
