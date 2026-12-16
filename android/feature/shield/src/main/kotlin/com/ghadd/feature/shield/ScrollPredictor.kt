package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.exp

/**
 * Waits for the next display frame (item 24, layer 2). Android: a `Choreographer` frame callback on
 * the main thread. Tests: a plain delay of one 60 Hz frame.
 */
internal fun interface FramePacer {
    suspend fun awaitFrame()

    companion object {
        /** One frame at 60 Hz, in milliseconds. */
        const val FRAME_MILLIS = 16L

        val DELAY = FramePacer { delay(FRAME_MILLIS) }
    }
}

/**
 * Where covers in a scrolled view are between two measurements (item 24, layer 3). Pure; main
 * thread only. Times are in milliseconds on one clock.
 *
 * The covers hold the positions measured at [baseAt]. From there the content moves at the scroll's
 * velocity: two scroll distances the app reported, or the shift between two captures. The move is
 * held while scroll events keep coming, then fades out: a list that stops sends no more events.
 * It never exceeds [MAX_SHARE] of the scrolled view. A cover moved this way is less sure, so it
 * grows by [SLACK_SHARE] of the move on both sides along the scroll (lean toward hiding).
 */
internal class ScrollPredictor {
    /** The scrolled view; null for the whole window. */
    var region: BoundingBox? = null
        private set

    /** Velocity in pixels per millisecond. */
    private var vx = 0f
    private var vy = 0f
    private var hasVelocity = false
    private var velocityAt = NEVER

    /** When the covers' positions were last measured. */
    var baseAt = NEVER
        private set

    /** When the last scroll event in [region] came. */
    private var lastEventAt = NEVER

    /** The last scroll distance the app reported, and when; the next one gives a velocity. */
    private var lastMeasuredAt = NEVER

    /** When views the covers follow last measured the move; the prediction pauses while they do. */
    private var anchoredAt = NEVER

    /** True when the velocity came from the shift between captures, not from scroll distances. */
    var fromImage = false
        private set

    /** A scroll event in [scroller], with or without a distance. A new scroller starts over. */
    fun onScrollEvent(
        scroller: BoundingBox?,
        at: Long,
    ) {
        val current = region
        if (current != null && scroller != null && current.iou(scroller) < SAME_VIEW_IOU) clearVelocity()
        if (lastEventAt == NEVER || at - lastEventAt > QUIET_MILLIS) clearVelocity()
        region = scroller ?: region
        lastEventAt = maxOf(lastEventAt, at)
    }

    /**
     * The app reported a scroll distance ([dx], [dy]) at [at]; the covers were moved by it. Two in
     * a row give the velocity. The covers' positions are now those of [at].
     */
    fun onMeasured(
        dx: Float,
        dy: Float,
        at: Long,
    ) {
        val since = at - lastMeasuredAt
        if (lastMeasuredAt != NEVER && since in MIN_INTERVAL_MILLIS..MAX_GAP_MILLIS) {
            blend(dx / since, dy / since, at)
            fromImage = false
        }
        lastMeasuredAt = at
        baseAt = maxOf(baseAt, at)
    }

    /** Views the covers follow measured the move at [at]. No prediction on top of them. */
    fun onAnchored(at: Long) {
        anchoredAt = at
        baseAt = maxOf(baseAt, at)
    }

    /**
     * The content moved by ([dx], [dy]) between two captures, at [fromAt] and [toAt]. Used only
     * when no scroll distance was measured in between: those are more exact.
     */
    fun onImageShift(
        dx: Float,
        dy: Float,
        fromAt: Long,
        toAt: Long,
    ) {
        if (lastMeasuredAt > fromAt) return
        val span = toAt - fromAt
        if (span < MIN_INTERVAL_MILLIS) return
        vx = dx / span
        vy = dy / span
        hasVelocity = true
        velocityAt = toAt
        fromImage = true
    }

    /** A check placed the covers where its capture, started at [at], saw them. */
    fun onChecked(at: Long) {
        baseAt = at
    }

    /** True while the predicted move still changes, so covers need drawing each frame. */
    fun moving(now: Long): Boolean = usable(now) && now < lastEventAt + HOLD_MILLIS + FADE_MILLIS * FADE_FRAMES_TO_ZERO

    /** True when a velocity can move covers at [now]. */
    fun usable(now: Long): Boolean =
        hasVelocity &&
            lastEventAt != NEVER &&
            lastEventAt - velocityAt <= MAX_VELOCITY_AGE_MILLIS &&
            now - anchoredAt > ANCHOR_FRESH_MILLIS &&
            (vx != 0f || vy != 0f)

    /** The predicted move since [baseAt], in screen pixels, clamped to [MAX_SHARE] of [extent]. */
    fun offset(
        now: Long,
        extent: BoundingBox,
    ): Pair<Float, Float> {
        if (!usable(now) || baseAt == NEVER || now <= baseAt) return ZERO
        val time = movingTime(baseAt, now)
        val area = region ?: extent
        val maxX = area.width * MAX_SHARE
        val maxY = area.height * MAX_SHARE
        return (vx * time).coerceIn(-maxX, maxX) to (vy * time).coerceIn(-maxY, maxY)
    }

    /**
     * How much a cover moved by [offset] grows on each side, along each axis: a share of the move,
     * at most [MAX_SLACK_SHARE] of the cover's size there.
     */
    fun slack(
        offset: Pair<Float, Float>,
        box: BoundingBox,
    ): Pair<Float, Float> =
        minOf(abs(offset.first) * SLACK_SHARE, box.width * MAX_SLACK_SHARE) to
            minOf(abs(offset.second) * SLACK_SHARE, box.height * MAX_SLACK_SHARE)

    /** Forgets everything: another screen, or the shield stopped. */
    fun reset() {
        region = null
        clearVelocity()
        baseAt = NEVER
        lastEventAt = NEVER
        anchoredAt = NEVER
    }

    /** Velocity in pixels per second, for logs. */
    fun velocityText(): String =
        if (hasVelocity) "(${(vx * 1000).toInt()}, ${(vy * 1000).toInt()}) px/s${if (fromImage) " image" else ""}" else "none"

    private fun clearVelocity() {
        vx = 0f
        vy = 0f
        hasVelocity = false
        velocityAt = NEVER
        lastMeasuredAt = NEVER
        fromImage = false
    }

    private fun blend(
        x: Float,
        y: Float,
        at: Long,
    ) {
        if (hasVelocity) {
            vx += (x - vx) * BLEND
            vy += (y - vy) * BLEND
        } else {
            vx = x
            vy = y
        }
        hasVelocity = true
        velocityAt = at
    }

    /**
     * Milliseconds of full-speed motion between [from] and [to]: the scroll is held until
     * [HOLD_MILLIS] after its last event, then fades out over about [FADE_MILLIS].
     */
    private fun movingTime(
        from: Long,
        to: Long,
    ): Float {
        val hold = lastEventAt + HOLD_MILLIS
        val full = (minOf(to, hold) - from).coerceAtLeast(0L).toFloat()
        if (to <= hold) return full
        val start = maxOf(from, hold)
        val fade = FADE_MILLIS * (exp(-(start - hold) / FADE_MILLIS) - exp(-(to - hold) / FADE_MILLIS))
        return full + fade
    }

    companion object {
        private const val NEVER = Long.MIN_VALUE / 4
        private val ZERO = 0f to 0f

        /**
         * The move is held this long after the last scroll event. Android sends a list's scroll
         * events at most every 100 ms, so a list still moving sends the next one by then.
         */
        const val HOLD_MILLIS = 110L

        /** Then the move fades out with this time constant. */
        const val FADE_MILLIS = 60f

        /** After this many time constants the faded move is under 2%: drawing can stop. */
        private const val FADE_FRAMES_TO_ZERO = 4

        /** A scroll after this long without events is a new gesture: its velocity starts over. */
        const val QUIET_MILLIS = 400L

        /** Two scroll distances closer than this, or further apart than [MAX_GAP_MILLIS], give no velocity. */
        const val MIN_INTERVAL_MILLIS = 8L
        const val MAX_GAP_MILLIS = 250L

        /** A velocity measured this long before the last scroll event is not used: the scroll may have changed speed. */
        const val MAX_VELOCITY_AGE_MILLIS = 1_000L

        /** Scroll events from views that overlap less than this come from another view (a carousel in a feed). */
        const val SAME_VIEW_IOU = 0.5f

        /** Views read within this long measure the move themselves (layer 1); no prediction on top. */
        const val ANCHOR_FRESH_MILLIS = 50L

        /** Weight of a new velocity sample. */
        const val BLEND = 0.5f

        /** The predicted move stays under this share of the scrolled view. */
        const val MAX_SHARE = 0.75f

        /** A predicted cover grows by this share of its move on each side. */
        const val SLACK_SHARE = 0.3f

        /** ... and by at most this share of its own size. */
        const val MAX_SLACK_SHARE = 0.5f
    }
}
