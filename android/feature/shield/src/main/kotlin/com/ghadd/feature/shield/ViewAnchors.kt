package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import kotlin.math.abs

/**
 * A view in the front window that a cover follows while the content moves (phone review item 16).
 * An opaque handle: only the platform reads it, off the main thread.
 */
internal interface ViewAnchor

/** A view found for a cover, with its visible bounds when it was found. Screen pixels. */
internal class AnchorHit(
    val anchor: ViewAnchor,
    val bounds: BoundingBox,
)

/**
 * One view a cover or the scroll probe follows, with its last visible bounds. Main thread only.
 *
 * Android reports a view's visible bounds: a view cut by its scroller shrinks on that side, and
 * that side does not move with the content. So the side that moved the most gives the move, and
 * the other side, if it moved less, is a cut: the cover is clipped there.
 */
internal class Anchored(
    val anchor: ViewAnchor,
    var bounds: BoundingBox,
) {
    /** The last move, in screen pixels. */
    var dx = 0f
        private set
    var dy = 0f
        private set
    private var cutLeft = false
    private var cutTop = false
    private var cutRight = false
    private var cutBottom = false

    /**
     * Takes the view's new visible bounds. False when the move is not believable: more than
     * [maxJump] pixels at once means the view was reused for other content (a recycled list item).
     */
    fun follow(
        new: BoundingBox,
        maxJump: Float,
    ): Boolean {
        val old = bounds
        dx = edgeMove(new.left - old.left, new.right - old.right)
        dy = edgeMove(new.top - old.top, new.bottom - old.bottom)
        if (abs(dx) > maxJump || abs(dy) > maxJump) return false
        cutLeft = cut(new.left - old.left, dx, cutLeft)
        cutRight = cut(new.right - old.right, dx, cutRight)
        cutTop = cut(new.top - old.top, dy, cutTop)
        cutBottom = cut(new.bottom - old.bottom, dy, cutBottom)
        bounds = new
        return true
    }

    /**
     * Takes new bounds without moving the cover: the scroll's distance came with the events, which
     * are more current than a view's bounds in some apps (Chrome updates them late).
     */
    fun resync(new: BoundingBox) {
        bounds = new
        dx = 0f
        dy = 0f
        cutLeft = false
        cutTop = false
        cutRight = false
        cutBottom = false
    }

    /** Moves the stored bounds by a move measured on other views of the same scroller. */
    fun shift(
        x: Float,
        y: Float,
    ) {
        bounds = OverlayLayout.shifted(bounds, x, y)
    }

    /** Where the cover is cut: the sides where the scroller cuts the view. Null when none is. */
    fun clip(): BoundingBox? {
        if (!(cutLeft || cutTop || cutRight || cutBottom)) return null
        val b = bounds
        return BoundingBox(
            if (cutLeft) b.left else -FAR,
            if (cutTop) b.top else -FAR,
            if (cutRight) b.right else FAR,
            if (cutBottom) b.bottom else FAR,
        )
    }

    private fun edgeMove(
        start: Float,
        end: Float,
    ): Float = if (abs(start) >= abs(end)) start else end

    /** A side that moved less than the content is cut; one that moved with it is not any more. */
    private fun cut(
        side: Float,
        move: Float,
        was: Boolean,
    ): Boolean =
        when {
            abs(side - move) > SAME_MOVE -> true
            move != 0f -> false
            else -> was
        }

    private companion object {
        /** Two sides that moved within this many pixels of each other moved together. */
        const val SAME_MOVE = 1f

        /** "No clip" on a side, far beyond any screen. */
        const val FAR = 1_000_000f
    }
}

/** Which views a cover may follow (items 16, 24). Pure rules. */
internal object AnchorRules {
    /** A view must hold at least this share of the person's box. */
    const val MIN_CONTAINED = 0.6f

    /** A view this share of the window or more does not move with the content: not an anchor. */
    const val MAX_WINDOW_SHARE = 0.9f

    /** True for class names of image and video views, `android.widget.Image` for web images too. */
    fun isMedia(className: String?): Boolean {
        if (className == null) return false
        return MEDIA.any { className.contains(it, ignoreCase = true) }
    }

    /**
     * True when the view at [node] can carry the cover of [box]: it holds most of the box and is
     * much smaller than the [window].
     */
    fun canHold(
        node: BoundingBox,
        box: BoundingBox,
        window: BoundingBox,
    ): Boolean =
        box.area > 0f &&
            node.area > 0f &&
            node.area < window.area * MAX_WINDOW_SHARE &&
            node.intersection(box) / box.area >= MIN_CONTAINED

    /**
     * Item 24: true when a view moves with the scrolled content. Any view inside a scrolling view
     * does, whatever its class: an image, a list row, a post. The scrolling view itself does not:
     * its content moves, its bounds stay. Photos and videos count anywhere (item 16).
     */
    fun movesWithContent(
        underScroller: Boolean,
        scroller: Boolean,
        className: String?,
    ): Boolean = !scroller && (underScroller || isMedia(className))

    /** The middle value of the first [n] values of [values]; sorts them in place. */
    fun median(
        values: FloatArray,
        n: Int,
    ): Float {
        require(n > 0) { "no values" }
        values.sort(0, n)
        return if (n % 2 == 1) values[n / 2] else (values[n / 2 - 1] + values[n / 2]) / 2f
    }

    private val MEDIA = arrayOf("Image", "Video", "SurfaceView", "TextureView", "Photo")
}

/** Reads one kind of tree node for [AnchorFinder], so the walk runs in JVM tests with fake nodes. */
internal interface AnchorTree<N> {
    fun childCount(node: N): Int

    fun child(
        node: N,
        index: Int,
    ): N?

    fun bounds(node: N): BoundingBox

    fun isVisible(node: N): Boolean

    fun isScrollable(node: N): Boolean

    fun className(node: N): String?

    /** The view's content description. Decision 0039, amended 2026-12-21: it can mark a photo or video. */
    fun description(node: N): CharSequence? = null
}

/** Item 24: why no view was found for a cover. Logged in debug mode and counted in [MotionStats]. */
internal enum class AnchorMiss {
    /** The window has no element tree to read (it is gone, or the app draws without one). */
    NO_TREE,

    /** The walk read [AnchorFinder.MAX_NODES] nodes and stopped before it was done. */
    BUDGET,

    /** No visible view smaller than most of the window holds the box: the app draws it without views. */
    NO_HOLDER,

    /** Only views that do not move with the content hold it: near the whole window, or the scrolling view itself. */
    FIXED_ONLY,
}

/** What [AnchorFinder] found for one box: a node, or why there is none, with the closest holder for the log. */
internal class AnchorFound<N>(
    val node: N?,
    val bounds: BoundingBox?,
    val miss: AnchorMiss?,
    /** For a miss: the smallest view that held the box but was refused, as "class 62%" of the window. */
    val detail: String = "",
    /**
     * 2026-12-21: the smallest photo or video view that [PersonClip.holds] the box, whether or not
     * [node] was found. [mediaBounds] has its cut sides moved far away ([PersonClip.uncut]);
     * [mediaViewport] is the list or window that cuts it.
     */
    val media: N? = null,
    val mediaBounds: BoundingBox? = null,
    val mediaViewport: BoundingBox? = null,
    /** Rule 1 (2026-12-21 tuning): the separate photo or video views the box lies on ([PersonClip.parts]). Empty: no split. */
    val parts: List<FoundPart<N>> = emptyList(),
)

/** One photo or video view a split cover is cut to: its bounds with cut sides open, and the list or window that cuts it. */
internal class FoundPart<N>(
    val node: N,
    val bounds: BoundingBox,
    val viewport: BoundingBox,
)

/** One lookup for the controller: the view a cover follows, or why there is none (item 24). */
internal class AnchorLookup(
    val hit: AnchorHit?,
    val miss: AnchorMiss? = if (hit == null) AnchorMiss.NO_HOLDER else null,
    val detail: String = "",
    /**
     * 2026-12-21: the photo or video view the person is in, to limit the cover. Null: none found.
     * Its bounds have their cut sides moved far away; [mediaViewport] is the list or window that cuts it.
     */
    val media: AnchorHit? = null,
    val mediaViewport: BoundingBox? = null,
    /** Rule 1: the views a split cover is cut to, with cut sides open, and the viewport of each. Empty: no split. */
    val parts: List<AnchorHit> = emptyList(),
    val partViewports: List<BoundingBox> = emptyList(),
) {
    companion object {
        val NO_TREE = AnchorLookup(null, AnchorMiss.NO_TREE)
    }
}

/**
 * Finds, for each person's box, the smallest visible view that holds the box and moves with the
 * content (items 16, 24): any view inside a scrolling view, whatever its class, or a photo or video.
 * [scrollers] are the bounds of views that sent scroll events; a view at one of them counts as
 * scrolling even when the app does not mark it so. Walks at most [maxNodes] nodes and skips every
 * subtree away from the boxes, so a feed costs a few dozen nodes. Off the main thread.
 *
 * The same walk finds the smallest photo or video view that holds each box and its face from
 * [faces] (decision 0039, amended 2026-12-21), and the separate ones a box lies on ([PersonClip.parts]).
 * It reads no extra nodes.
 */
internal object AnchorFinder {
    const val MAX_NODES = 400
    const val MAX_DEPTH = 64

    /** Photo or video views kept per box as split candidates. */
    const val MAX_PART_CANDIDATES = 8

    fun <N : Any> find(
        root: N,
        tree: AnchorTree<N>,
        boxes: List<BoundingBox>,
        window: BoundingBox,
        scrollers: List<BoundingBox> = emptyList(),
        maxNodes: Int = MAX_NODES,
        faces: List<BoundingBox?> = emptyList(),
    ): List<AnchorFound<N>> {
        val best = arrayOfNulls<Any>(boxes.size)
        val media = arrayOfNulls<Any>(boxes.size)
        val mediaBounds = arrayOfNulls<BoundingBox>(boxes.size)
        val mediaUncut = arrayOfNulls<BoundingBox>(boxes.size)
        val mediaViewport = arrayOfNulls<BoundingBox>(boxes.size)
        val bestBounds = arrayOfNulls<BoundingBox>(boxes.size)
        val refused = arrayOfNulls<String>(boxes.size)
        val refusedArea = FloatArray(boxes.size) { Float.MAX_VALUE }
        val candidates = Array(boxes.size) { ArrayList<FoundPart<N>>(0) }
        var visited = 0
        val stack = ArrayDeque<Entry<N>>()
        stack.addLast(Entry(root, 0, underScroller = false, viewport = window))
        while (stack.isNotEmpty() && visited < maxNodes) {
            val (node, depth, underScroller, viewport) = stack.removeLast()
            visited++
            val bounds = tree.bounds(node)
            if (boxes.none { it.intersection(bounds) > 0f } || !tree.isVisible(node)) continue
            val className = tree.className(node)
            val scroller = tree.isScrollable(node) || scrollers.any { FrameMotion.sameRegion(it, bounds) && sameSize(it, bounds) }
            val moves = AnchorRules.movesWithContent(underScroller, scroller, className)
            val isMedia = PersonClip.isMediaView(className, tree.description(node))
            val uncut = if (isMedia) PersonClip.uncut(bounds, viewport) else null
            for (i in boxes.indices) {
                if (uncut != null && candidates[i].size < MAX_PART_CANDIDATES && partCandidate(uncut, boxes[i], faces.getOrNull(i))) {
                    candidates[i].add(FoundPart(node, uncut, viewport))
                }
                if (uncut != null && PersonClip.holds(uncut, boxes[i], faces.getOrNull(i))) {
                    val m = mediaBounds[i]
                    if (m == null || bounds.area < m.area) {
                        media[i] = node
                        mediaBounds[i] = bounds
                        mediaUncut[i] = uncut
                        mediaViewport[i] = viewport
                    }
                }
                if (!holds(bounds, boxes[i])) continue
                val current = bestBounds[i]
                if (moves && AnchorRules.canHold(bounds, boxes[i], window)) {
                    if (current == null || bounds.area < current.area) {
                        best[i] = node
                        bestBounds[i] = bounds
                    }
                } else if (bounds.area < refusedArea[i] && bounds.area < window.area * AnchorRules.MAX_WINDOW_SHARE) {
                    refusedArea[i] = bounds.area
                    val share = if (window.area > 0f) (bounds.area * 100f / window.area).toInt() else 0
                    refused[i] = "${className ?: "?"} $share%${if (scroller) " scrolls" else ""}"
                }
            }
            if (depth >= MAX_DEPTH) continue
            for (i in tree.childCount(node) - 1 downTo 0) {
                val child = tree.child(node, i) ?: continue
                val inner = if (scroller) OverlayLayout.intersect(bounds, viewport) ?: viewport else viewport
                stack.addLast(Entry(child, depth + 1, underScroller || scroller, inner))
            }
        }
        val cut = stack.isNotEmpty()
        @Suppress("UNCHECKED_CAST")
        return boxes.indices.map { i ->
            val node = best[i] as N?
            val m = media[i] as N?
            val mb = mediaUncut[i]
            val mv = mediaViewport[i]
            val views = candidates[i].map { it.bounds }
            val parts = PersonClip.parts(boxes[i], views, faces.getOrNull(i)).map { p -> candidates[i][views.indexOfFirst { it === p }] }
            when {
                node != null -> AnchorFound(node, bestBounds[i], null, media = m, mediaBounds = mb, mediaViewport = mv, parts = parts)
                cut -> AnchorFound(null, null, AnchorMiss.BUDGET, refused[i].orEmpty(), m, mb, mv, parts)
                refused[i] != null -> AnchorFound(null, null, AnchorMiss.FIXED_ONLY, refused[i]!!, m, mb, mv, parts)
                else -> AnchorFound(null, null, AnchorMiss.NO_HOLDER, media = m, mediaBounds = mb, mediaViewport = mv, parts = parts)
            }
        }
    }

    /** Rule 1: a media view that may be a part of [box]'s split: it holds some of the box, or the face. */
    private fun partCandidate(
        uncut: BoundingBox,
        box: BoundingBox,
        face: BoundingBox?,
    ): Boolean =
        box.area > 0f &&
            (
                uncut.intersection(box) >= box.area * PersonClip.PART_MIN_BOX ||
                    (face != null && face.area > 0f && uncut.intersection(face) / face.area >= PersonClip.MEDIA_MIN_FACE)
            )

    /** The view holds at least [AnchorRules.MIN_CONTAINED] of the box, whatever its size. */
    private fun holds(
        node: BoundingBox,
        box: BoundingBox,
    ): Boolean = box.area > 0f && node.area > 0f && node.intersection(box) / box.area >= AnchorRules.MIN_CONTAINED

    /** A scroll event's bounds name this view when the sizes match too, not just the place. */
    private fun sameSize(
        a: BoundingBox,
        b: BoundingBox,
    ): Boolean = minOf(a.area, b.area) / maxOf(a.area, b.area) >= SAME_SIZE

    private const val SAME_SIZE = 0.9f

    private data class Entry<N>(
        val node: N,
        val depth: Int,
        val underScroller: Boolean,
        /** The nearest scrolling view above the node, inside the window: where Android cuts its visible bounds. */
        val viewport: BoundingBox,
    )
}

/**
 * The bands of new content that entered a scrolled view since the last check (item 16), one per
 * edge. Content moving up enters at the bottom. A check clears what its capture saw: the bands
 * taken when the capture started. Main thread only.
 */
internal class EnteringBands {
    /** The scrolled view, or null when nothing scrolled since the last check. */
    var region: BoundingBox? = null
        private set
    private var top = 0f
    private var bottom = 0f
    private var left = 0f
    private var right = 0f
    private val atCapture = FloatArray(4)

    val isEmpty: Boolean get() = top <= 0f && bottom <= 0f && left <= 0f && right <= 0f

    /** The content in [scroller] moved by [dx], [dy] pixels. */
    fun add(
        scroller: BoundingBox,
        dx: Float,
        dy: Float,
    ) {
        if (!sameView(scroller)) clear()
        region = scroller
        bottom = grow(bottom, -dy, scroller.height)
        top = grow(top, dy, scroller.height)
        right = grow(right, -dx, scroller.width)
        left = grow(left, dx, scroller.width)
    }

    /** Unknown distance: a fixed band of [share] of the view at both ends of its long side. */
    fun addFixed(
        scroller: BoundingBox,
        share: Float,
    ) {
        if (!sameView(scroller)) clear()
        region = scroller
        if (scroller.height >= scroller.width) {
            top = maxOf(top, scroller.height * share)
            bottom = maxOf(bottom, scroller.height * share)
        } else {
            left = maxOf(left, scroller.width * share)
            right = maxOf(right, scroller.width * share)
        }
    }

    /** A capture starts: what has entered so far is in its frame. */
    fun onCaptureStarted() {
        atCapture[0] = top
        atCapture[1] = bottom
        atCapture[2] = left
        atCapture[3] = right
    }

    /** The check of that capture is done: only content that entered after its start stays veiled. */
    fun onChecked() {
        top = (top - atCapture[0]).coerceAtLeast(0f)
        bottom = (bottom - atCapture[1]).coerceAtLeast(0f)
        left = (left - atCapture[2]).coerceAtLeast(0f)
        right = (right - atCapture[3]).coerceAtLeast(0f)
        atCapture.fill(0f)
        if (isEmpty) region = null
    }

    fun clear() {
        top = 0f
        bottom = 0f
        left = 0f
        right = 0f
        atCapture.fill(0f)
        region = null
    }

    /** The veiled bands, in screen pixels. */
    fun rects(): List<BoundingBox> {
        val r = region ?: return emptyList()
        if (isEmpty) return emptyList()
        val out = ArrayList<BoundingBox>(2)
        if (top > 0f) out.add(BoundingBox(r.left, r.top, r.right, r.top + top))
        if (bottom > 0f) out.add(BoundingBox(r.left, r.bottom - bottom, r.right, r.bottom))
        if (left > 0f) out.add(BoundingBox(r.left, r.top, r.left + left, r.bottom))
        if (right > 0f) out.add(BoundingBox(r.right - right, r.top, r.right, r.bottom))
        return out
    }

    /** Another scrolled view, even one inside this one (a carousel in a feed), starts new bands. */
    private fun sameView(scroller: BoundingBox): Boolean = region?.let { it.iou(scroller) >= SAME_VIEW_IOU } == true

    /** New content enters on one side; on the other, content that entered there leaves again. */
    private fun grow(
        band: Float,
        entering: Float,
        extent: Float,
    ): Float = (band + entering).coerceIn(0f, extent)

    private companion object {
        /** Bounds that overlap this much belong to the same scrolled view. */
        const val SAME_VIEW_IOU = 0.5f
    }
}
