package com.ghadd.core.blocklist

import com.ghadd.core.model.Distribution
import kotlinx.serialization.Serializable

/** One list entry of `manifest.json`. */
@Serializable
data class ManifestList(
    val id: String,
    val category: String,
    val file: String,
    val count: Long,
    val sha256: String,
    val license: String,
    val attribution: String,
    val kind: ListKind,
    val defaultOn: Map<String, Boolean> = emptyMap(),
    val allowedIn: List<String>,
) {
    /** True when this list may ship in [distribution]. */
    fun isAllowedIn(distribution: Distribution): Boolean = distribution.id in allowedIn

    /** True when the list is on by default in [distribution]. */
    fun isDefaultOn(distribution: Distribution): Boolean = defaultOn[distribution.id] == true
}
