package com.ghadd.core.model

/** How the shield's covers look (decision 0061). */
enum class CoverLook {
    /** Today's look: solid in the cover-first modes, a coarse pixel blur in Blur after it shows. */
    STANDARD,

    /** Frosted glass: what is behind a cover shows heavily blurred, live. Needs Android 12 and blur on. */
    FROSTED,
}

/** The strength slider of frosted covers (decision 0061). Strength is 0 to 100; the blur radius follows it. */
object FrostStrength {
    const val MIN = 0
    const val MAX = 100
    const val DEFAULT = 50

    /** At the weakest stop a face or a body shape is still not readable. */
    const val MIN_RADIUS_DP = 32f

    /** Past this the cover reads as a flat colour, not glass. */
    const val MAX_RADIUS_DP = 64f

    /** The blur radius in dp for [strength]. Values outside 0 to 100 are pulled in. */
    fun radiusDp(strength: Int): Float {
        val s = strength.coerceIn(MIN, MAX)
        return MIN_RADIUS_DP + (MAX_RADIUS_DP - MIN_RADIUS_DP) * s / MAX
    }

    /** The blur radius in pixels on a screen with [density] pixels per dp. Never below 1. */
    fun radiusPx(
        strength: Int,
        density: Float,
    ): Int = (radiusDp(strength) * density).toInt().coerceAtLeast(1)
}

/** Whether frosted covers can show now, and why not (decision 0061). */
enum class FrostAvailability {
    AVAILABLE,

    /** Android 11: no blur across windows. */
    OLD_ANDROID,

    /** Battery saver turned blur off. */
    BATTERY_SAVER,

    /** The phone turned blur off: a low-end phone, a setting such as "Allow window-level blurs", or heat. */
    OFF_ON_PHONE,
    ;

    val available: Boolean get() = this == AVAILABLE

    companion object {
        /** `WindowManager.isCrossWindowBlurEnabled` exists from Android 12 (API 31). */
        const val MIN_API = 31

        /**
         * [blurEnabled] is `WindowManager.isCrossWindowBlurEnabled`. [powerSave] is
         * `PowerManager.isPowerSaveMode`, read only to say why blur is off.
         */
        fun of(
            apiLevel: Int,
            blurEnabled: Boolean,
            powerSave: Boolean,
        ): FrostAvailability =
            when {
                apiLevel < MIN_API -> OLD_ANDROID
                blurEnabled -> AVAILABLE
                powerSave -> BATTERY_SAVER
                else -> OFF_ON_PHONE
            }
    }
}
