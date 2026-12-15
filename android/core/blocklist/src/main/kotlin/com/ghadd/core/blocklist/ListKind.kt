package com.ghadd.core.blocklist

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What a list does with its domains. */
@Serializable
enum class ListKind {
    @SerialName("block")
    BLOCK,

    @SerialName("allow")
    ALLOW,

    /** Never blocks. A match is forwarded and only reported as an event (decision 0027). */
    @SerialName("observe")
    OBSERVE,
}
