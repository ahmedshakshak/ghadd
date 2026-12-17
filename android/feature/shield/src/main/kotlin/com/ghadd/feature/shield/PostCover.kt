package com.ghadd.feature.shield

import com.ghadd.core.model.BoundingBox
import kotlin.math.abs

/** What one read of a Sponsored post's view did to its cover (decision 0049). */
internal enum class PostMove {
    /** The cover moved with the view, or stayed. */
    FOLLOWED,

    /** The view is gone, or was reused for other content: the cover cannot follow it any more. */
    LOST,

    /** The post left the list: no part of it shows, or the view it followed left at the list's edge. */
    GONE,
}

/**
 * Decision 0049: tells Sponsored posts apart: the label's view and the sponsor's name. A list row
 * reused for another ad keeps its views but shows another sponsor, so it gets another key.
 */
internal data class PostKey(
    val label: ViewAnchor?,
    val sponsor: String?,
) {
    /** For the debug log: hashes only, no text. */
    override fun toString(): String = "${hex(label)}/${hex(sponsor)}"

    private fun hex(part: Any?): String = part?.let { "%08x".format(it.hashCode()) } ?: "-"
}

/**
 * Decision 0049: the cover of one Sponsored post, at the post's own frame ([box]). It follows the
 * post's view while the list scrolls (the anchors of decision 0039). A side of the frame that the
 * list cut at the tree read stays at the list's edge, so the part of the post that enters is
 * covered too. The next tree read sets the frame again. Main thread only.
 */
internal class PostCover(
    view: Anchored,
    frame: BoundingBox,
    list: BoundingBox,
    /** Null: the post cannot be told apart from others. Each structural change then covers it again. */
    val key: PostKey? = null,
    coveredAfter: Long = 0L,
    covered: Boolean,
) {
    /** Covered first, until the check of a capture that started after it went up. */
    var covered: Boolean = covered
        private set

    /** Captures started before the cover last went up. */
    var coveredAfter: Long = coveredAfter
        private set

    var view: Anchored = view
        private set

    /** The frame, in screen pixels, inside [list]. */
    var box: BoundingBox = frame
        private set

    /** The visible part of the list that holds the post. */
    var list: BoundingBox = list
        private set

    /** The view was lost. The cover stays where it is until the next tree read finds the post again. */
    var lost = false
        private set

    private var openLeft = false
    private var openTop = false
    private var openRight = false
    private var openBottom = false

    init {
        markOpen()
    }

    /** Covers the post first again. [capturesStarted]: the captures started so far. */
    fun cover(capturesStarted: Long) {
        covered = true
        coveredAfter = capturesStarted
    }

    fun reveal() {
        covered = false
    }

    /** A tree read found the post again, at [frame], with [view] to follow. */
    fun resync(
        view: Anchored,
        frame: BoundingBox,
        list: BoundingBox,
    ) {
        this.view = view
        box = frame
        this.list = list
        lost = false
        markOpen()
    }

    /**
     * The view's visible [bounds] now, or null when it is gone. A move of more than [maxJump] is a
     * reused view. A view gone from the list's edge left the list, and its post with it. A move the
     * list does not explain is the view changing size: the cover then covers both places until the
     * next tree read.
     */
    fun follow(
        bounds: BoundingBox?,
        maxJump: Float,
    ): PostMove {
        if (lost) return PostMove.LOST
        val old = view.bounds
        if (bounds == null || bounds.area <= 0f || !view.follow(bounds, maxJump)) {
            if (atListEdge(old)) return PostMove.GONE
            lost = true
            return PostMove.LOST
        }
        val dx = view.dx
        val dy = view.dy
        var l = box.left + dx
        var t = box.top + dy
        var r = box.right + dx
        var b = box.bottom + dy
        if (!rigid(old.left, old.right, bounds.left, bounds.right, list.left, list.right)) {
            l = minOf(l, box.left)
            r = maxOf(r, box.right)
        }
        if (!rigid(old.top, old.bottom, bounds.top, bounds.bottom, list.top, list.bottom)) {
            t = minOf(t, box.top)
            b = maxOf(b, box.bottom)
        }
        if (openLeft) l = list.left
        if (openTop) t = list.top
        if (openRight) r = list.right
        if (openBottom) b = list.bottom
        l = maxOf(l, list.left)
        t = maxOf(t, list.top)
        r = minOf(r, list.right)
        b = minOf(b, list.bottom)
        if (r <= l || b <= t) return PostMove.GONE
        box = BoundingBox(l, t, r, b)
        return PostMove.FOLLOWED
    }

    /** [b] touches the list's leading or trailing edge, where views leave it. */
    private fun atListEdge(b: BoundingBox): Boolean =
        if (list.height >= list.width) {
            b.top <= list.top + EDGE_PX || b.bottom >= list.bottom - EDGE_PX
        } else {
            b.left <= list.left + EDGE_PX || b.right >= list.right - EDGE_PX
        }

    /** A side at the list's edge is cut by the list: the post goes on beyond it. */
    private fun markOpen() {
        openLeft = box.left <= list.left + EDGE_PX
        openTop = box.top <= list.top + EDGE_PX
        openRight = box.right >= list.right - EDGE_PX
        openBottom = box.bottom >= list.bottom - EDGE_PX
    }

    /** Both edges moved alike, or the edge that moved less was or is at the list's edge, cut by it. */
    private fun rigid(
        oldStart: Float,
        oldEnd: Float,
        newStart: Float,
        newEnd: Float,
        listStart: Float,
        listEnd: Float,
    ): Boolean {
        val start = newStart - oldStart
        val end = newEnd - oldEnd
        if (abs(start - end) <= SAME_MOVE) return true
        return if (abs(start) < abs(end)) {
            minOf(oldStart, newStart) <= listStart + EDGE_PX
        } else {
            maxOf(oldEnd, newEnd) >= listEnd - EDGE_PX
        }
    }

    private companion object {
        /** A side this close to the list's edge is cut by it. */
        const val EDGE_PX = 2f

        /** Two edges that moved within this many pixels of each other moved together. */
        const val SAME_MOVE = 1f
    }
}
