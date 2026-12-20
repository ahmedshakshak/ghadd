package com.ghadd.feature.shield.report

import com.ghadd.core.policy.SpecialCase

/**
 * Item 25: why a screen event started no capture, or which part of the shield the user switched off
 * (decision 0047). [label] is the word in the debug log.
 */
internal enum class SkipReason(
    val label: String,
) {
    /** The user paused the shield. */
    PAUSED("paused"),
    SCREEN_OFF("screen_off"),

    /** The app has not loaded its settings yet. */
    NO_SETTINGS("no_settings"),

    /** No app window has named the app in front since the shield connected. */
    FRONT_APP_UNKNOWN("front_app_unknown"),

    /** The keyboard, a window of system UI or our own window, not an app the user is in. */
    NOT_APP_WINDOW("not_app_window"),

    /** System UI (shade, quick settings, lock screen) covers the app. */
    SYSTEM_UI("system_ui"),

    /** A keyboard covers most of the screen. */
    KEYBOARD("keyboard"),

    /** A share sheet or "Open with" picker covers the app (item 21). */
    CHOOSER("chooser"),

    /** The event came from another app than the one in front. */
    NOT_FRONT_APP("not_front_app"),

    /** The launcher or recents is in front (decision 0044). */
    HOME_SCREEN("home_screen"),

    /** The user lets the shield ignore this app, or it is Ghadd itself. */
    APP_IGNORED("app_ignored"),
    MODELS_LOADING("models_loading"),
    MODELS_MISSING("models_missing"),

    /** A capture is running; one more follows it. */
    CAPTURE_IN_FLIGHT("capture_in_flight"),

    /** Android allows about 3 captures a second; the next one waits. */
    RATE_LIMIT("rate_limit"),

    /** Hide people while scrolling is off (decisions 0047, 0059): no screenshot and no model outside a special case. */
    PEOPLE_OFF("people_off"),

    /** Cover full-screen ads is off: a full-screen ad window is not covered as a whole. */
    AD_COVER_OFF("ad_cover_off"),

    /** The hole over an ad's X is off: no X search, no element-tree read for it, no cut-out. */
    X_HOLE_OFF("x_hole_off"),

    /** The corner peek is off: the corners of a covered ad stay closed. */
    CORNER_PEEK_OFF("corner_peek_off"),

    /** Cover first at Sponsored posts is off: no tree read for the label. */
    SPONSORED_OFF("sponsored_off"),

    /** Cover first at the start of Reels and Shorts is off: no tree read for the player. */
    SHORT_VIDEO_OFF("short_video_off"),

    /**
     * This build may not cover ads (decision 0011 fallback): a full-screen ad or a Sponsored post
     * only makes the shield check sooner.
     */
    AD_COVER_NOT_ALLOWED("ad_cover_not_allowed"),

    /**
     * Android 11 to 13: a full-screen ad is covered. A display screenshot would show the cover, so
     * only the ad's peeks capture (decision 0060).
     */
    AD_COVERED("ad_covered"),
}

/**
 * Item 25 (debug mode): one line per reason and app, `skip <reason> <package>`, at most once per
 * [everyMillis]. For [SkipReason.NOT_FRONT_APP] it also names the app the shield thinks is in front.
 * Main thread only.
 */
internal class SkipLog(
    private val everyMillis: Long = EVERY_MILLIS,
) {
    private val next = HashMap<String, Long>()

    /** The line to log now, or null when the same reason and app were logged too recently. */
    fun line(
        reason: SkipReason,
        packageName: String?,
        frontPackage: String?,
        nowMillis: Long,
    ): String? {
        val key = "${reason.label} $packageName"
        val due = next[key]
        if (due != null && nowMillis < due) return null
        if (next.size >= MAX_KEYS) next.clear()
        next[key] = nowMillis + everyMillis
        val line = "skip ${reason.label} ${packageName ?: "-"}"
        return if (reason == SkipReason.NOT_FRONT_APP) "$line front ${frontPackage ?: "-"}" else line
    }

    /**
     * Decision 0059: `capture people_off <case> <package>`. A capture ran for a special case with Hide
     * people while scrolling off. Null when the same case and app were logged too recently.
     */
    fun special(
        case: SpecialCase,
        packageName: String?,
        nowMillis: Long,
    ): String? {
        val key = "special ${case.label} $packageName"
        val due = next[key]
        if (due != null && nowMillis < due) return null
        if (next.size >= MAX_KEYS) next.clear()
        next[key] = nowMillis + everyMillis
        return "capture people_off ${case.label} ${packageName ?: "-"}"
    }

    companion object {
        /** The same reason for the same app is logged at most this often. */
        const val EVERY_MILLIS = 2_000L

        /** Reason and app pairs remembered, at most. */
        const val MAX_KEYS = 64
    }
}
