package com.ghadd.feature.vpn

/** When Ghadd checks whether the filter must come back (decision 0038). */
enum class RestoreTrigger {
    /** Ghadd runs without the user: its process started, for example after a kill, or a periodic check ran. */
    BACKGROUND,

    /** `BOOT_COMPLETED` or `MY_PACKAGE_REPLACED`. Android allows a foreground service start here. */
    BOOT,

    /** The user opened Ghadd. Home tells the truth, so no notice is needed. */
    APP_OPENED,
}

enum class RestoreAction {
    NOTHING,

    /** Another VPN runs now. The user chose it, so the intent is cleared, as after a revoke. */
    FORGET,

    /** Start the service. It keeps a pause that has not ended yet. */
    START,

    /** The filter cannot come back now: replace any stale "Filter is on" notice with "Filter stopped". */
    TELL_STOPPED,
}

/** The pure rules of decision 0038. */
object FilterRestore {
    /**
     * [consentHeld] calls `VpnService.prepare`, which takes the VPN from another app when the user
     * once consented to Ghadd. So it runs only when the filter is wanted and no other VPN runs.
     *
     * Always-on does not change the answer: Android may start the service too, and the service
     * ignores a second start.
     */
    fun decide(
        trigger: RestoreTrigger,
        intent: FilterIntent,
        otherVpnActive: Boolean,
        consentHeld: () -> Boolean,
    ): RestoreAction =
        when {
            !intent.wanted -> RestoreAction.NOTHING
            otherVpnActive -> RestoreAction.FORGET
            consentHeld() -> RestoreAction.START
            // Without consent only the user can bring it back, from Home.
            trigger == RestoreTrigger.APP_OPENED || intent.told -> RestoreAction.NOTHING
            else -> RestoreAction.TELL_STOPPED
        }

    /**
     * The pause a new session keeps, or null. An explicit Start from the user ends any pause; a
     * restore keeps a pause until its end, so a killed process does not end it early or forever.
     */
    fun pauseToKeep(
        intent: FilterIntent,
        userStart: Boolean,
        nowMillis: Long,
    ): Long? = intent.pausedUntil?.takeIf { !userStart && it > nowMillis }

    /** Under always-on Android shows its own "VPN disconnected" notice, so Ghadd adds none. */
    fun postsStoppedNotice(intent: FilterIntent): Boolean = !intent.alwaysOn
}
