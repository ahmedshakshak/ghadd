package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import kotlin.math.roundToInt

/** Decision 0049: one Sponsored post on screen, at its own frame. Screen pixels. */
data class SponsoredFrame(
    /** The post's visible frame, inside the draw area. */
    val bounds: BoundingBox,
    /** The visible part of the list that holds the post, inside the draw area. The post moves inside it. */
    val list: BoundingBox,
    /** The view the cover follows while the list scrolls: the post's largest row on screen, the last to leave. */
    val view: UiNode,
    /** The post's Sponsored label. */
    val label: SponsoredLabel,
    /** List rows on screen that the post spans. More than 1 where the app splits a post into rows. */
    val rows: Int = 1,
)

/**
 * Decision 0049: one Sponsored label on screen. The shield tells posts apart by the label's view
 * and the sponsor's name, so a list row reused for another ad counts as a new post.
 */
class SponsoredLabel(
    /** The label's node. */
    val node: UiNode,
    /** The label text that matched the rules. */
    val match: String,
    /** The sponsor's name: the first text in the post's header that is no label. Null when none. */
    val sponsor: String?,
    /** For the debug log: the nodes from the list down to the label. With no list, the label's last ancestors. */
    val path: List<UiNode>,
    /** Each node's index among its parent's children, for [path]. -1 when unknown. */
    private val indexes: IntArray,
    /** The feed list, or null when none holds the label. */
    val list: UiNode?,
) {
    /**
     * One line for the debug log: [path], then the list's rows. Index, view id, class, bounds and
     * flags per node. No text but [match].
     */
    fun describe(): String =
        buildString {
            append('"').append(match).append("\": ")
            for ((i, n) in path.withIndex()) {
                if (i > 0) append(" > ")
                append(indexes[i]).append(' ').append(shortId(n.viewIdResourceName)).append(' ')
                append(n.className?.substringAfterLast('.') ?: "-").append(' ').append(boxText(n.boundsInScreen))
                if (n.isScrollable) append(" scroll")
                if (!n.isVisibleToUser) append(" unseen")
            }
            val rows = list?.children ?: return@buildString
            append(" | rows ").append(rows.size).append(':')
            for ((i, r) in rows.take(MAX_ROWS_LOGGED).withIndex()) {
                append(if (i > 0) "; " else " ")
                append(shortId(r.viewIdResourceName)).append(' ').append(boxText(r.boundsInScreen))
            }
        }

    private companion object {
        /** List rows named in the debug log, at most. */
        const val MAX_ROWS_LOGGED = 12

        /** `com.app:id/name` as `name`; `android:id/list` as `android:list`. */
        fun shortId(id: String?): String {
            if (id == null) return "-"
            val name = id.substringAfter(":id/")
            return if (id.startsWith("android:")) "android:$name" else name
        }

        fun boxText(b: BoundingBox) = "(${b.left.roundToInt()},${b.top.roundToInt()} ${b.width.roundToInt()}x${b.height.roundToInt()})"
    }
}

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
 * A label's row is its ancestor that is a direct child of the nearest scrolling ancestor, the feed
 * list. Feeds such as Instagram's split one post into rows: a header, the media, the buttons. The
 * label's outermost ancestor with a view id inside its row marks where a post starts. The post takes
 * the rows after its row, up to the next row that holds that id. No class names. Not thread-safe.
 */
internal class SponsoredFrames(
    /** The front window inside the app area: frames are clipped to it. */
    private val area: BoundingBox,
    /** Views that sent scroll events. They count as lists when no ancestor says it scrolls. */
    private val scrollers: List<BoundingBox>,
    /** True for a Sponsored label of this app: such a text is no sponsor's name. */
    private val isLabel: (String) -> Boolean,
) {
    val frames = ArrayList<SponsoredFrame>(2)

    /** Every Sponsored label on screen, framed or not. One per post where a list holds them. */
    val labels = ArrayList<SponsoredLabel>(2)

    /** Why a label has no frame; null while every label has one. */
    var miss: FrameMiss? = null
        private set

    /** The label [miss] is about, for the debug log. */
    var missLabel: SponsoredLabel? = null
        private set

    /** List rows already in a post. A second label in them belongs to that post. */
    private val grouped = ArrayList<UiNode>(8)

    /**
     * [label] matched [match]. [ancestors] are its ancestors, root first. True when the label counts:
     * it shows, or a part of its post does. A label that scrolled off with all of its post raises no risk.
     */
    fun add(
        label: UiNode,
        match: String,
        ancestors: List<UiNode>,
    ): Boolean {
        val at = listIndex(ancestors)
        if (at < 0) {
            if (!shows(label, area)) return false
            fail(FrameMiss.NO_LIST, record(label, match, ancestors, at, ancestors.lastOrNull() ?: label))
            return true
        }
        val list = ancestors[at]
        val row = ancestors.getOrNull(at + 1) ?: label
        // Two labels in one post (a text and its parent's description, or one on the photo) give one frame.
        if (grouped.any { it === row }) return false
        val listBox = clip(list.boundsInScreen) ?: area
        val marker = marker(ancestors, at)
        val group = group(list, row, marker?.viewIdResourceName)
        grouped.addAll(group)
        var frame: BoundingBox? = null
        var view: UiNode? = null
        var viewArea = 0f
        var shown = 0
        for (r in group) {
            val b = clip(r.boundsInScreen)?.let { clip(it, listBox) } ?: continue
            shown++
            frame = frame?.let { union(it, b) } ?: b
            // The largest row on screen is the last of the post to leave the list.
            if (view == null || b.area > viewArea) {
                view = r
                viewArea = b.area
            }
        }
        if (frame == null || view == null) {
            // Nothing of the post shows. With its label off screen too, there is nothing to cover.
            if (!shows(label, listBox)) return false
            fail(FrameMiss.OFF_SCREEN, record(label, match, ancestors, at, marker ?: row))
            return true
        }
        val sponsored = record(label, match, ancestors, at, marker ?: row)
        if (miss != null) return true
        val why = check(frame, listBox) ?: FrameMiss.TOO_MANY.takeIf { frames.size == MAX_POSTS }
        if (why != null) fail(why, sponsored) else frames.add(SponsoredFrame(frame, listBox, view, sponsored, shown))
        return true
    }

    /** The first reason wins: the window is covered for it. */
    private fun fail(
        why: FrameMiss,
        label: SponsoredLabel,
    ) {
        if (miss != null) return
        miss = why
        missLabel = label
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

    /** The label's outermost ancestor inside its row, the row included, that has a view id. Null when none. */
    private fun marker(
        ancestors: List<UiNode>,
        at: Int,
    ): UiNode? {
        for (i in at + 1 until ancestors.size) if (ancestors[i].viewIdResourceName != null) return ancestors[i]
        return null
    }

    /**
     * [row] and, with a [marker] id, the rows after it up to the next row that holds a view with that
     * id: the next post's header. At most [MAX_ROWS] rows.
     */
    private fun group(
        list: UiNode,
        row: UiNode,
        marker: String?,
    ): List<UiNode> {
        if (marker == null) return listOf(row)
        val siblings = list.children
        val start = siblings.indexOfFirst { it === row }
        if (start < 0) return listOf(row)
        val out = ArrayList<UiNode>(MAX_ROWS)
        out.add(row)
        for (j in start + 1 until minOf(siblings.size, start + MAX_ROWS)) {
            val next = siblings[j]
            if (firstNode(next, MAX_ROW_NODES) { it.viewIdResourceName == marker } != null) break
            out.add(next)
        }
        return out
    }

    /** Keeps the label: the path for the debug log, and the sponsor's name from [header]. */
    private fun record(
        label: UiNode,
        match: String,
        ancestors: List<UiNode>,
        at: Int,
        header: UiNode,
    ): SponsoredLabel {
        val from = if (at >= 0) at else maxOf(0, ancestors.size - MAX_PATH)
        val path = ArrayList<UiNode>(ancestors.size - from + 1)
        for (i in from until ancestors.size) path.add(ancestors[i])
        path.add(label)
        val indexes =
            IntArray(path.size) { i ->
                val parent = if (i > 0) path[i - 1] else ancestors.getOrNull(from - 1)
                parent?.children?.indexOfFirst { it === path[i] } ?: -1
            }
        val sponsored = SponsoredLabel(label, match, sponsor(header), path, indexes, ancestors.getOrNull(at))
        labels.add(sponsored)
        return sponsored
    }

    /** The first text in [header] that is no label, else the first such description: the sponsor's name. */
    private fun sponsor(header: UiNode): String? {
        var name: String? = null
        firstNode(header, MAX_ROW_NODES) { n ->
            name = n.text?.let(::nameOf)
            name != null
        }
        if (name != null) return name
        firstNode(header, MAX_ROW_NODES) { n ->
            name = n.contentDescription?.let(::nameOf)
            name != null
        }
        return name
    }

    private fun nameOf(text: String): String? = text.trim().takeIf { it.isNotEmpty() && !isLabel(it) }?.take(MAX_NAME_CHARS)

    /** Android says the user sees [node], and it lies inside [box] and the draw area. */
    private fun shows(
        node: UiNode,
        box: BoundingBox,
    ): Boolean = node.isVisibleToUser && clip(node.boundsInScreen)?.let { clip(it, box) } != null

    private fun clip(box: BoundingBox): BoundingBox? = clip(box, area)

    companion object {
        /** A post is at least this share of the draw area's width. */
        const val MIN_WIDTH_SHARE = 0.4f

        /** A post the list does not cut is at least this share of the draw area's height. */
        const val MIN_HEIGHT_SHARE = 0.15f

        /** Sponsored posts on screen, at most. More cover the window. */
        const val MAX_POSTS = 4

        /** List rows in one post, at most. Instagram uses 3 or 4. */
        const val MAX_ROWS = 6

        /** Nodes read in one row to find a post's start or its sponsor, at most. */
        const val MAX_ROW_NODES = 200

        /** Ancestors kept for the debug log when no list holds the label. */
        const val MAX_PATH = 12

        /** A sponsor's name is cut to this many characters. */
        const val MAX_NAME_CHARS = 64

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
