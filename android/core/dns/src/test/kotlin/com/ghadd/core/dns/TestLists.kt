package com.ghadd.core.dns

import com.ghadd.core.blocklist.AllowList
import com.ghadd.core.blocklist.BlockList
import com.ghadd.core.blocklist.GhblWriter
import com.ghadd.core.blocklist.HashedDomainSet
import com.ghadd.core.blocklist.ObserveList

/** Small in-memory lists, written as real `.ghbl` bytes by the `core:blocklist` test fixture. */
object TestLists {
    fun set(vararg names: String): HashedDomainSet = GhblWriter.setOf(*names)

    fun block(
        id: String,
        category: String,
        vararg names: String,
    ) = BlockList(id, category, set(*names))

    fun allow(
        id: String,
        vararg names: String,
    ) = AllowList(id, set(*names))

    fun observe(
        id: String,
        category: String,
        vararg names: String,
    ) = ObserveList(id, category, set(*names))
}
