package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox

/** Decision 0049: one Sponsored post on screen, at its own frame. Screen pixels. */
data class SponsoredFrame(
    /** The post's visible frame, inside the draw area. */
    val bounds: BoundingBox,
    /** The visible part of the list that holds the post, inside the draw area. The post moves inside it. */
    val list: BoundingBox,
    /** The view the cover follows while the list scrolls: the label's row, or the post's largest row on screen. */
    val view: UiNode,
    /** List rows on screen that the post spans. More than 1 where the app splits a post into rows. */
    val rows: Int = 1,
)

/** Decision 0049: why a Sponsored label on screen has no frame of its own. The shield then covers the window. */
enum class FrameMiss(
    /** The words in the debug log. */
    val label: String,
) {
    /** No scrolling ancestor holds the label. */
    NO_LIST("no list"),

    /** The post is narrower than [SponsoredFrames.MIN_WIDTH_SHARE] of the draw area. */
    NARROW("narrow"),

    /** The list does not cut the post, and it is shorter than [SponsoredFrames.MIN_HEIGHT_SHARE] of the draw area. */
    SHORT("short"),

    /** The label shows, but no part of its post does. */
    OFF_SCREEN("off screen"),

    /** More Sponsored posts than [SponsoredFrames.MAX_POSTS]. */
    TOO_MANY("too many"),

    /** The shield cannot follow the post's view while the list scrolls. */
    NO_VIEW("no view"),
}

/**
 * Decision 0049: finds the frame of each Sponsored label during the one tree walk of [RiskEvaluator].
 * A label's post is its ancestor that is a direct child of the nearest scrolling ancestor, the feed
 * list. Where an app splits a post into rows, the post also takes the rows after it, up to the next
 * row with the same view id. No class names. Not thread-safe.
 */
internal class SponsoredFrames(
    /** The front window inside the app area: frames are clipped to it. */
    private val area: BoundingBox,
    /** Views that sent scroll events. They count as lists when no ancestor says it scrolls. */
    private val scrollers: List<BoundingBox>,
) {
    val frames = ArrayList<SponsoredFrame>(2)

    /** Why a label has no frame; null while every label has one. */
    var miss: FrameMiss? = null
        private set

    private val rows = ArrayList<UiNode>(2)

    /** A label has no frame, so the window is covered: the walk need not look for more labels. */
    val done: Boolean get() = miss != null

    /** [label] matched a Sponsored label. [ancestors] are its ancestors, root first. */
    fun add(
        label: UiNode,
        ancestors: List<UiNode>,
    ) {
        if (done) return
        val at = listIndex(ancestors)
        if (at < 0) {
            miss = FrameMiss.NO_LIST
            return
        }
        val list = ancestors[at]
        val row = ancestors.getOrNull(at + 1) ?: label
        // Two labels in one post (a text and its parent's description) give one frame.
        if (rows.any { it === row }) return
        rows.add(row)
        val listBox = clip(list.boundsInScreen) ?: area
        var frame: BoundingBox? = null
        var view: UiNode? = null
        var viewArea = 0f
        var shown = 0
        for (r in group(list, row)) {
            val b = clip(r.boundsInScreen)?.let { clip(it, listBox) } ?: continue
            shown++
            frame = frame?.let { union(it, b) } ?: b
            // The label's row is the view to follow; while it is off screen, the post's largest row.
            if (r === row || (view !== row && b.area > viewArea)) {
                view = r
                viewArea = b.area
            }
        }
        if (frame == null || view == null) {
            // Nothing of the post shows. With its label off screen too, there is nothing to cover.
            if (clip(label.boundsInScreen) != null) miss = FrameMiss.OFF_SCREEN
            return
        }
        miss = check(frame, listBox)
        if (miss != null) return
        if (frames.size == MAX_POSTS) {
            miss = FrameMiss.TOO_MANY
            return
        }
        frames.add(SponsoredFrame(frame, listBox, view, shown))
    }

    /** The sanity checks on a post's frame; null when it passes. */
    private fun check(
        frame: BoundingBox,
        list: BoundingBox,
    ): FrameMiss? {
        if (frame.width < area.width * MIN_WIDTH_SHARE) return FrameMiss.NARROW
        // A post the list cuts at its leading or trailing edge is entering or leaving: any height.
        val vertical = list.height >= list.width
        val cut =
            if (vertical) {
                frame.top <= list.top + EDGE_PX || frame.bottom >= list.bottom - EDGE_PX
            } else {
                frame.left <= list.left + EDGE_PX || frame.right >= list.right - EDGE_PX
            }
        if (!cut && frame.height < area.height * MIN_HEIGHT_SHARE) return FrameMiss.SHORT
        return null
    }

    /** The nearest ancestor marked scrollable; else the nearest at a view that sent scroll events; else -1. */
    private fun listIndex(ancestors: List<UiNode>): Int {
        for (i in ancestors.indices.reversed()) if (ancestors[i].isScrollable) return i
        if (scrollers.isEmpty()) return -1
        for (i in ancestors.indices.reversed()) {
            val b = ancestors[i].boundsInScreen
            if (scrollers.any { it.iou(b) >= SAME_LIST_IOU }) return i
        }
        return -1
    }

    /**
     * [row] and, when it has a view id, the rows after it up to the next row with the same id: some
     * feeds split each post into a header row, a photo row and a buttons row.
     */
    private fun group(
        list: UiNode,
        row: UiNode,
    ): List<UiNode> {
        val id = row.viewIdResourceName ?: return listOf(row)
        val siblings = list.children
        val start = siblings.indexOfFirst { it === row }
        if (start < 0) return listOf(row)
        val out = ArrayList<UiNode>(4)
        out.add(row)
        for (j in start + 1 until siblings.size) {
            val next = siblings[j]
            if (next.viewIdResourceName == id) break
            out.add(next)
        }
        return out
    }

    private fun clip(box: BoundingBox): BoundingBox? = clip(box, area)

    companion object {
        /** A post is at least this share of the draw area's width. */
        const val MIN_WIDTH_SHARE = 0.4f

        /** A post the list does not cut is at least this share of the draw area's height. */
        const val MIN_HEIGHT_SHARE = 0.15f

        /** Sponsored posts on screen, at most. More cover the window. */
        const val MAX_POSTS = 4

        /** A view this alike a view that sent scroll events is that list. */
        const val SAME_LIST_IOU = 0.8f

        /** A post side this close to the list's edge is cut by it. */
        const val EDGE_PX = 2f

        fun clip(
            a: BoundingBox,
            b: BoundingBox,
        ): BoundingBox? {
            val l = maxOf(a.left, b.left)
            val t = maxOf(a.top, b.top)
            val r = minOf(a.right, b.right)
            val btm = minOf(a.bottom, b.bottom)
            return if (r <= l || btm <= t) null else BoundingBox(l, t, r, btm)
        }

        private fun union(
            a: BoundingBox,
            b: BoundingBox,
        ) = BoundingBox(minOf(a.left, b.left), minOf(a.top, b.top), maxOf(a.right, b.right), maxOf(a.bottom, b.bottom))
    }
}
