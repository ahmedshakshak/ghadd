package com.ghadd.core.dns

/** Outcome of [PacketCodec.parse]: a [Udp] datagram, or a packet to [Ignore]. */
sealed interface PacketParseResult {
    data class Udp(
        val packet: UdpPacket,
    ) : PacketParseResult

    data class Ignore(
        val reason: IgnoreReason,
    ) : PacketParseResult
}

/** Why a tunnel packet was not parsed. */
enum class IgnoreReason {
    /** The buffer ends before a header or length says it should. */
    TRUNCATED,

    /** A header field has an impossible value. */
    MALFORMED,

    /** Neither IPv4 nor IPv6. */
    UNKNOWN_VERSION,

    /** An IPv4 fragment. DNS queries are never fragmented in practice. */
    FRAGMENT,

    /** Not UDP, for example TCP or ICMP. */
    NOT_UDP,

    /** An IPv6 extension header other than one leading hop-by-hop header. */
    UNSUPPORTED_EXTENSION,
}
