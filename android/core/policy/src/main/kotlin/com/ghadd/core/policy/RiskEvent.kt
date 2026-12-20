package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.RiskLevel

/**
 * What the shield tells [RiskEvaluator]. [timeMillis] is a monotonic clock
 * (for example `SystemClock.elapsedRealtime()`), the same for every event source.
 */
sealed interface RiskEvent {
    val timeMillis: Long

    /** A window came to the front. From `TYPE_WINDOW_STATE_CHANGED`. */
    data class WindowChanged(
        override val timeMillis: Long,
        val packageName: String,
        val className: String,
    ) : RiskEvent

    /**
     * The element tree of the front window after a content change. With an [area], each Sponsored
     * post gets a frame of its own (decision 0049). [scrollers] are views that sent scroll events.
     */
    data class TreeSnapshot(
        override val timeMillis: Long,
        val packageName: String,
        val root: UiNode,
        /** The front window inside the app area, where covers may be drawn. Null: no frames. */
        val area: BoundingBox? = null,
        val scrollers: List<BoundingBox> = emptyList(),
    ) : RiskEvent

    /** The user scrolled. From `TYPE_VIEW_SCROLLED`. On a Reels or Shorts player this starts the next video. */
    data class Scrolled(
        override val timeMillis: Long,
        val packageName: String,
    ) : RiskEvent

    /**
     * The DNS filter saw a lookup of an ad domain. A hint only: cached lookups never arrive
     * (decision 0004). It makes the shield check sooner; it never raises a shroud (item 15c).
     */
    data class DnsAdDomain(
        override val timeMillis: Long,
        val domain: String,
    ) : RiskEvent
}

enum class RiskReason {
    /** Smart Strict with no trigger active. */
    NONE,

    /** The user picked Blur. Risk never changes behaviour. */
    BLUR_MODE,

    /** Android 11 to 13 cannot cover first (decisions 0005, 0009). Falls back to Blur. A full-screen ad still is covered (decision 0060). */
    COVER_FIRST_UNSUPPORTED,
    STRICT_EVERYWHERE,
    AD_SCREEN,
    SPONSORED_POST,
    SHORT_VIDEO_START,
    DNS_AD_HINT,

    /** "Hide people while scrolling" is off and no special case is on screen (decisions 0047, 0059). */
    PEOPLE_OFF,

    /**
     * An ad window or a Sponsored label in a build that may not cover ads (decision 0011 fallback).
     * Like [DNS_AD_HINT]: the shield checks sooner and covers only the people it finds.
     */
    AD_HINT,
}

data class RiskAssessment(
    val level: RiskLevel,
    val reason: RiskReason,
    /**
     * When a timed [reason] ends by itself, on the event clock: a Reel start, or a DNS ad hint
     * (NORMAL). Null when nothing is timed, or when HIGH lasts while its trigger stays on screen
     * (ad window, Sponsored label, Strict everywhere).
     */
    val untilMillis: Long?,
)
