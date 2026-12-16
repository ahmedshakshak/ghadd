package com.ghadd.core.dns

/**
 * A DNS message (RFC 1035 section 4).
 *
 * Names are dotted strings without the trailing dot; the root is "". Case is kept as on the wire.
 * Label bytes map one to one to chars (ISO-8859-1). A `.` or `\` inside a label is escaped as `\.` or `\\`.
 */
data class DnsMessage(
    val id: Int,
    val flags: Int,
    val questions: List<DnsQuestion> = emptyList(),
    val answers: List<DnsRecord> = emptyList(),
    val authorities: List<DnsRecord> = emptyList(),
    val additionals: List<DnsRecord> = emptyList(),
) {
    init {
        require(id in 0..0xffff) { "Bad id $id" }
        require(flags in 0..0xffff) { "Bad flags $flags" }
    }

    val isResponse: Boolean get() = flags and DnsFlags.QR != 0
    val opcode: Int get() = flags and DnsFlags.OPCODE_MASK ushr 11
    val rcode: Int get() = flags and DnsFlags.RCODE_MASK
    val recursionDesired: Boolean get() = flags and DnsFlags.RD != 0
    val truncated: Boolean get() = flags and DnsFlags.TC != 0

    /** Encodes the message without name compression. */
    fun toByteArray(): ByteArray = DnsWriter.write(this)

    companion object {
        /** Parses [bytes], or returns null if they are not a well-formed message. Never throws. */
        fun parse(bytes: ByteArray): DnsMessage? =
            try {
                DnsReader(bytes).readMessage()
            } catch (_: DnsFormatException) {
                null
            }

        /**
         * A copy of the encoded message [bytes] with each record TTL replaced by [ttl] of it. OPT
         * records keep theirs: that field holds EDNS flags. Name compression stays as it was. Null
         * if the bytes are not a well-formed message.
         */
        fun withTtls(
            bytes: ByteArray,
            ttl: (Long) -> Long,
        ): ByteArray? {
            val offsets =
                try {
                    DnsReader(bytes).ttlOffsets()
                } catch (_: DnsFormatException) {
                    return null
                }
            val out = bytes.copyOf()
            for (at in offsets) {
                var old = 0L
                for (i in 0 until 4) old = (old shl 8) or (out[at + i].toLong() and 0xff)
                val new = ttl(old).coerceIn(0L, 0xffffffffL)
                for (i in 0 until 4) out[at + i] = (new ushr (24 - 8 * i)).toByte()
            }
            return out
        }
    }
}

data class DnsQuestion(
    val name: String,
    val type: Int,
    val dnsClass: Int = DnsClass.IN,
)

/** A resource record. [ttl] is unsigned 32-bit. For OPT, [dnsClass] and [ttl] hold EDNS fields (RFC 6891). */
data class DnsRecord(
    val name: String,
    val type: Int,
    val dnsClass: Int,
    val ttl: Long,
    val data: RecordData,
) {
    init {
        val expected =
            when (data) {
                is RecordData.A -> DnsType.A
                is RecordData.Aaaa -> DnsType.AAAA
                is RecordData.Cname -> DnsType.CNAME
                is RecordData.Raw -> type
            }
        require(type == expected) { "Type $type does not match $data" }
        require(ttl in 0..0xffffffffL) { "Bad TTL $ttl" }
    }
}
