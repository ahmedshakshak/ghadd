package com.ghadd.core.blocklist

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Read-only sorted set of domain hashes backed by a `.ghbl` buffer. Safe for concurrent reads. */
class HashedDomainSet private constructor(
    private val buffer: ByteBuffer,
    val size: Int,
) {
    /** True when [hash] is in the set. */
    fun contains(hash: Long): Boolean {
        var low = 0
        var high = size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            // The file is sorted as unsigned 64-bit values.
            val cmp = java.lang.Long.compareUnsigned(hashAt(mid), hash)
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> return true
            }
        }
        return false
    }

    private fun hashAt(index: Int): Long = buffer.getLong(HEADER_SIZE + index * 8)

    companion object {
        private const val HEADER_SIZE = 16
        private const val VERSION = 1

        /** Validates [source] fully and wraps it. The position and limit of [source] are not changed. */
        fun read(source: ByteBuffer): HashedDomainSet {
            val buffer = source.slice().order(ByteOrder.LITTLE_ENDIAN)
            if (buffer.capacity() < HEADER_SIZE) throw GhblFormatException("File too short for a header")
            val magic = ByteArray(4).also { for (i in 0 until 4) it[i] = buffer.get(i) }
            if (!magic.contentEquals("GHBL".toByteArray(Charsets.US_ASCII))) {
                throw GhblFormatException("Bad magic, expected GHBL")
            }
            val version = buffer.getShort(4).toInt() and 0xffff
            if (version != VERSION) throw GhblFormatException("Unsupported version $version")
            val flags = buffer.getShort(6).toInt() and 0xffff
            if (flags != 0) throw GhblFormatException("Unsupported flags $flags")
            val count = buffer.getLong(8)
            val available = (buffer.capacity() - HEADER_SIZE) / 8L
            if (count < 0 || count > available) {
                throw GhblFormatException("Truncated: header says $count hashes, data holds $available")
            }
            if (buffer.capacity().toLong() != HEADER_SIZE + count * 8) {
                throw GhblFormatException("Size does not match count $count: trailing bytes")
            }
            val set = HashedDomainSet(buffer, count.toInt())
            set.verifyOrder()
            return set
        }
    }

    private fun verifyOrder() {
        for (i in 1 until size) {
            val cmp = java.lang.Long.compareUnsigned(hashAt(i - 1), hashAt(i))
            if (cmp == 0) throw GhblFormatException("Duplicate hash at index $i")
            if (cmp > 0) throw GhblFormatException("Hashes not sorted ascending at index $i")
        }
    }
}
