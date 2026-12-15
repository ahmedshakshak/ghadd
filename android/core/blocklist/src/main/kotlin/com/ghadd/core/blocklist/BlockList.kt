package com.ghadd.core.blocklist

/** A named block list with its category. */
class BlockList(
    val id: String,
    val category: String,
    val set: HashedDomainSet,
)
