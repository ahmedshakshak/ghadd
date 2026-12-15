package com.ghadd.core.dns

import com.ghadd.core.blocklist.AllowList
import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.DomainHash
import com.ghadd.core.blocklist.HashedDomainSet
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Builds small in-memory lists by writing `.ghbl` bytes (`docs/architecture/blocklist-format.md`). */
object TestLists {
    fun set(vararg names: String): HashedDomainSet {
        val hashes = names.map { DomainHash.fnv1a64(it) }.distinct().sortedWith { a, b -> java.lang.Long.compareUnsigned(a, b) }
        val buffer = ByteBuffer.allocate(16 + hashes.size * 8).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("GHBL".toByteArray(Charsets.US_ASCII))
        buffer.putShort(1)
        buffer.putShort(0)
        buffer.putLong(hashes.size.toLong())
        hashes.forEach { buffer.putLong(it) }
        return HashedDomainSet.read(buffer.rewind())
    }

    fun block(
        id: String,
        category: String,
        vararg names: String,
    ) = BlockList(id, category, set(*names))

    fun allow(
        id: String,
        vararg names: String,
    ) = AllowList(id, set(*names))
}
