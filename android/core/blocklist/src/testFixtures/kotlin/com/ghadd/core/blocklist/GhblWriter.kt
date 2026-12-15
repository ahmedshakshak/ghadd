package com.ghadd.core.blocklist

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Test helper: builds `.ghbl` bytes (`docs/architecture/blocklist-format.md`).
 * [write] keeps hashes as given, so tests can make bad files. The other helpers make valid files.
 */
object GhblWriter {
    fun write(
        hashes: List<Long>,
        magic: String = "GHBL",
        version: Int = 1,
        count: Long = hashes.size.toLong(),
        extraBytes: Int = 0,
    ): ByteBuffer {
        val buf = ByteBuffer.allocate(16 + hashes.size * 8 + extraBytes).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(magic.toByteArray(Charsets.US_ASCII))
        buf.putShort(version.toShort())
        buf.putShort(0)
        buf.putLong(count)
        hashes.forEach { buf.putLong(it) }
        buf.rewind()
        return buf
    }

    fun sorted(vararg hashes: Long): ByteBuffer = write(hashes.toList().sortedWith { a, b -> java.lang.Long.compareUnsigned(a, b) })

    /** A valid file for [names]: hashed, deduplicated and sorted. */
    fun bytesOf(names: Collection<String>): ByteArray = sorted(*names.map { DomainHash.fnv1a64(it) }.distinct().toLongArray()).array()

    fun setOf(vararg names: String): HashedDomainSet = HashedDomainSet.read(ByteBuffer.wrap(bytesOf(names.toList())))
}
