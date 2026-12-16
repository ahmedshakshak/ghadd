package com.ghadd.feature.shield

import com.ghadd.core.detection.PixelFrame
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.Gender
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AdExitStage
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.CoverState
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
    /** Why the screen is covered (item 18). Null: no text. */
    val label: ShroudLabel? = null,
)

/** Item 27: a button on an ad cover. The user's tap is the only thing that makes the shield act. */
enum class ExitButton {
    /** "Close ad": Android's Back. */
    CLOSE_AD,

    /** "Go to home screen": Android's Home. Offered when Back did not close the ad. */
    GO_HOME,
}

/**
 * Item 27: the "Close ad" buttons on an ad cover, in their own small window that takes touches.
 * [area] is where they may go (the cover, screen pixels); they never sit on [avoid]: the cut-out
 * over a close button and the open corners.
 */
data class ExitButtons(
    val stage: AdExitStage,
    val area: BoundingBox,
    val avoid: List<BoundingBox>,
)

/** Item 18: the main line on a large cover. Fixed texts: a label never names what is under the cover. */
enum class LabelText {
    /** A full-screen ad, covered while its first check runs: "Checking this ad…". */
    AD_CHECKING,

    /** A full-screen ad with a person to hide: "An ad is playing. It stays covered until it ends." */
    AD_STAYS_COVERED,

    /** Cover-first at a risky moment (a Reel or Short starts, a Sponsored post): "Checking this for you…". */
    CHECKING_FOR_YOU,

    /** Strict everywhere: "Checking…". */
    CHECKING,

    /** A protected screen the user asked to cover: "This screen can't be checked. It stays covered." */
    PROTECTED,
}

/** Item 18: a second, smaller line on an ad cover. */
enum class LabelNote {
    /** The cut-out over the close button is open: "Close button below". */
    CLOSE_BUTTON,

    /** No close button yet; the edges open after the user's delay: "Edges open in 24 s". */
    EDGES_OPEN_IN,

    /** A rewarded ad's countdown: "Ad ends in 24 s". */
    AD_ENDS_IN,
}

/** Item 18: what a large cover says. [seconds] fills the notes that count down. */
data class ShroudLabel(
    val text: LabelText,
    val note: LabelNote? = null,
    val seconds: Int? = null,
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
    /** Item 27: the buttons on an ad cover; null when none show. */
    val exit: ExitButtons? = null,
) {
    val isEmpty: Boolean get() = patches.isEmpty() && shroud == null && marks.isEmpty() && veils.isEmpty()

    companion object {
        val EMPTY = OverlayScene(HideStyle.BLUR, emptyList(), null)
    }
}

/** Item 18: the label of each kind of large cover. Small person covers get none. Pure. */
object ShroudLabels {
    /** A full-screen ad: checking, or kept covered once flagged; the note says how to get out. */
    fun ad(
        state: CoverState,
        flagged: Boolean,
        nextChangeAtMillis: Long?,
        nowMillis: Long,
    ): ShroudLabel? {
        val text = if (flagged) LabelText.AD_STAYS_COVERED else LabelText.AD_CHECKING
        return when (state) {
            CoverState.Covered ->
                if (nextChangeAtMillis == null) {
                    ShroudLabel(text)
                } else {
                    ShroudLabel(text, LabelNote.EDGES_OPEN_IN, OverlayLayout.countdownSeconds(nextChangeAtMillis - nowMillis))
                }
            is CoverState.CloseButtonCutout -> ShroudLabel(text, LabelNote.CLOSE_BUTTON)
            CoverState.EdgesUncovered -> ShroudLabel(text)
            is CoverState.RewardedCountdown ->
                ShroudLabel(
                    text,
                    LabelNote.AD_ENDS_IN,
                    OverlayLayout.countdownSeconds(state.remainingMillis),
                )
            CoverState.Revealed, CoverState.Ended -> null
        }
    }

    fun coverFirst(mode: ShieldMode): ShroudLabel =
        ShroudLabel(if (mode == ShieldMode.STRICT_EVERYWHERE) LabelText.CHECKING else LabelText.CHECKING_FOR_YOU)

    val protectedScreen: ShroudLabel = ShroudLabel(LabelText.PROTECTED)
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

    /**
     * Item 27: squares of [side] at the four corners of [window] (the ad window inside the app area,
     * so off the system bars), in the order of [Corner]. A corner that any of [people] reaches into
     * stays closed (null): the shield leans toward hiding.
     */
    fun cornerPeeks(
        window: BoundingBox,
        side: Float,
        people: List<BoundingBox>,
    ): List<BoundingBox?> {
        val w = minOf(side, window.width / 2)
        val h = minOf(side, window.height / 2)
        return Corner.entries.map { corner ->
            val left = if (corner == Corner.TOP_LEFT || corner == Corner.BOTTOM_LEFT) window.left else window.right - w
            val top = if (corner == Corner.TOP_LEFT || corner == Corner.TOP_RIGHT) window.top else window.bottom - h
            val square = BoundingBox(left, top, left + w, top + h)
            square.takeIf { people.none { it.intersection(square) > 0f } }
        }
    }

    /**
     * Item 27: where a [width] x [height] button block goes on an ad cover [area]: centred at the
     * bottom, [margin] above the cover's lower edge (so above the navigation bar, item 14). It moves
     * up past any of [avoid] it would sit on (a close-button cut-out, an open corner). Null when no
     * place inside the cover fits.
     */
    fun exitButtonRect(
        area: BoundingBox,
        avoid: List<BoundingBox>,
        width: Float,
        height: Float,
        margin: Float,
    ): BoundingBox? {
        if (width + 2 * margin > area.width || height + 2 * margin > area.height) return null
        val left = area.left + (area.width - width) / 2
        val tops = ArrayList<Float>(1 + avoid.size)
        tops.add(area.bottom - margin - height)
        for (a in avoid.sortedByDescending { it.top }) tops.add(a.top - margin - height)
        for (top in tops.sortedDescending()) {
            if (top < area.top + margin || top + height > area.bottom - margin) continue
            val rect = BoundingBox(left, top, left + width, top + height)
            if (avoid.none { it.intersection(rect) > 0f }) return rect
        }
        return null
    }

    fun countdownSeconds(remainingMillis: Long): Int = ceil(remainingMillis / 1000.0).toInt().coerceAtLeast(0)

    /**
     * Item 18: where a label block of [width] x [height] goes on a [shroud]. Centred when it fits
     * there; else just below or above a cut-out it would hide, so a close button stays clear. Always
     * [margin] inside the shroud. Null when no place fits: then the cover has no text.
     */
    fun labelRect(
        shroud: BoundingBox,
        cutouts: List<BoundingBox>,
        width: Float,
        height: Float,
        margin: Float,
    ): BoundingBox? {
        if (width + 2 * margin > shroud.width || height + 2 * margin > shroud.height) return null
        val left = shroud.left + (shroud.width - width) / 2
        val centre = shroud.top + (shroud.height - height) / 2
        val tops = ArrayList<Float>(1 + 2 * cutouts.size)
        tops.add(centre)
        for (c in cutouts.sortedBy { kotlin.math.abs((it.top + it.bottom) / 2 - (shroud.top + shroud.bottom) / 2) }) {
            tops.add(c.bottom + margin)
            tops.add(c.top - margin - height)
        }
        for (top in tops) {
            if (top < shroud.top + margin || top + height > shroud.bottom - margin) continue
            val rect = BoundingBox(left, top, left + width, top + height)
            if (cutouts.none { it.intersection(rect) > 0f }) return rect
        }
        return null
    }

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
