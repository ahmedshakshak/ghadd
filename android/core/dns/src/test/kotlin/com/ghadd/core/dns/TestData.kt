package com.ghadd.core.dns

/** Shared test inputs loaded from `src/test/resources`. */
object TestData {
    /** Compiled from `blocklists/safesearch.yaml` by `tools/blocklist-compiler` on 2026-12-15. */
    val safeSearch: SafeSearchRules by lazy {
        val text = requireNotNull(TestData::class.java.getResource("/safesearch.json")).readText()
        SafeSearchRules.parse(text)
    }
}
