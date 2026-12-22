package com.ghadd.core.model

import kotlinx.serialization.SerialName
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

/** What the shield does with a full-screen ad that has nobody to hide (decisions 0014, 0047). */
enum class AdWithNobody {
    /** Show it after the settle checks (option B). Once anyone in it needs hiding, it stays covered. */
    SHOW,

    /** Keep it covered until it ends. */
    KEEP_COVERED,
}

/**
 * Light mode for slow phones (decision 0055): the gender check runs on faces only, and only for
 * the biggest people on screen. Normal mode checks everyone, body and face.
 */
enum class LightMode {
    /** On when one gender-model run takes longer than [SLOW_GENDER_MODEL_MILLIS] on this phone. */
    AUTOMATIC,
    ON,
    OFF,
    ;

    /** True when light mode runs, given one gender-model run of [genderModelMillis]. Null: not measured yet. */
    fun isOn(genderModelMillis: Long?): Boolean =
        when (this) {
            AUTOMATIC -> genderModelMillis != null && genderModelMillis > SLOW_GENDER_MODEL_MILLIS
            ON -> true
            OFF -> false
        }

    companion object {
        /**
         * The line between fast and slow phones: one gender-model run, on the accelerator the shield
         * uses. A Galaxy S942B checks a person in about 39 to 75 ms; a Galaxy M31 takes about 1.6 s.
         */
        const val SLOW_GENDER_MODEL_MILLIS = 150L
    }
}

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
    /**
     * "Record recent activity" (decision 0033, amended 2026-12-18). Off: the filter adds nothing to
     * the in-memory log, and switching it off clears the log. On by default.
     */
    val recordActivity: Boolean = true,
    /**
     * How readily the shield keeps a person hidden, for Women or Men (decisions 0042, 0044). One
     * classifier answer that gives the target label at least this probability hides the person for
     * good. From [MIN_HIDE_SENSITIVITY] ("hide more") to [MAX_HIDE_SENSITIVITY] ("hide less").
     * Not used for all people. Read it through [hideThreshold].
     */
    val hideSensitivity: Float = DEFAULT_HIDE_SENSITIVITY,
    /**
     * True once the user moved the Sensitivity slider (decision 0044, amended). A stored value with
     * this false was never a choice, so loading replaces it with [DEFAULT_HIDE_SENSITIVITY]
     * ([withEffectiveSensitivity]). Settings saved before this field existed load as false.
     */
    val hideSensitivityChosen: Boolean = false,
    /**
     * Developer view (decision 0044): the shield outlines every person it finds and labels the
     * classifier's answer, on top of its covers. Off by default; switched on the hidden Diagnostics screen.
     */
    val showDetections: Boolean = false,
    /**
     * "Help improve detection: keep the last minute for reports" (decision 0046). While on, the shield
     * keeps a rolling minute of frames, screen text and detection logs in private storage, for reports
     * the user shares. Null until the user chooses: then the build decides, off in store builds and on
     * in test builds. Read it through [keepsReports].
     */
    val keepReports: Boolean? = null,
    /**
     * "Hide people while scrolling" (decisions 0047, 0059). Off: no checks while scrolling. People
     * are still checked in a special case: a full-screen ad, a Reel or Short, a Sponsored post. The
     * app never saves it off with no special case left ([doesNothing]).
     */
    val hidePeople: Boolean = true,
    /** Off: a full-screen ad is a screen like any other. Strict everywhere still covers every change. */
    val coverAds: Boolean = true,
    /** A full-screen ad with nobody to hide: show it, or keep it covered to the end. */
    val adWithNobody: AdWithNobody = AdWithNobody.SHOW,
    /** An old switch (decision 0047, amended 2026-12-22): the hole over a covered ad's X is always on. See [adWaysOutWereOff]. */
    val adCloseHole: Boolean = true,
    /** An old switch, as [adCloseHole]: the corners of a covered ad always open after 5 s. */
    val adCornerPeek: Boolean = true,
    /** Smart Strict covers first when a Sponsored post shows (decision 0009). */
    val coverFirstSponsored: Boolean = true,
    /** Smart Strict covers first when a Reel or Short starts (decision 0009). */
    val coverFirstShortVideoStart: Boolean = true,
    /**
     * The user's own DNS-over-HTTPS server for allowed lookups, in [DnsServerUrl] normal form
     * (decision 0048). Null uses the default: Cloudflare, with Quad9 as the fallback (decision 0028).
     */
    val dnsServer: String? = null,
    /**
     * "Safety check first" (decision 0053). On: each new person is covered until checked. Off: new
     * people show while checked, and only a target answer covers them. Null follows [shieldMode].
     * Read it through [safetyCheckFirstEffective].
     */
    val safetyCheckFirst: Boolean? = null,
    /** Light mode for slow phones (decision 0055). Automatic decides from the measured gender-model time. */
    val lightMode: LightMode = LightMode.AUTOMATIC,
    /**
     * "Cover the rest" (decision 0055). Light mode checks only the biggest people. On: the rest stay
     * covered. Off: the rest show. Null follows [shieldMode]. Read it through [coverRestEffective].
     */
    val coverRest: Boolean? = null,
    /**
     * The floating pause button (decision 0058): a small button over other apps. A tap pauses the
     * shield for 15 minutes, or turns it back on. On by default. Off: it never shows.
     */
    val pauseButton: Boolean = true,
    /**
     * The user dragged the pause button to the X (decision 0058). It stays away until Ghadd is
     * opened again. Read it through [pauseButtonShown].
     */
    val pauseButtonHidden: Boolean = false,
    /**
     * "How covers look" (decision 0061): Solid or Blurred. Null follows [shieldMode]. Read it
     * through [coverLookEffective]. Old saved values map in [CoverLook.fromSaved].
     */
    @Serializable(with = SavedCoverLook::class)
    val coverLook: CoverLook? = null,
    /** The blur strength, 0 to 100 ([BlurStrength]). Saved under its first name. */
    @SerialName("frostStrength")
    val blurStrength: Int = BlurStrength.DEFAULT,
) {
    /** The user's [coverLook] choice, else the default of [shieldMode] (decision 0061). */
    val coverLookEffective: CoverLook get() = coverLook ?: CoverLook.defaultFor(shieldMode)

    /** The user's choice, else the build's default: true for test builds only (decision 0046). */
    fun keepsReports(testBuild: Boolean): Boolean = keepReports ?: testBuild

    /** The user once turned off the hole or the corner peek. Advanced says they are back until the user taps OK. */
    val adWaysOutWereOff: Boolean get() = !adCloseHole || !adCornerPeek

    /** The user read the note on [adWaysOutWereOff]. */
    fun withAdWaysOutSeen(): FilterSettings = copy(adCloseHole = true, adCornerPeek = true)

    /** The user's [safetyCheckFirst] choice, else the default of [shieldMode]. */
    val safetyCheckFirstEffective: Boolean get() = safetyCheckFirst ?: safetyCheckFirstDefault(shieldMode)

    /** The user's [coverRest] choice, else the default of [shieldMode]. */
    val coverRestEffective: Boolean get() = coverRest ?: coverRestDefault(shieldMode)

    /** Decision 0058: the switch decides. The X only hides the button while the switch is on. */
    val pauseButtonShown: Boolean get() = pauseButton && !pauseButtonHidden

    /** The switch in Settings. Turning it on also brings back a button that went to the X. */
    fun withPauseButton(on: Boolean): FilterSettings = copy(pauseButton = on, pauseButtonHidden = false)

    /** The user dropped the pause button on the X: hidden until Ghadd is opened again. */
    fun withPauseButtonOnX(): FilterSettings = if (pauseButtonHidden) this else copy(pauseButtonHidden = true)

    /** Ghadd came to the front: a button that went to the X comes back. The switch stays as it is. */
    fun withPauseButtonBack(): FilterSettings = if (pauseButtonHidden) copy(pauseButtonHidden = false) else this

    /**
     * "Reset screen shield settings" (decision 0054): every shield setting as a fresh install has it.
     * Who to hide stays: first run asks for it, so it has no default. [clearLists] also empties
     * [shieldAllowlist]. The developer view and the reports switch stay.
     */
    fun resetShield(clearLists: Boolean): FilterSettings {
        val fresh = FilterSettings(genderTarget)
        return copy(
            shieldMode = fresh.shieldMode,
            closeButtonDelay = fresh.closeButtonDelay,
            coverProtectedScreens = fresh.coverProtectedScreens,
            hideSensitivity = fresh.hideSensitivity,
            hideSensitivityChosen = fresh.hideSensitivityChosen,
            hidePeople = fresh.hidePeople,
            coverAds = fresh.coverAds,
            adWithNobody = fresh.adWithNobody,
            adCloseHole = fresh.adCloseHole,
            adCornerPeek = fresh.adCornerPeek,
            coverFirstSponsored = fresh.coverFirstSponsored,
            coverFirstShortVideoStart = fresh.coverFirstShortVideoStart,
            safetyCheckFirst = fresh.safetyCheckFirst,
            lightMode = fresh.lightMode,
            coverRest = fresh.coverRest,
            pauseButton = fresh.pauseButton,
            pauseButtonHidden = fresh.pauseButtonHidden,
            coverLook = fresh.coverLook,
            blurStrength = fresh.blurStrength,
            shieldAllowlist = if (clearLists) fresh.shieldAllowlist else shieldAllowlist,
        )
    }

    /**
     * "Reset site filter settings" (decision 0054): every site filter setting as a fresh install has
     * it. [clearLists] also empties [filterBypassApps] and [allowedDomains].
     */
    fun resetSiteFilter(clearLists: Boolean): FilterSettings {
        val fresh = FilterSettings(genderTarget)
        return copy(
            listOverrides = fresh.listOverrides,
            blockedApps = fresh.blockedApps,
            youTubeRestriction = fresh.youTubeRestriction,
            dnsServer = fresh.dnsServer,
            recordActivity = fresh.recordActivity,
            filterBypassApps = if (clearLists) fresh.filterBypassApps else filterBypassApps,
            allowedDomains = if (clearLists) fresh.allowedDomains else allowedDomains,
        )
    }

    /** [hideSensitivity] inside its valid range. A stored value outside it is pulled in, not rejected. */
    val hideThreshold: Float
        get() =
            if (hideSensitivity.isNaN()) {
                DEFAULT_HIDE_SENSITIVITY
            } else {
                hideSensitivity.coerceIn(
                    MIN_HIDE_SENSITIVITY,
                    MAX_HIDE_SENSITIVITY,
                )
            }

    /** These settings with the current default in place of a [hideSensitivity] the user never chose. */
    fun withEffectiveSensitivity(): FilterSettings =
        if (hideSensitivityChosen || hideSensitivity == DEFAULT_HIDE_SENSITIVITY) this else copy(hideSensitivity = DEFAULT_HIDE_SENSITIVITY)

    /**
     * These settings as a build runs them (decision 0011 fallback). Without [adCoverAllowed] the
     * shield covers no full-screen ad, so Hide people stays on. Only for reading: the stored
     * settings keep the user's choices.
     */
    fun withAdCoverAllowed(adCoverAllowed: Boolean): FilterSettings =
        if (adCoverAllowed) this else copy(hidePeople = true, coverAds = false)

    companion object {
        const val MIN_HIDE_SENSITIVITY = 0.50f
        const val MAX_HIDE_SENSITIVITY = 0.90f
        const val DEFAULT_HIDE_SENSITIVITY = 0.60f

        /** Decision 0053, amended 2026-12-22: only Cover every change first covers each new person until checked. */
        fun safetyCheckFirstDefault(mode: ShieldMode): Boolean = mode == ShieldMode.STRICT_EVERYWHERE

        /** Decision 0055: Blur after it shows lets the rest show. The cover-first modes cover them. */
        fun coverRestDefault(mode: ShieldMode): Boolean = mode != ShieldMode.BLUR
    }
}
