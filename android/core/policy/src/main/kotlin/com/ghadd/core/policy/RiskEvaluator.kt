package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.RiskLevel
import com.ghadd.core.model.ShieldMode

/**
 * Smart Strict triggers (decision 0009). HIGH makes the shield cover first, then check.
 *
 * Triggers, strongest first: a full-screen ad window, a Sponsored label on screen,
 * the start of a Reel or Short. A recent DNS ad lookup is a hint only: it stays NORMAL and makes
 * the shield check sooner, never cover the whole window (phone review item 15c). The user can
 * switch each trigger off (decision 0047). With [hidePeople] off, risk rises only in a
 * [specialCase], as with the switch on (decision 0059). Without [adCoverAllowed] an ad window and a
 * Sponsored label are hints too. A Sponsored post with a frame of its own raises no window-wide
 * risk: [sponsoredFrames] (decision 0049). A label that scrolled off with its whole post raises
 * none. Android 11 to 13 cover only a full-screen ad first, and peek at it ([AdPeek], decision
 * 0060). Not thread-safe.
 */
class RiskEvaluator(
    private val rules: AdRules,
    var mode: ShieldMode,
    /** `Build.VERSION.SDK_INT`. */
    private val apiLevel: Int,
    /** Decision 0011 fallback: false in a build that may not cover ads. */
    private val adCoverAllowed: Boolean = true,
) {
    /** "Hide people while scrolling" off: people are checked only in a [specialCase] (decision 0059). */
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

    /** Decision 0049: the last walk gave every Sponsored label on screen a frame, so the window is not covered for them. */
    private var sponsoredFramed = false
    private var frames: List<SponsoredFrame> = emptyList()

    private var labels: List<SponsoredLabel> = emptyList()

    /** Decision 0049: why the last walk found no frame for a Sponsored label; the window is then covered. */
    var frameMiss: FrameMiss? = null
        private set

    /** Decision 0049: the label [frameMiss] is about, for the debug log. */
    var missLabel: SponsoredLabel? = null
        private set

    /**
     * Decision 0049: each Sponsored post on screen at its own frame, while they are a trigger. The
     * shield covers these posts first instead of the window. Empty when a label has no frame.
     */
    val sponsoredFrames: List<SponsoredFrame>
        get() = if (framesOn) frames else emptyList()

    /**
     * Decision 0049: every Sponsored label on screen, framed or not, while they are a trigger. The
     * shield tells posts apart by them, and checks each post once.
     */
    val sponsoredLabels: List<SponsoredLabel>
        get() = if (labelsOn) labels else emptyList()

    private val labelsOn: Boolean
        get() = adCoverAllowed && coverFirstSponsored && smartTriggersMatter && sponsoredOnScreen

    private val framesOn: Boolean get() = labelsOn && sponsoredFramed

    private val coverFirstSupported: Boolean get() = apiLevel >= MIN_COVER_FIRST_API

    /** Decision 0060: Android 11 to 13 cover a full-screen ad first and peek at it. Nothing else covers first there. */
    private val adPeek: Boolean get() = AdPeek.appliesTo(apiLevel)
    private val smartTriggersMatter: Boolean get() = mode == ShieldMode.SMART_STRICT && coverFirstSupported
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

    /**
     * Decision 0059: the special case on screen, strongest first, or null. Each is a moment the mode
     * covers first: a full-screen ad (not in Blur after it shows), then a Reels or Shorts player
     * while it shows, then Sponsored posts (both in Cover risky moments first only). With
     * [hidePeople] off the shield checks people only then. Android 11 to 13 have only the
     * full-screen ad (decision 0060).
     */
    val specialCase: SpecialCase?
        get() =
            when {
                mode == ShieldMode.BLUR -> null
                adCoverOn && currentAdScreen != null && (coverFirstSupported || adPeek) -> SpecialCase.AD
                !coverFirstSupported -> null
                smartTriggersMatter && coverFirstShortVideoStart && onShortVideo -> SpecialCase.SHORT_VIDEO
                labelsOn -> SpecialCase.SPONSORED
                else -> null
            }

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
    fun adHintActive(nowMillis: Long): Boolean = ((hidePeople || specialCase != null) && nowMillis < dnsHintUntil) || adSignalHint

    /** The risk at [nowMillis]. Call it again later: timed triggers end without new events. */
    fun assess(nowMillis: Long): RiskAssessment =
        when {
            // Decision 0059: outside a special case nothing is checked. Inside one, as with the switch on.
            !hidePeople && specialCase == null -> normal(RiskReason.PEOPLE_OFF)
            mode == ShieldMode.BLUR -> normal(RiskReason.BLUR_MODE)
            // Decision 0060: Android 11 to 13 cover a full-screen ad first, in both cover-first modes.
            adPeek && adCoverOn && currentAdScreen != null -> high(RiskReason.AD_SCREEN, null)
            !coverFirstSupported -> normal(RiskReason.COVER_FIRST_UNSUPPORTED)
            mode == ShieldMode.STRICT_EVERYWHERE -> high(RiskReason.STRICT_EVERYWHERE, null)
            adCoverOn && currentAdScreen != null -> high(RiskReason.AD_SCREEN, null)
            adCoverAllowed && coverFirstSponsored && sponsoredOnScreen && !sponsoredFramed -> high(RiskReason.SPONSORED_POST, null)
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
        val checkShortVideo = smartTriggersMatter && coverFirstShortVideoStart && rules.hasShortVideoRules(pkg)
        if (!checkSponsored && !checkShortVideo) return
        var sponsored = false
        var shortVideo = false
        // Decision 0049: frames come from the same walk, so it goes on to find every label.
        val found =
            event.area?.takeIf { checkSponsored && adCoverAllowed }?.let { area ->
                SponsoredFrames(area, event.scrollers) { rules.isSponsoredLabel(pkg, it) }
            }
        walkWithAncestors(event.root, MAX_TREE_NODES) { node, ancestors ->
            if (checkSponsored && (found != null || !sponsored)) {
                val match = sponsoredMatch(pkg, node)
                // A label scrolled off with its whole post raises no risk.
                if (match != null && (found?.add(node, match, ancestors) ?: shows(node))) sponsored = true
            }
            if (checkShortVideo && !shortVideo) shortVideo = rules.isShortVideoNode(pkg, node) && showsPlayer(node, event.area)
            found == null && (sponsored || !checkSponsored) && (shortVideo || !checkShortVideo)
        }
        sponsoredOnScreen = sponsored
        sponsoredFramed = found != null && found.miss == null
        frames = if (sponsoredFramed) found!!.frames else emptyList()
        labels = found?.labels ?: emptyList()
        frameMiss = found?.miss
        missLabel = found?.missLabel
        val wasShortVideo = onShortVideo
        shortVideoInTree = shortVideo
        if (!wasShortVideo && onShortVideo) startShortVideo(event.timeMillis)
    }

    /**
     * Decision 0049: the shield cannot use the frames (it cannot follow a post's view). The window
     * is covered for the Sponsored labels until the next walk.
     */
    fun rejectSponsoredFrames(
        reason: FrameMiss,
        label: SponsoredLabel? = null,
    ) {
        sponsoredFramed = false
        frames = emptyList()
        frameMiss = reason
        missLabel = label
    }

    /** The node's text or description when it is a Sponsored label of [pkg]; else null. */
    private fun sponsoredMatch(
        pkg: String,
        node: UiNode,
    ): String? {
        val text = node.text
        if (text != null && rules.isSponsoredLabel(pkg, text)) return text
        val description = node.contentDescription
        return description?.takeIf { rules.isSponsoredLabel(pkg, it) }
    }

    /** With no draw area to clip to: Android says the user sees the label, and it has a size. */
    private fun shows(node: UiNode): Boolean = node.isVisibleToUser && node.boundsInScreen.area > 0f

    /**
     * A Reels or Shorts player counts only while the user sees it and it fills [SHORT_VIDEO_MIN_SHARE]
     * of the window. Instagram keeps a left Reels page in the tree, hidden, under the feed (2026-12-18 report).
     */
    private fun showsPlayer(
        node: UiNode,
        area: BoundingBox?,
    ): Boolean {
        if (!shows(node)) return false
        if (area == null || area.area <= 0f) return true
        return node.boundsInScreen.intersection(area) >= SHORT_VIDEO_MIN_SHARE * area.area
    }

    private fun switchPackage(pkg: String) {
        if (pkg == packageName) return
        packageName = pkg
        currentAdScreen = null
        shortVideoWindow = false
        shortVideoInTree = false
        sponsoredOnScreen = false
        sponsoredFramed = false
        frames = emptyList()
        labels = emptyList()
        frameMiss = null
        missLabel = null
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

        /** A Reels or Shorts player smaller than this share of the window is not the player in front. */
        const val SHORT_VIDEO_MIN_SHARE = 0.5f

        /** How long a DNS ad lookup makes the shield check sooner. Ads render within a few seconds of the lookup. */
        const val DNS_HINT_MILLIS = 3_000L

        /** Upper bound on nodes read per snapshot, to cap the cost on huge trees. */
        const val MAX_TREE_NODES = 3_000
    }
}
