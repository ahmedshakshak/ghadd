package com.ghadd.core.model

import kotlinx.serialization.Serializable

/** Delay before a covered ad's edges are uncovered (decision 0014). */
enum class CloseButtonDelay(
    val seconds: Int,
) {
    TEN(10),
    TWENTY(20),
    THIRTY(30),
}

/** YouTube Restricted Mode level (decision 0008). */
enum class YouTubeRestriction { MODERATE, STRICT }

/**
 * Everything the user can change. Defaults follow the decision records.
 * [genderTarget] has no default: onboarding asks for it.
 */
@Serializable
data class FilterSettings(
    val genderTarget: GenderTarget,
    val hideAllPeople: Boolean = false,
    val shieldMode: ShieldMode = ShieldMode.SMART_STRICT,
    val closeButtonDelay: CloseButtonDelay = CloseButtonDelay.THIRTY,
    val youTubeRestriction: YouTubeRestriction = YouTubeRestriction.MODERATE,
    /** Package names the shield ignores. */
    val shieldAllowlist: Set<String> = emptySet(),
    /** Per-app block ids from lists.yaml `apps`, for example `app-tiktok`. Off by default. */
    val blockedApps: Set<String> = emptySet(),
    /** User changes to list defaults: list id to on or off. Lists not here use `defaultOn`. */
    val listOverrides: Map<String, Boolean> = emptyMap(),
    /**
     * Cover screens that block screenshots (`FLAG_SECURE`), such as banking apps and DRM video,
     * instead of leaving them alone (decisions 0005, 0029). Off by default.
     */
    val coverProtectedScreens: Boolean = false,
    /**
     * Package names the domain filter leaves alone, such as banking, Wi-Fi calling or Android Auto
     * (decision 0032). The VPN excludes them. None by default.
     */
    val filterBypassApps: Set<String> = emptySet(),
    /**
     * Domains the user always allows, each with its subdomains (decision 0033). Lowercase, without a
     * trailing dot. Checked before every block list; safe search still applies.
     */
    val allowedDomains: Set<String> = emptySet(),
)
