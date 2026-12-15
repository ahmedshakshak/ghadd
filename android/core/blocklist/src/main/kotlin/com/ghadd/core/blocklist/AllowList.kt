package com.ghadd.core.blocklist

/** A named allow list. It overrides every block list. */
class AllowList(
    val id: String,
    val set: HashedDomainSet,
)
