package com.ghadd.core.dns

/** One's complement checksum of RFC 1071, used by IPv4 headers and UDP. */
internal object InternetChecksum {
    /** Adds the big-endian 16-bit words of [bytes] in [from, to) to [sum]. An odd last byte is zero-padded. */
    fun add(
        sum: Long,
        bytes: ByteArray,
        from: Int,
        to: Int,
    ): Long {
        var s = sum
        var i = from
        while (i + 1 < to) {
            s += ((bytes[i].toInt() and 0xff) shl 8) or (bytes[i + 1].toInt() and 0xff)
            i += 2
        }
        if (i < to) s += (bytes[i].toInt() and 0xff) shl 8
        return s
    }

    /** Folds [sum] to 16 bits and complements it. */
    fun finish(sum: Long): Int {
        var s = sum
        while (s ushr 16 != 0L) s = (s and 0xffff) + (s ushr 16)
        return s.inv().toInt() and 0xffff
    }
}
