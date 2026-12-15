package com.ghadd.core.dns

import java.net.Inet4Address
import java.net.Inet6Address

/** Record data. A, AAAA and CNAME are typed; every other type, including EDNS OPT, is [Raw]. */
sealed interface RecordData {
    data class A(
        val address: Inet4Address,
    ) : RecordData

    data class Aaaa(
        val address: Inet6Address,
    ) : RecordData

    /** [target] uses the same name format as [DnsQuestion.name]. */
    data class Cname(
        val target: String,
    ) : RecordData

    /**
     * Bytes as on the wire. Names inside well-known types (NS, SOA, PTR, MX and others of
     * RFC 3597 section 4) are stored uncompressed, so the bytes stay valid in a new message.
     */
    class Raw(
        val bytes: ByteArray,
    ) : RecordData {
        override fun equals(other: Any?): Boolean = other is Raw && bytes.contentEquals(other.bytes)

        override fun hashCode(): Int = bytes.contentHashCode()

        override fun toString(): String = "Raw(${bytes.size} bytes)"
    }
}
