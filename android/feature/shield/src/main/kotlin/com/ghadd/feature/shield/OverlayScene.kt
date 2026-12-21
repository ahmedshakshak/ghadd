package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.Gender
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.policy.AnswerSource
import com.ghadd.core.policy.CoverState
import java.util.Locale
import kotlin.math.ceil

/** How hidden people are drawn (decisions 0029, 0061). */
enum class HideStyle {
    /** A heavy blur of the person's own region, from the frame they were found in. */
    BLUR,

    /** An opaque calm-colored rectangle with a small icon. */
    COVER,
    ;

    companion object {
        fun of(look: CoverLook): HideStyle = if (look == CoverLook.BLURRED) BLUR else COVER
    }
}

/**
 * One hidden person. [box] is in screen pixels. [blur] is drawn under it, clipped to it; null is solid.
 * Decision 0039, amended 2026-12-21: [media] is the photo or video view the person is in, and [face]
 * their face; both limit the cover ([PersonClip]) and move with it. [parts]: the separate pictures
 * the box lies on; the cover is cut into one per part. [giantWeak]: a giant weak box, skipped
 * instead when it lies on several pictures. The overlay gets none of them.
 */
data class Patch(
    val trackId: Int,
    val box: BoundingBox,
    val blur: PlacedBlur? = null,
    val media: BoundingBox? = null,
    val face: BoundingBox? = null,
    val parts: List<BoundingBox> = emptyList(),
    val giantWeak: Boolean = false,
) {
    /** The cover, its blur and its limits, moved with the content. */
    fun moved(
        dx: Float,
        dy: Float,
    ): Patch =
        copy(
            box = OverlayLayout.shifted(box, dx, dy),
            blur = blur?.shifted(dx, dy),
            media = media?.let { OverlayLayout.shifted(it, dx, dy) },
            face = face?.let { OverlayLayout.shifted(it, dx, dy) },
            parts = parts.map { OverlayLayout.shifted(it, dx, dy) },
        )
}

/** Why a whole window, or a Sponsored post ([POST], decision 0049), is covered. */
enum class ShroudReason { COVER_FIRST, AD, PROTECTED_SCREEN, POST }

/** Covers a whole window, except [cutouts] (decisions 0011, 0014), or one Sponsored post (decision 0049). Screen pixels. */
data class Shroud(
    val bounds: BoundingBox,
    val reason: ShroudReason,
    val cutouts: List<BoundingBox> = emptyList(),
    /** Why the screen is covered (item 18). Null: no text. */
    val label: ShroudLabel? = null,
    /** Decision 0061: the blurred screen drawn under it, clipped to it. Null is solid. */
    val backdrop: PlacedBlur? = null,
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
 * whose scroll could not be measured. [posts] cover Sponsored posts first, each at its own frame
 * (decision 0049). [peek] lifts every cover for one ad peek on Android 11 to 13 (decision 0060):
 * the window stays, and draws nothing.
 */
data class OverlayScene(
    val style: HideStyle,
    val patches: List<Patch>,
    val shroud: Shroud? = null,
    val marks: List<DetectionMark> = emptyList(),
    val veils: List<BoundingBox> = emptyList(),
    val posts: List<Shroud> = emptyList(),
    val peek: Boolean = false,
) {
    val isEmpty: Boolean get() = patches.isEmpty() && shroud == null && marks.isEmpty() && veils.isEmpty() && posts.isEmpty()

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
