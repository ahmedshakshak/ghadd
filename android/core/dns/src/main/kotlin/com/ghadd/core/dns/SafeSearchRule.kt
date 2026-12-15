package com.ghadd.core.dns

import com.ghadd.core.model.YouTubeRestriction
import kotlinx.serialization.Serializable

/** One safe-search rewrite from `safesearch.json`: queries for [hosts] are answered with [target]. */
@Serializable
data class SafeSearchRule(
    val id: String,
    val target: String,
    val strictTarget: String? = null,
    val hosts: List<String>,
) {
    /** [strictTarget] when the user picked strict YouTube and the rule has one (decision 0008), else [target]. */
    fun targetFor(restriction: YouTubeRestriction): String =
        if (restriction == YouTubeRestriction.STRICT && strictTarget != null) strictTarget else target
}
