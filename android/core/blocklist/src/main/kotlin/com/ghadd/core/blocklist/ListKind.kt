package com.ghadd.core.blocklist

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Whether a list blocks or allows its domains. */
@Serializable
enum class ListKind {
    @SerialName("block")
    BLOCK,

    @SerialName("allow")
    ALLOW,
}
