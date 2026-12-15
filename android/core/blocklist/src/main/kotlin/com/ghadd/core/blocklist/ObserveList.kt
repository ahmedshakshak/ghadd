package com.ghadd.core.blocklist

/** A named observe list with its category. A match is reported, never blocked (decision 0027). */
class ObserveList(
    val id: String,
    val category: String,
    val set: HashedDomainSet,
)
