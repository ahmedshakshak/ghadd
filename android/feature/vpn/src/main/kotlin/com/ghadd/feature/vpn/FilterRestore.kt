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

    /**
     * Another VPN runs now. Ghadd leaves it alone. The user chose it, so the intent is cleared, as
     * after a revoke, and the user is told the filter is off (decision 0041).
     */
    OTHER_VPN,

    /** Start the service. It keeps a pause that has not ended yet. */
    START,

    /** The filter cannot come back now: replace any stale "Filter is on" notice with "Filter stopped". */
    TELL_STOPPED,
}

/** The pure rules of decision 0038. */
object FilterRestore {
    /**
     * [consentHeld] runs only when the filter is wanted and no other VPN runs: at boot it calls
     * `VpnService.prepare` ([preparesAt]), which takes the VPN from another app when the user once
     * consented to Ghadd.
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
            otherVpnActive -> RestoreAction.OTHER_VPN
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

    /**
     * True when the restore calls `VpnService.prepare` (decision 0041). Only at boot: Android
     * forgets the prepared VPN app when it restarts, and the tunnel needs it. After a kill or an
     * update Ghadd is still the prepared app. Elsewhere prepare could take the VPN from an app that
     * is just starting its own.
     */
    fun preparesAt(trigger: RestoreTrigger): Boolean = trigger == RestoreTrigger.BOOT

    /** Under always-on Android shows its own "VPN disconnected" notice, so Ghadd adds none. */
    fun postsStoppedNotice(intent: FilterIntent): Boolean = !intent.alwaysOn
}
