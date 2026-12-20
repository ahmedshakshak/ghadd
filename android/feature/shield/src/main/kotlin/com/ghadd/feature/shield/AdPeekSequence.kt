package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Decision 0060: what one ad peek needs from the controller and from Android. Main thread. */
internal interface PeekSteps {
    /** Draws the overlay with no cover at all. */
    fun hide()

    /** Draws the covers again. It may be called more than once; only the first call after [hide] counts. */
    fun restore()

    /** Suspends until the frame [hide] drew is on screen. Returns when it went out, on [nanos], or null when unknown. */
    suspend fun awaitHidden(): Long?

    /** Suspends until the frame [restore] drew went out. Returns when, on [nanos], or null when unknown. */
    suspend fun awaitRestored(): Long?

    /**
     * A display screenshot into [frame]. [onRequested] runs once the request went to Android.
     * [onAnswered] runs as soon as Android answers, before the frame is read.
     */
    suspend fun screenshot(
        frame: PixelFrame,
        onRequested: () -> Unit,
        onAnswered: () -> Unit,
    ): CaptureResult

    fun nanos(): Long
}

/** One ad peek: what Android said, whether Ghadd's cover still showed in the frame, and how long it took. */
internal class PeekShot(
    val result: CaptureResult,
    val coverInFrame: Boolean,
    /** From the frame without the cover to the frame with it again. Null when Android did not say when they were drawn. */
    val uncoveredMillis: Long?,
    /** From the screenshot request to Android's answer. */
    val screenshotMillis: Long,
    /** When the frame without the cover and the frame with it again went out, on [PeekSteps.nanos]. For matching system frame logs. */
    val hiddenAtNanos: Long? = null,
    val restoredAtNanos: Long? = null,
    /** The cover came back when the request went out, not when Android answered. */
    val restoredEarly: Boolean = false,
) {
    /** True when the frame can be checked for people. */
    val usable: Boolean get() = result == CaptureResult.CAPTURED && !coverInFrame
}

/**
 * Decision 0060: one peek at a covered full-screen ad on Android 11 to 13. Hide the covers, wait
 * until a frame without them is on screen, request a display screenshot, and draw the covers again.
 * With [run]'s `restoreEarly` they come back as soon as the request went out: Android takes the
 * screenshot before the new frame reaches the screen, nearly always. Else they come back when
 * Android answers. Then check the frame: Ghadd's cover in it means the peek failed. The covers never
 * stay away longer than [MAX_UNCOVERED_MILLIS]. One call is one peek; it never retries.
 */
internal object AdPeekSequence {
    /** The covers come back after this long even when Android has not answered. */
    const val MAX_UNCOVERED_MILLIS = 500L

    suspend fun run(
        steps: PeekSteps,
        frame: PixelFrame,
        restoreEarly: Boolean,
        coverShows: (PixelFrame) -> Boolean,
    ): PeekShot =
        coroutineScope {
            steps.hide()
            val guard =
                launch {
                    delay(MAX_UNCOVERED_MILLIS)
                    steps.restore()
                }
            try {
                val goneAt = steps.awaitHidden()
                var requestedAt = steps.nanos()
                var answeredAt: Long? = null
                val result =
                    steps.screenshot(
                        frame,
                        onRequested = {
                            requestedAt = steps.nanos()
                            if (restoreEarly) steps.restore()
                        },
                        onAnswered = {
                            answeredAt = steps.nanos()
                            steps.restore()
                        },
                    )
                val answered = answeredAt ?: steps.nanos()
                steps.restore()
                guard.cancel()
                val backAt = steps.awaitRestored()
                val uncovered = if (goneAt != null && backAt != null) nanosToMillis(backAt - goneAt) else null
                val covered = result == CaptureResult.CAPTURED && coverShows(frame)
                PeekShot(result, covered, uncovered, nanosToMillis(answered - requestedAt), goneAt, backAt, restoreEarly)
            } finally {
                guard.cancel()
                steps.restore()
            }
        }

    private fun nanosToMillis(nanos: Long): Long = ShieldController.nanosToMillis(nanos.coerceAtLeast(0L))
}

/**
 * Decision 0060: tells whether Ghadd's ad cover shows in a peek frame: the frame then came before the
 * cover left the screen, or after it came back. Samples a grid over the cover, outside its [holes]. Pure.
 */
internal object CoverInFrame {
    /** Samples per side of the grid. */
    const val GRID = 24

    /** Colour difference per channel that still counts as the cover's slate. Screenshots can shift colours a little. */
    const val TOLERANCE = 12

    /** The cover shows when this share of the samples is its slate. Its label and icon take a few. */
    const val MIN_SHARE = 0.7f

    /** True when [frame] shows the cover over [cover] (screen pixels). */
    fun shows(
        frame: PixelFrame,
        cover: BoundingBox,
        holes: List<BoundingBox> = emptyList(),
    ): Boolean {
        var sampled = 0
        var slate = 0
        for (gy in 0 until GRID) {
            val sy = cover.top + (gy + 0.5f) * cover.height / GRID
            for (gx in 0 until GRID) {
                val sx = cover.left + (gx + 0.5f) * cover.width / GRID
                if (holes.any { sx >= it.left && sx < it.right && sy >= it.top && sy < it.bottom }) continue
                val x = frame.toFrameX(sx).toInt()
                val y = frame.toFrameY(sy).toInt()
                if (x !in 0 until frame.width || y !in 0 until frame.height) continue
                sampled++
                if (isSlate(frame.pixels[y * frame.width + x])) slate++
            }
        }
        return sampled > 0 && slate >= MIN_SHARE * sampled
    }

    private fun isSlate(pixel: Int): Boolean {
        val c = OverlayRenderer.COVER_COLOR
        return abs((pixel shr 16 and 0xFF) - (c shr 16 and 0xFF)) <= TOLERANCE &&
            abs((pixel shr 8 and 0xFF) - (c shr 8 and 0xFF)) <= TOLERANCE &&
            abs((pixel and 0xFF) - (c and 0xFF)) <= TOLERANCE
    }
}
