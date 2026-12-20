package com.ghadd.core.model

/**
 * Decision 0059: "Hide people while scrolling" ([FilterSettings.hidePeople]) off still leaves a
 * special case. Each is a moment the mode covers first with the switch on: a full-screen ad, a
 * Reel or Short, a Sponsored post. True when one of them can happen in this mode, on this phone
 * and in this build ([adCoverAllowed], decision 0011). Reels and Sponsored posts need Android 14
 * or newer ([coverFirstSupported]). A full-screen ad works on every phone: Android 11 to 13 peek at
 * it (decision 0060). Without ad covering the switch stays on (decision 0011), so this is false there.
 */
fun FilterSettings.hasSpecialCases(
    coverFirstSupported: Boolean,
    adCoverAllowed: Boolean = true,
): Boolean =
    adCoverAllowed &&
        when (shieldMode) {
            ShieldMode.BLUR -> false
            ShieldMode.STRICT_EVERYWHERE -> coverAds
            ShieldMode.SMART_STRICT -> coverAds || (coverFirstSupported && (coverFirstSponsored || coverFirstShortVideoStart))
        }

/** Decision 0059: the switch is off and no special case can happen, so the shield would do nothing. */
fun FilterSettings.doesNothing(
    coverFirstSupported: Boolean,
    adCoverAllowed: Boolean = true,
): Boolean = !hidePeople && !hasSpecialCases(coverFirstSupported, adCoverAllowed)

/**
 * These settings as the shield runs them on this phone and in this build: [FilterSettings.withAdCoverAllowed],
 * and the switch counts as on when off would leave nothing to do (decision 0059). Only for reading:
 * the stored settings keep the user's choices.
 */
fun FilterSettings.asRun(
    coverFirstSupported: Boolean,
    adCoverAllowed: Boolean,
): FilterSettings {
    val built = withAdCoverAllowed(adCoverAllowed)
    return if (built.doesNothing(coverFirstSupported)) built.copy(hidePeople = true) else built
}
