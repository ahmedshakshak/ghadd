package com.ghadd.core.policy

import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode

/**
 * Smart Strict triggers (decision 0009). HIGH makes the shield cover first, then check.
 *
 * Triggers, strongest first: a full-screen ad window, a Sponsored label on screen,
 * the start of a Reel or Short. A recent DNS ad lookup is a hint only: it stays NORMAL and makes
 * the shield check sooner, never cover the whole window (phone review item 15c). The user can
 * switch each trigger off (decision 0047). With [hidePeople] off only a full-screen ad raises risk,
 * in every mode. Without [adCoverAllowed] an ad window and a Sponsored label are hints too. Not thread-safe.
 */
class RiskEvaluator(
    private val rules: AdRules,
    var mode: ShieldMode,
    /** `Build.VERSION.SDK_INT`. */
    private val apiLevel: Int,
    /** Decision 0011 fallback: false in a build that may not cover ads. */
    private val adCoverAllowed: Boolean = true,
) {
    /** Off: the shield hides nobody, so nothing is covered first but a full-screen ad (decision 0047). */
    var hidePeople = true

    /** Off: a full-screen ad window is no trigger. Strict everywhere still covers every change. */
    var coverAds = true

    /** Off: a Sponsored label is no trigger, and trees are not read for it. */
    var coverFirstSponsored = true

    /** Off: the start of a Reel or Short is no trigger, and trees are not read for it. */
    var coverFirstShortVideoStart = true

    private var packageName: String? = null
    private var shortVideoWindow = false
    private var shortVideoInTree = false
    private var sponsoredOnScreen = false
    private var shortVideoUntil = Long.MIN_VALUE
    private var dnsHintUntil = Long.MIN_VALUE

    /** The ad SDK window in front, or null. Tracked in every mode, for the ad cover. */
    var currentAdScreen: AdScreenMatch? = null
        private set

    private val coverFirstSupported: Boolean get() = apiLevel >= MIN_COVER_FIRST_API
    private val smartTriggersMatter: Boolean get() = hidePeople && mode == ShieldMode.SMART_STRICT && coverFirstSupported
    private val onShortVideo: Boolean get() = shortVideoWindow || shortVideoInTree
    private val adCoverOn: Boolean get() = adCoverAllowed && coverAds

    /**
     * Decision 0011 fallback: an ad window or a Sponsored label is in front, and this build may not
     * cover ads. Like a DNS hint, it makes the shield check sooner.
     */
    val adSignalHint: Boolean
        get() =
            hidePeople &&
                !adCoverAllowed &&
                (currentAdScreen != null || (smartTriggersMatter && coverFirstSponsored && sponsoredOnScreen))

    fun onEvent(event: RiskEvent): RiskAssessment {
        when (event) {
            is RiskEvent.WindowChanged -> onWindowChanged(event)
            is RiskEvent.TreeSnapshot -> onTreeSnapshot(event)
            is RiskEvent.Scrolled -> if (event.packageName == packageName && onShortVideo) startShortVideo(event.timeMillis)
            is RiskEvent.DnsAdDomain -> dnsHintUntil = maxOf(dnsHintUntil, event.timeMillis + DNS_HINT_MILLIS)
        }
        return assess(event.timeMillis)
    }

    /** True while a DNS ad lookup is recent, or [adSignalHint], in every mode: the shield then checks changes sooner. */
    fun adHintActive(nowMillis: Long): Boolean = (hidePeople && nowMillis < dnsHintUntil) || adSignalHint

    /** The risk at [nowMillis]. Call it again later: timed triggers end without new events. */
    fun assess(nowMillis: Long): RiskAssessment =
        when {
            !hidePeople && !coverFirstSupported -> normal(RiskReason.COVER_FIRST_UNSUPPORTED)
            // The mode is about hiding people; with nobody to hide only the ad cover is left.
            !hidePeople -> if (adCoverOn && currentAdScreen != null) high(RiskReason.AD_SCREEN, null) else normal(RiskReason.PEOPLE_OFF)
            mode == ShieldMode.BLUR -> normal(RiskReason.BLUR_MODE)
            !coverFirstSupported -> normal(RiskReason.COVER_FIRST_UNSUPPORTED)
            mode == ShieldMode.STRICT_EVERYWHERE -> high(RiskReason.STRICT_EVERYWHERE, null)
            adCoverOn && currentAdScreen != null -> high(RiskReason.AD_SCREEN, null)
            adCoverAllowed && coverFirstSponsored && sponsoredOnScreen -> high(RiskReason.SPONSORED_POST, null)
            coverFirstShortVideoStart && nowMillis < shortVideoUntil -> high(RiskReason.SHORT_VIDEO_START, shortVideoUntil)
            adSignalHint -> normal(RiskReason.AD_HINT)
            nowMillis < dnsHintUntil -> RiskAssessment(RiskLevel.NORMAL, RiskReason.DNS_AD_HINT, dnsHintUntil)
            else -> normal(RiskReason.NONE)
        }

    private fun onWindowChanged(event: RiskEvent.WindowChanged) {
        switchPackage(event.packageName)
        currentAdScreen = rules.adScreen(event.className)
        val wasShortVideo = onShortVideo
        shortVideoWindow = rules.isShortVideoWindow(event.packageName, event.className)
        if (!wasShortVideo && onShortVideo) startShortVideo(event.timeMillis)
    }

    private fun onTreeSnapshot(event: RiskEvent.TreeSnapshot) {
        if (packageName == null) switchPackage(event.packageName)
        // Window changes decide the front app; a stale snapshot of another app is dropped.
        if (event.packageName != packageName || !smartTriggersMatter) return
        val pkg = event.packageName
        val checkSponsored = coverFirstSponsored && rules.hasSponsoredRules(pkg)
        val checkShortVideo = coverFirstShortVideoStart && rules.hasShortVideoRules(pkg)
        if (!checkSponsored && !checkShortVideo) return
        var sponsored = false
        var shortVideo = false
        walk(event.root, MAX_TREE_NODES) { node ->
            if (checkSponsored && !sponsored) sponsored = isSponsored(pkg, node)
            if (checkShortVideo && !shortVideo) shortVideo = rules.isShortVideoNode(pkg, node)
            (sponsored || !checkSponsored) && (shortVideo || !checkShortVideo)
        }
        sponsoredOnScreen = sponsored
        val wasShortVideo = onShortVideo
        shortVideoInTree = shortVideo
        if (!wasShortVideo && onShortVideo) startShortVideo(event.timeMillis)
    }

    private fun isSponsored(
        pkg: String,
        node: UiNode,
    ): Boolean {
        val text = node.text
        if (text != null && rules.isSponsoredLabel(pkg, text)) return true
        val description = node.contentDescription
        return description != null && rules.isSponsoredLabel(pkg, description)
    }

    private fun switchPackage(pkg: String) {
        if (pkg == packageName) return
        packageName = pkg
        currentAdScreen = null
        shortVideoWindow = false
        shortVideoInTree = false
        sponsoredOnScreen = false
        shortVideoUntil = Long.MIN_VALUE
    }

    private fun startShortVideo(timeMillis: Long) {
        shortVideoUntil = timeMillis + SHORT_VIDEO_HIGH_MILLIS
    }

    private fun normal(reason: RiskReason) = RiskAssessment(RiskLevel.NORMAL, reason, null)

    private fun high(
        reason: RiskReason,
        until: Long?,
    ) = RiskAssessment(RiskLevel.HIGH, reason, until)

    companion object {
        /** Android 14: `takeScreenshotOfWindow` captures an app window without our cover (decision 0005). */
        const val MIN_COVER_FIRST_API = 34

        /** HIGH after a Reel or Short starts: about 6 frames at 3 fps, so its opening seconds are checked first. */
        const val SHORT_VIDEO_HIGH_MILLIS = 2_000L

        /** How long a DNS ad lookup makes the shield check sooner. Ads render within a few seconds of the lookup. */
        const val DNS_HINT_MILLIS = 3_000L

        /** Upper bound on nodes read per snapshot, to cap the cost on huge trees. */
        const val MAX_TREE_NODES = 3_000
    }
}
