package com.ghadd.feature.shield

import com.ghadd.core.detection.Detection
import com.ghadd.core.model.BoundingBox
import kotlin.math.sign

/** What limited a person's cover (decision 0039, amended 2026-12-21). */
internal enum class ClipSource(
    val label: String,
) {
    NONE("none"),

    /** The photo or video view the person is in. */
    MEDIA("media"),

    /** No media view: the person's face. */
    FACE("face"),

    /** The box lies on several photos or videos: one cover per picture ([PersonClip.parts]). */
    SPLIT("split"),

    /** Rule 2: a giant weak box on several pictures. No cover, or only the face's. */
    SKIPPED("skipped"),
}

/**
 * Debug reports (decision 0046): one person's cover before and after its limit. Areas in square
 * screen pixels. [parts]: covers drawn for the person; for [ClipSource.SKIPPED], the pictures its
 * box spans. [trims]: frames drawn since the last check with the trailing edge trimmed.
 */
internal class ClipNote(
    val source: ClipSource,
    val before: Float,
    val after: Float,
    val parts: Int = 1,
    val trims: Int = 0,
)

/**
 * A person's covers and what limited them. Screen pixels. One rect, or one per picture for a
 * [ClipSource.SPLIT], or none or the face's for [ClipSource.SKIPPED]. [trimmed]: the trailing edge
 * lost its margin while the content moved.
 */
internal class ClippedCover(
    val rects: List<BoundingBox>,
    val source: ClipSource,
    val trimmed: Boolean = false,
) {
    constructor(rect: BoundingBox, source: ClipSource, trimmed: Boolean = false) : this(listOf(rect), source, trimmed)

    /** All the person's covers in one box. An empty box at the origin when there is none. */
    val rect: BoundingBox =
        rects.reduceOrNull {
            a,
            b,
            ->
            BoundingBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
        }
            ?: BoundingBox(0f, 0f, 0f, 0f)

    /** The area the covers hide. Parts do not overlap. */
    val area: Float get() = rects.sumOf { it.area.toDouble() }.toFloat()
}

/** Which way the content moves on screen: -1, 0 or 1 on each axis. Content moving up has [y] -1. */
internal data class MoveDirection(
    val x: Int,
    val y: Int,
) {
    companion object {
        /** The direction of a move of ([dx], [dy]) pixels. Null for no move. */
        fun of(
            dx: Float,
            dy: Float,
        ): MoveDirection? = if (dx == 0f && dy == 0f) null else MoveDirection(dx.sign.toInt(), dy.sign.toInt())
    }
}

/**
 * Decision 0039, amended 2026-12-21 (cover box tuning): a detection over most of the screen with a
 * weak score. Galaxy S26, Facebook: such a box spanned two posts. It is tracked and votes as any
 * box. When it lies on two or more pictures ([PersonClip.parts]) it gets no cover.
 */
internal object GiantBoxes {
    /** A box over this share of the screen's area is giant. */
    const val MIN_SCREEN_SHARE = 0.6f

    /** A giant box scoring below this is weak. Giant boxes alone in a frame scored 0.71 to 0.95 (S26, A13 reports). */
    const val MIN_SCORE = 0.5f

    fun isGiantWeak(
        detection: Detection,
        screen: BoundingBox,
    ): Boolean = screen.area > 0f && detection.score < MIN_SCORE && detection.box.area > screen.area * MIN_SCREEN_SHARE
}

/**
 * A person cannot reach past the picture they are in (decision 0039, amended 2026-12-21). Pure rules,
 * screen pixels. A limit only shrinks a cover. It never removes one, and never cuts the face box
 * plus its margin.
 */
internal object PersonClip {
    /** A photo or video view must hold at least this share of the person's box. */
    const val MEDIA_MIN_BOX = 0.5f

    /** It must also hold this share of the face box. A face cut by the picture's edge still counts. */
    const val MEDIA_MIN_FACE = 0.8f

    /**
     * Without a media view, a cover reaches at most this many face heights below the face. On 155
     * real crops with a usable face (S26 and A13 reports), standing people reached 11.7 at most.
     */
    const val FACE_HEIGHTS_BELOW = 13f

    /** And at most this many face widths beyond each side of the face. The same crops reached 4.2. */
    const val FACE_WIDTHS_SIDE = 4.5f

    /** A side this close to its list's or window's edge, or past it, may be cut there. Screen pixels. */
    const val CUT_TOLERANCE = 2f

    /** Rule 1: a picture must hold at least this share of the person's box to be a part of a split. */
    const val PART_MIN_BOX = 0.15f

    /** Two pictures whose shares of the box overlap more than this, of the smaller share, are one picture. */
    const val PART_MAX_OVERLAP = 0.25f

    /** At most this many parts per person. */
    const val MAX_PARTS = 4

    /** Words in a content description that mark a photo or video. English and Arabic. */
    private val MEDIA_WORDS = arrayOf("image", "photo", "picture", "video", "صورة", "فيديو")

    /**
     * True for a view that shows a photo or video: by its class (an image, video, texture or surface
     * view, or a web image), or by its content description. Size alone never counts: a transparent
     * view over part of a picture would cut the person.
     */
    fun isMediaView(
        className: String?,
        description: CharSequence?,
    ): Boolean = AnchorRules.isMedia(className) || (description != null && MEDIA_WORDS.any { description.contains(it, ignoreCase = true) })

    /** True when [media] can limit the cover of [box]: it holds most of the box, and the [face] if one is known. */
    fun holds(
        media: BoundingBox,
        box: BoundingBox,
        face: BoundingBox?,
    ): Boolean {
        if (box.area <= 0f || media.area <= 0f) return false
        if (media.intersection(box) / box.area < MEDIA_MIN_BOX) return false
        return face == null || (face.area > 0f && media.intersection(face) / face.area >= MEDIA_MIN_FACE)
    }

    /**
     * Android gives a view's visible bounds. A photo cut by its list or window ends at that edge on
     * screen, but goes on behind it. Such a side of [media] limits nothing: it is moved far away.
     * [viewport] is the nearest scrolling view inside the window, or the window.
     */
    fun uncut(
        media: BoundingBox,
        viewport: BoundingBox,
    ): BoundingBox =
        BoundingBox(
            if (media.left <= viewport.left + CUT_TOLERANCE) -FAR else media.left,
            if (media.top <= viewport.top + CUT_TOLERANCE) -FAR else media.top,
            if (media.right >= viewport.right - CUT_TOLERANCE) FAR else media.right,
            if (media.bottom >= viewport.bottom - CUT_TOLERANCE) FAR else media.bottom,
        )

    /**
     * Rule 1: the separate photo or video views [box] lies on, from [views] (cut sides open, as
     * [uncut] gives). Each holds at least [PART_MIN_BOX] of the box. The view that holds the [face]
     * counts however little of the box it holds. Nested views count once, the largest share kept.
     * Empty when fewer than two remain: a real person cannot stand across two posts.
     */
    fun parts(
        box: BoundingBox,
        views: List<BoundingBox>,
        face: BoundingBox?,
    ): List<BoundingBox> {
        if (box.area <= 0f || views.size < 2) return emptyList()
        val faceView =
            face?.takeIf { it.area > 0f }?.let { f ->
                views.filter { it.intersection(f) / f.area >= MEDIA_MIN_FACE }.minByOrNull { it.intersection(box) }
            }
        val kept = ArrayList<BoundingBox>(MAX_PARTS)
        for (view in views.sortedByDescending { it.intersection(box) }) {
            if (kept.size == MAX_PARTS) break
            if (view !== faceView && view.intersection(box) < box.area * PART_MIN_BOX) continue
            if (kept.none { overlapping(it, view, box) }) kept.add(view)
        }
        if (faceView != null && faceView !in kept && kept.none { overlapping(it, faceView, box) }) {
            if (kept.size == MAX_PARTS) kept.removeAt(kept.size - 1)
            kept.add(faceView)
        }
        return if (kept.size >= 2) kept else emptyList()
    }

    /** Where a person with [face] can reach. No limit above the face: raised arms. */
    fun faceLimit(face: BoundingBox): BoundingBox =
        BoundingBox(
            face.left - FACE_WIDTHS_SIDE * face.width,
            -FAR,
            face.right + FACE_WIDTHS_SIDE * face.width,
            face.bottom + FACE_HEIGHTS_BELOW * face.height,
        )

    /**
     * The cover of [box] inside [clip], with its margin ([OverlayLayout.patchRect]), limited by the
     * [media] view the person is in, or else by the [face]. [media] must have passed [holds]. With
     * two or more [parts] ([PersonClip.parts]) the cover is cut into one per part instead.
     *
     * While the content is [moving], the media views keep the cover's margin. Rule 3: when the
     * [direction] is known, only on the edge the content moves toward. The trailing edge then ends
     * at the media view, or at the box with no media view. Null when the cover lies outside [clip].
     *
     * Rule 2: a [giantWeak] box with two or more [parts] gets no cover ([ClipSource.SKIPPED]). Only
     * its face box plus margin stays, when a face is known.
     */
    fun cover(
        box: BoundingBox,
        clip: BoundingBox,
        media: BoundingBox?,
        face: BoundingBox?,
        moving: Boolean = false,
        direction: MoveDirection? = null,
        parts: List<BoundingBox> = emptyList(),
        giantWeak: Boolean = false,
    ): ClippedCover? {
        val dir = direction.takeIf { moving } ?: return coverWith(box, clip, media, face, moving, null, parts, giantWeak)
        val cut = coverWith(box, clip, media, face, moving, dir, parts, giantWeak) ?: return null
        val whole = coverWith(box, clip, media, face, moving, null, parts, giantWeak)
        return if (whole != null && whole.rects == cut.rects) cut else ClippedCover(cut.rects, cut.source, trimmed = true)
    }

    private fun coverWith(
        box: BoundingBox,
        clip: BoundingBox,
        media: BoundingBox?,
        face: BoundingBox?,
        moving: Boolean,
        dir: MoveDirection?,
        parts: List<BoundingBox>,
        giantWeak: Boolean,
    ): ClippedCover? {
        val full = OverlayLayout.patchRect(box, clip) ?: return null
        val floor = face?.takeIf { it.area > 0f }?.let { OverlayLayout.patchRect(it, full) }
        if (giantWeak && parts.size >= 2) return ClippedCover(listOfNotNull(floor), ClipSource.SKIPPED)
        if (parts.size >= 2) split(full, box, parts, face, floor, moving, dir)?.let { return ClippedCover(it, ClipSource.SPLIT) }
        // Rule 3: with no media view, the trailing edge ends at the box.
        val start = if (dir != null && media == null) trailingTrimmed(full, box, dir) else full
        val limit: BoundingBox
        val source: ClipSource
        when {
            media != null -> {
                limit = movingLimit(media, box, moving, dir)
                source = ClipSource.MEDIA
            }
            face != null && face.area > 0f -> {
                limit = faceLimit(face)
                source = ClipSource.FACE
            }
            else -> return ClippedCover(start, ClipSource.NONE)
        }
        val limited = OverlayLayout.intersect(start, limit) ?: return ClippedCover(start, ClipSource.NONE)
        val rect = if (floor == null) limited else union(limited, floor)
        return if (rect == start) ClippedCover(start, ClipSource.NONE) else ClippedCover(rect, source)
    }

    /**
     * Rule 1: one cover per part. The part that holds the face keeps the face box plus its margin.
     * A face on no part keeps its own cover. Null when no part meets the cover: it stays whole.
     */
    private fun split(
        full: BoundingBox,
        box: BoundingBox,
        parts: List<BoundingBox>,
        face: BoundingBox?,
        floor: BoundingBox?,
        moving: Boolean,
        dir: MoveDirection?,
    ): List<BoundingBox>? {
        val rects = ArrayList<BoundingBox>(parts.size + 1)
        var faceDone = floor == null
        for (part in parts) {
            val r = OverlayLayout.intersect(full, movingLimit(part, box, moving, dir)) ?: continue
            if (!faceDone && face != null && part.intersection(face) / face.area >= MEDIA_MIN_FACE) {
                rects.add(union(r, floor!!))
                faceDone = true
            } else {
                rects.add(r)
            }
        }
        if (rects.isEmpty()) return null
        if (!faceDone) rects.add(floor!!)
        return rects
    }

    /**
     * Rule 3, with no media view: while the content moves one way, the cover's [full] rect keeps its
     * margin only on the edge the content moves toward. The trailing edge ends at [box].
     */
    private fun trailingTrimmed(
        full: BoundingBox,
        box: BoundingBox,
        dir: MoveDirection,
    ): BoundingBox {
        val l = if (dir.x > 0) maxOf(full.left, minOf(box.left, full.right)) else full.left
        val t = if (dir.y > 0) maxOf(full.top, minOf(box.top, full.bottom)) else full.top
        val r = if (dir.x < 0) minOf(full.right, maxOf(box.right, l)) else full.right
        val b = if (dir.y < 0) minOf(full.bottom, maxOf(box.bottom, t)) else full.bottom
        return BoundingBox(l, t, r, b)
    }

    /**
     * A photo's limit on its cover. Still: the photo. Moving: the photo with the cover's margin, which
     * hides a cover that trails or leads. Rule 3: with a known [dir], the margin only on the leading edge.
     */
    private fun movingLimit(
        media: BoundingBox,
        box: BoundingBox,
        moving: Boolean,
        dir: MoveDirection?,
    ): BoundingBox {
        if (!moving) return media
        val dx = maxOf(box.width * OverlayLayout.PATCH_MARGIN, OverlayLayout.MIN_PATCH_MARGIN)
        val dy = maxOf(box.height * OverlayLayout.PATCH_MARGIN, OverlayLayout.MIN_PATCH_MARGIN)
        if (dir == null) return BoundingBox(media.left - dx, media.top - dy, media.right + dx, media.bottom + dy)
        return BoundingBox(
            media.left - if (dir.x > 0) 0f else dx,
            media.top - if (dir.y > 0) 0f else dy,
            media.right + if (dir.x < 0) 0f else dx,
            media.bottom + if (dir.y < 0) 0f else dy,
        )
    }

    /** Two parts overlap when their shares of [box] overlap more than [PART_MAX_OVERLAP] of the smaller. */
    private fun overlapping(
        a: BoundingBox,
        b: BoundingBox,
        box: BoundingBox,
    ): Boolean {
        val pa = OverlayLayout.intersect(a, box) ?: return false
        val pb = OverlayLayout.intersect(b, box) ?: return false
        return pa.intersection(pb) > minOf(pa.area, pb.area) * PART_MAX_OVERLAP
    }

    /**
     * [limit] moved and stretched the way a cover went from [from] to [to]: each side by the same
     * distance. A prediction that stretches a cover stretches its limit too.
     */
    fun followed(
        limit: BoundingBox?,
        from: BoundingBox,
        to: BoundingBox,
    ): BoundingBox? {
        if (limit == null || from == to) return limit
        val l = limit.left + to.left - from.left
        val t = limit.top + to.top - from.top
        val r = limit.right + to.right - from.right
        val b = limit.bottom + to.bottom - from.bottom
        return BoundingBox(minOf(l, r), minOf(t, b), maxOf(l, r), maxOf(t, b))
    }

    private fun union(
        a: BoundingBox,
        b: BoundingBox,
    ): BoundingBox = BoundingBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

    /** "No limit" on a side, far beyond any screen. */
    private const val FAR = 1_000_000f
}
