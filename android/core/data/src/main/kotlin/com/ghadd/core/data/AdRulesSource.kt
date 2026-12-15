package com.ghadd.core.data

/**
 * Where the shield finds an over-the-air `ad_rules.json` (decisions 0021, 0034). [BlocklistStore]
 * implements it with the copy in the installed list set. The shield keeps its bundled asset and
 * uses the downloaded file only when it parses for this app and its `version` is higher
 * (`AdRules.newest` in `core:policy`).
 */
fun interface AdRulesSource {
    /** Text of the downloaded `ad_rules.json`, or null when none is installed. Blocking file I/O. */
    fun downloadedAdRules(): String?

    companion object {
        /** No downloaded rules: the shield uses its bundled asset. */
        val NONE = AdRulesSource { null }
    }
}
