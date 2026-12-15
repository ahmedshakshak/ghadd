package com.ghadd.core.blocklist

import kotlinx.serialization.Serializable

/**
 * A data file shipped next to the lists, named in the manifest's optional `extras` section
 * (decision 0034). Readers fetch the ids they know and skip the rest.
 */
@Serializable
data class ManifestExtra(
    val id: String,
    val file: String,
    val sha256: String,
) {
    companion object {
        /** `safesearch.json` (`docs/architecture/safesearch-format.md`). */
        const val SAFE_SEARCH = "safesearch"

        /** `ad_rules.json` (`docs/architecture/ad-rules-format.md`), the shield's over-the-air rules. */
        const val AD_RULES = "ad-rules"
    }
}
