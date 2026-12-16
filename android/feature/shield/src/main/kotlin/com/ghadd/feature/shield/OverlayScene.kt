package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AnswerSource
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** How one hidden person is drawn (decision 0029). */
enum class HideStyle {
    /** A heavy blur cut from the captured frame. */
    BLUR,

    /** An opaque calm-colored rectangle with a small icon. */
    COVER,
    ;

    companion object {
        /** Blur mode blurs. The stricter modes cover, so no outline shows through. */
        fun forMode(mode: ShieldMode): HideStyle = if (mode == ShieldMode.BLUR) BLUR else COVER
    }
}

/** A tiny block-averaged image of one person. Drawn stretched with filtering, it reads as a heavy blur. */
class BlurPatch(
    val columns: Int,
    val rows: Int,
    /** ARGB, row by row. */
    val pixels: IntArray,
) {
    init {
        require(columns > 0 && rows > 0 && pixels.size == columns * rows) { "bad blur patch" }
    }
}

/** One hidden person. [box] is in screen pixels. */
data class Patch(
    val trackId: Int,
    val box: BoundingBox,
    val blur: BlurPatch? = null,
)

/** Why a whole window is covered. */
enum class ShroudReason { COVER_FIRST, AD, PROTECTED_SCREEN }

/** Covers a whole window, except [cutouts] (decisions 0011, 0014). Screen pixels. */
data class Shroud(
    val bounds: BoundingBox,
    val reason: ShroudReason,
    val cutouts: List<BoundingBox> = emptyList(),
    /** Shown on rewarded ads: whole seconds left. */
    val countdownSeconds: Int? = null,
)

/**
 * Developer view (decision 0044): one person the detector found, outlined, with the classifier's
 * answer as [label]. [shown] is true when the shield decided to show the person. Drawn on top of
 * the covers as a thin outline and text only, so it never reveals what a cover hides. Screen pixels.
 */
data class DetectionMark(
    val box: BoundingBox,
    val label: String,
    val shown: Boolean,
)

/** Label text of a [DetectionMark]. */
object DetectionLabel {
    /**
     * "F 0.93 face" or "M 0.97 body" for an answer and where it came from (decision 0043), "?" before
     * any, "? conflict" when face and body disagreed. ASCII digits and words in every locale.
     */
    fun text(
        gender: Gender,
        confidence: Float,
        source: AnswerSource = AnswerSource.BODY,
    ): String =
        when (gender) {
            Gender.FEMALE -> "F ${twoDecimals(confidence)} ${source.label}"
            Gender.MALE -> "M ${twoDecimals(confidence)} ${source.label}"
            Gender.UNKNOWN -> if (source == AnswerSource.CONFLICT) "? ${source.label}" else "?"
        }

    private fun twoDecimals(value: Float): String = String.format(Locale.ROOT, "%.2f", value.coerceIn(0f, 1f))
}

/**
 * Everything the overlay draws. [marks] are the developer view; empty unless it is on. [veils] hide
 * scrolled content no check has seen yet (item 16): new content entering a list, or a whole list
 * whose scroll could not be measured.
 */
data class OverlayScene(
    val style: HideStyle,
    val patches: List<Patch>,
    val shroud: Shroud? = null,
    val marks: List<DetectionMark> = emptyList(),
    val veils: List<BoundingBox> = emptyList(),
) {
    val isEmpty: Boolean get() = patches.isEmpty() && shroud == null && marks.isEmpty() && veils.isEmpty()

    companion object {
        val EMPTY = OverlayScene(HideStyle.BLUR, emptyList(), null)
    }
}

/** Geometry for the overlay. Pure functions, screen pixels. */
object OverlayLayout {
    /**
     * Each patch grows by this share of its size on every side, so hair and limbs at the edge stay
     * hidden. Detector boxes often start below the top of the head (decision 0039, amended).
     */
    const val PATCH_MARGIN = 0.10f

    /** Every side grows by at least this many screen pixels, so small patches get a margin too. */
    const val MIN_PATCH_MARGIN = 8f

    /** With no close button found in time, this share of the shorter screen side is uncovered at every edge (decision 0014). */
    const val EDGE_BAND = 0.12f

    /** Cut-outs grow by this share of the button's size, so the whole button shows. */
    const val CUTOUT_MARGIN = 0.15f

    fun patchRect(
        box: BoundingBox,
        clip: BoundingBox,
    ): BoundingBox? = grow(box, PATCH_MARGIN, MIN_PATCH_MARGIN).clippedTo(clip)

    fun cutoutRect(
        button: BoundingBox,
        clip: BoundingBox,
    ): BoundingBox? = grow(button, CUTOUT_MARGIN).clippedTo(clip)

    /** The shroud after the edges are uncovered. */
    fun edgesUncovered(bounds: BoundingBox): BoundingBox {
        val band = minOf(bounds.width, bounds.height) * EDGE_BAND
        return BoundingBox(bounds.left + band, bounds.top + band, bounds.right - band, bounds.bottom - band)
    }

    /**
     * [screen] minus the system bars (item 14): [left], [top], [right] and [bottom] are the status
     * bar and navigation bar insets in pixels, as `WindowInsets` gives them for the current rotation.
     * Insets that leave nothing give the whole screen.
     */
    fun appArea(
        screen: BoundingBox,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): BoundingBox {
        val l = screen.left + left.coerceAtLeast(0f)
        val t = screen.top + top.coerceAtLeast(0f)
        val r = screen.right - right.coerceAtLeast(0f)
        val b = screen.bottom - bottom.coerceAtLeast(0f)
        return if (r <= l || b <= t) screen else BoundingBox(l, t, r, b)
    }

    fun shifted(
        box: BoundingBox,
        dx: Float,
        dy: Float,
    ): BoundingBox = BoundingBox(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy)

    fun countdownSeconds(remainingMillis: Long): Int = ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(0)

    /** The overlap of [a] and [b], or null when they do not overlap. */
    fun intersect(
        a: BoundingBox,
        b: BoundingBox,
    ): BoundingBox? = a.clippedTo(b)

    private fun grow(
        box: BoundingBox,
        share: Float,
        minimum: Float = 0f,
    ): BoundingBox {
        val dx = maxOf(box.width * share, minimum)
        val dy = maxOf(box.height * share, minimum)
        return BoundingBox(box.left - dx, box.top - dy, box.right + dx, box.bottom + dy)
    }

    private fun BoundingBox.clippedTo(clip: BoundingBox): BoundingBox? {
        val l = maxOf(left, clip.left)
        val t = maxOf(top, clip.top)
        val r = minOf(right, clip.right)
        val b = minOf(bottom, clip.bottom)
        return if (r <= l || b <= t) null else BoundingBox(l, t, r, b)
    }
}

/** Builds [BlurPatch]es by averaging blocks of the frame. */
object Pixelator {
    /** Blocks along the longer side of a person. Few blocks: faces and bodies become color washes. */
    const val BLOCKS = 6

    /** Samples per block side; enough for a stable average, cheap enough for every frame. */
    private const val SAMPLES = 4

    /** A patch for [screenBox] from [frame], or null if the box is outside the frame. */
    fun pixelate(
        frame: PixelFrame,
        screenBox: BoundingBox,
    ): BlurPatch? {
        val left = frame.toFrameX(screenBox.left).coerceIn(0f, frame.width.toFloat())
        val top = frame.toFrameY(screenBox.top).coerceIn(0f, frame.height.toFloat())
        val right = frame.toFrameX(screenBox.right).coerceIn(0f, frame.width.toFloat())
        val bottom = frame.toFrameY(screenBox.bottom).coerceIn(0f, frame.height.toFloat())
        val w = right - left
        val h = bottom - top
        if (w < 1f || h < 1f) return null
        val block = maxOf(w, h) / BLOCKS
        val columns = (w / block).roundToInt().coerceIn(1, BLOCKS)
        val rows = (h / block).roundToInt().coerceIn(1, BLOCKS)
        val out = IntArray(columns * rows)
        val bw = w / columns
        val bh = h / rows
        for (row in 0 until rows) {
            for (col in 0 until columns) {
                var r = 0
                var g = 0
                var b = 0
                for (sy in 0 until SAMPLES) {
                    val y = (top + (row + (sy + 0.5f) / SAMPLES) * bh).toInt().coerceIn(0, frame.height - 1)
                    for (sx in 0 until SAMPLES) {
                        val x = (left + (col + (sx + 0.5f) / SAMPLES) * bw).toInt().coerceIn(0, frame.width - 1)
                        val p = frame.pixels[y * frame.width + x]
                        r += p shr 16 and 0xFF
                        g += p shr 8 and 0xFF
                        b += p and 0xFF
                    }
                }
                val n = SAMPLES * SAMPLES
                out[row * columns + col] = (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
            }
        }
        return BlurPatch(columns, rows, out)
    }
}
