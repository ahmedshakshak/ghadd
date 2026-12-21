package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox

/** What limited a person's cover (decision 0039, amended 2026-12-21). */
internal enum class ClipSource(
    val label: String,
) {
    NONE("none"),

    /** The photo or video view the person is in. */
    MEDIA("media"),

    /** No media view: the person's face. */
    FACE("face"),
}

/** Debug reports (decision 0046): one person's cover before and after its limit. Areas in square screen pixels. */
internal class ClipNote(
    val source: ClipSource,
    val before: Float,
    val after: Float,
)

/** A person's cover and what limited it. Screen pixels. */
internal class ClippedCover(
    val rect: BoundingBox,
    val source: ClipSource,
)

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
     * [media] view the person is in, or else by the [face]. [media] must have passed [holds]. While
     * the content is [moving], the media view keeps the cover's margin. Null when the cover lies
     * outside [clip].
     */
    fun cover(
        box: BoundingBox,
        clip: BoundingBox,
        media: BoundingBox?,
        face: BoundingBox?,
        moving: Boolean = false,
    ): ClippedCover? {
        val full = OverlayLayout.patchRect(box, clip) ?: return null
        val limit: BoundingBox
        val source: ClipSource
        when {
            media != null -> {
                limit = if (moving) withMargin(media, box) else media
                source = ClipSource.MEDIA
            }
            face != null && face.area > 0f -> {
                limit = faceLimit(face)
                source = ClipSource.FACE
            }
            else -> return ClippedCover(full, ClipSource.NONE)
        }
        val limited = OverlayLayout.intersect(full, limit) ?: return ClippedCover(full, ClipSource.NONE)
        val floor = face?.let { OverlayLayout.patchRect(it, full) }
        val rect = if (floor == null) limited else union(limited, floor)
        return if (rect == full) ClippedCover(full, ClipSource.NONE) else ClippedCover(rect, source)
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

    /**
     * While the content moves, a cover can trail or lead its photo. Its margin then hides the
     * difference, so the photo's limit keeps the same margin.
     */
    private fun withMargin(
        media: BoundingBox,
        box: BoundingBox,
    ): BoundingBox {
        val dx = maxOf(box.width * OverlayLayout.PATCH_MARGIN, OverlayLayout.MIN_PATCH_MARGIN)
        val dy = maxOf(box.height * OverlayLayout.PATCH_MARGIN, OverlayLayout.MIN_PATCH_MARGIN)
        return BoundingBox(media.left - dx, media.top - dy, media.right + dx, media.bottom + dy)
    }

    private fun union(
        a: BoundingBox,
        b: BoundingBox,
    ): BoundingBox = BoundingBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))

    /** "No limit" on a side, far beyond any screen. */
    private const val FAR = 1_000_000f
}
