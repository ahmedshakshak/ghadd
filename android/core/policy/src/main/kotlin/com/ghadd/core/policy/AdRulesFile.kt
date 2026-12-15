package com.ghadd.core.policy

import kotlinx.serialization.Serializable

/** The `ad_rules.json` document, as written. See `docs/architecture/ad-rules-format.md`. */
@Serializable
internal data class AdRulesFile(
    val version: Int,
    val minAppVersion: Int,
    val adScreens: List<AdScreenEntry>,
    val sponsored: List<SponsoredEntry>,
    val shortVideo: List<ShortVideoEntry>,
    val closeLabels: Map<String, List<String>>,
    val closeSymbols: List<String>,
    val closeViewIdWords: List<String>,
)

@Serializable
internal data class AdScreenEntry(
    val sdk: String,
    val classNames: List<String>,
    val rewardedClassNames: List<String> = emptyList(),
)

@Serializable
internal data class SponsoredEntry(
    val app: String,
    val packages: List<String>,
    val labels: Map<String, List<String>>,
)

@Serializable
internal data class ShortVideoEntry(
    val app: String,
    val packages: List<String>,
    val classNames: List<String> = emptyList(),
    val viewIds: List<String> = emptyList(),
    val contentDescriptions: List<String> = emptyList(),
)

/** Read first, leniently, so a file for a newer app fails as [AdRulesException.Reason.APP_TOO_OLD]. */
@Serializable
internal data class AdRulesHeader(
    val version: Int,
    val minAppVersion: Int,
)
