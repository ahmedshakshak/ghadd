package com.ghadd.core.dns

/** Record types this module names. Any other value is still valid and kept as raw data. */
object DnsType {
    const val A = 1
    const val NS = 2
    const val CNAME = 5
    const val SOA = 6
    const val PTR = 12
    const val MX = 15
    const val TXT = 16
    const val AAAA = 28
    const val OPT = 41
    const val SVCB = 64
    const val HTTPS = 65
}

object DnsClass {
    const val IN = 1
}

/** Response codes (RFC 1035 section 4.1.1). */
object DnsRcode {
    const val NOERROR = 0
    const val FORMERR = 1
    const val SERVFAIL = 2
    const val NXDOMAIN = 3
}

/** Bits of the 16-bit header flags word. */
object DnsFlags {
    const val QR = 0x8000
    const val AA = 0x0400
    const val TC = 0x0200
    const val RD = 0x0100
    const val RA = 0x0080
    const val AD = 0x0020
    const val CD = 0x0010
    const val OPCODE_MASK = 0x7800
    const val RCODE_MASK = 0x000f
}
