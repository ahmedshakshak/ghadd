package com.ghadd.core.policy

/**
 * Decision 0060: Android 11 to 13 cover a full-screen ad at once, as Android 14 does. A display
 * screenshot there shows Ghadd's own cover, so the shield lifts the cover for one short peek:
 * one screenshot, then the cover is back. [AdPeekPlan] decides when to peek and what each peek means.
 */
object AdPeek {
    /** Android 11: the first version with accessibility screenshots (decision 0017). */
    const val MIN_API = 30

    /** Android 13. Android 14 captures the ad's window without the cover (decision 0005). */
    const val MAX_API = RiskEvaluator.MIN_COVER_FIRST_API - 1

    /** The first peek comes when an ad has settled on Android 14 (item 23): its first frames often show a loading screen. */
    const val FIRST_PEEK_AFTER_MILLIS = AdCoverController.SETTLE_MILLIS

    /** A second peek comes this long after the first. */
    const val AGAIN_AFTER_MILLIS = 2_000L

    /** Peeks per ad, at most. A failed peek counts. */
    const val MAX_PEEKS = 2

    /** True when this Android version covers ads with peeks. Android 14 and newer never peek. */
    fun appliesTo(apiLevel: Int): Boolean = apiLevel in MIN_API..MAX_API
}

/** What one peek found. */
enum class PeekFinding(
    val label: String,
) {
    /** Someone to hide: a target answer, all people, or the rest that light mode covers. */
    TARGET("target"),

    /** People, all shown by the hide policy, or nobody, on a frame with content. */
    NOBODY("nobody"),

    /** Only people not decided yet. */
    NOT_SURE("not sure"),

    /** Nobody, on a frame of one plain colour: the ad may still be loading (item 23). */
    BLANK("blank frame"),

    /** No frame to check: Ghadd's cover was in it, the screenshot failed, or the model threw. */
    FAILED("failed"),
    ;

    companion object {
        private val TO_HIDE = setOf(HideRule.ALL_PEOPLE, HideRule.TARGET_VOTE, HideRule.REST_COVERED)

        /**
         * The finding of a checked peek frame. [hidden] and [shown] are the rules of the people in
         * it. [blank] is true for a frame of one plain colour.
         */
        fun of(
            hidden: List<HideRule>,
            shown: List<HideRule>,
            blank: Boolean,
        ): PeekFinding =
            when {
                hidden.any { it in TO_HIDE } -> TARGET
                hidden.any { it == HideRule.NOT_SURE_YET } || shown.any { it == HideRule.CHECKING } -> NOT_SURE
                blank -> BLANK
                else -> NOBODY
            }
    }
}

/** What the shield does after a peek. */
enum class PeekVerdict(
    val label: String,
) {
    /** The ad stays covered until it ends. */
    KEEP_COVERED("keep covered"),

    /** The cover goes. The normal checks go on while the ad shows. */
    UNCOVER("uncover"),

    /** One more peek, [AdPeek.AGAIN_AFTER_MILLIS] later. */
    PEEK_AGAIN("peek again"),
}

/**
 * Decision 0060: the peeks of one covered ad on Android 11 to 13. At most [AdPeek.MAX_PEEKS]: a
 * peek that finds only people not decided yet, or that fails, asks for one more. Never more.
 * With [keepCovered] ("Keep it covered to the end") there is no peek at all. Not thread-safe.
 */
class AdPeekPlan(
    openedAtMillis: Long,
    keepCovered: Boolean,
) {
    /** Peeks done so far, failed ones included. */
    var peeks = 0
        private set

    /** When the next peek is due, or null when none comes. */
    var nextPeekAtMillis: Long? = if (keepCovered) null else openedAtMillis + AdPeek.FIRST_PEEK_AFTER_MILLIS
        private set

    /** The verdict of the last peek, or null before any. */
    var lastVerdict: PeekVerdict? = null
        private set

    /** True when a peek is due at [nowMillis]. */
    fun due(nowMillis: Long): Boolean = nextPeekAtMillis?.let { nowMillis >= it } == true

    /**
     * A peek ended with [finding]. [safetyCheckFirst] decides a second peek that is still not sure:
     * on keeps the ad covered, off shows it. A second blank frame keeps it covered, as on Android 14
     * (item 23). A peek that was not due changes nothing.
     */
    fun onPeek(
        finding: PeekFinding,
        nowMillis: Long,
        safetyCheckFirst: Boolean,
    ): PeekVerdict {
        if (nextPeekAtMillis == null) return lastVerdict ?: PeekVerdict.KEEP_COVERED
        peeks++
        val more = peeks < AdPeek.MAX_PEEKS
        val verdict =
            when (finding) {
                PeekFinding.TARGET -> PeekVerdict.KEEP_COVERED
                PeekFinding.NOBODY -> PeekVerdict.UNCOVER
                PeekFinding.NOT_SURE ->
                    when {
                        more -> PeekVerdict.PEEK_AGAIN
                        safetyCheckFirst -> PeekVerdict.KEEP_COVERED
                        else -> PeekVerdict.UNCOVER
                    }
                PeekFinding.BLANK, PeekFinding.FAILED -> if (more) PeekVerdict.PEEK_AGAIN else PeekVerdict.KEEP_COVERED
            }
        nextPeekAtMillis = if (verdict == PeekVerdict.PEEK_AGAIN) nowMillis + AdPeek.AGAIN_AFTER_MILLIS else null
        lastVerdict = verdict
        return verdict
    }

    /** A capture already found someone to hide in the ad: it stays covered, and no peek comes. */
    fun keepCovered() {
        nextPeekAtMillis = null
        lastVerdict = PeekVerdict.KEEP_COVERED
    }
}
