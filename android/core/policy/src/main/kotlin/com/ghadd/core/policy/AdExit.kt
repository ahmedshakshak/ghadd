package com.ghadd.core.policy

/** An Android global action the shield sends, only when the user taps its own button (item 27, decision 0014). */
enum class UserAction { BACK, HOME }

/** What the buttons on a covered ad offer (item 27). */
enum class AdExitStage {
    /** "Close ad". */
    OFFER_CLOSE,

    /** Back was sent on the user's tap. For [AdExit.CHECK_MILLIS] the button is off, so a second tap cannot leave the app too. */
    CLOSING,

    /** The ad is still in front after Back: "Can't close yet", with "Go to home screen" and "Close ad" again. */
    OFFER_HOME,
}

/**
 * Item 27 (decision 0014): the "Close ad" button on a covered ad. One per ad; it ends with the ad,
 * so an [AdExit] that still exists means the ad is still in front.
 *
 * Ghadd acts only when the user taps: [onCloseTapped] returns Back, [onHomeTapped] returns Home when
 * offered. Nothing else returns an action, and time alone never does. Not thread-safe.
 */
class AdExit(
    private val clock: Clock,
) {
    private var backSentAt: Long? = null

    val stage: AdExitStage
        get() {
            val sent = backSentAt ?: return AdExitStage.OFFER_CLOSE
            return if (clock.nowMillis() - sent < CHECK_MILLIS) AdExitStage.CLOSING else AdExitStage.OFFER_HOME
        }

    /** When [stage] next changes without a tap, or null. */
    val nextChangeAtMillis: Long?
        get() = backSentAt?.let { it + CHECK_MILLIS }?.takeIf { it > clock.nowMillis() }

    /** The user tapped "Close ad": Back, unless Back was just sent and the ad may still be closing. */
    fun onCloseTapped(): UserAction? {
        if (stage == AdExitStage.CLOSING) return null
        backSentAt = clock.nowMillis()
        return UserAction.BACK
    }

    /** The user tapped "Go to home screen": Home, only once Back did not close the ad. */
    fun onHomeTapped(): UserAction? = if (stage == AdExitStage.OFFER_HOME) UserAction.HOME else null

    companion object {
        /** How long after Back the ad must be gone. Ads close in well under a second. */
        const val CHECK_MILLIS = 1_500L
    }
}
