package com.ghadd.feature.shield

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.ghadd.core.model.BoundingBox
import com.ghadd.core.policy.UiNode

/** One copied element. Plain data: safe to keep and to read on any thread. */
internal class SnapshotNode(
    override val text: String?,
    override val contentDescription: String?,
    override val viewIdResourceName: String?,
    override val className: String?,
    override val isClickable: Boolean,
    override val boundsInScreen: BoundingBox,
    override val children: List<UiNode>,
    override val isScrollable: Boolean = false,
    /**
     * Decision 0049: the platform's node it was copied from, so a cover can follow the view
     * ([ShieldPlatform.anchorOf]). Null where nodes are recycled (Android 11 and 12).
     */
    val handle: Any? = null,
    override val isVisibleToUser: Boolean = true,
) : UiNode

/** Reads one kind of tree node. Lets the copy logic run in JVM tests with fake nodes. */
internal interface NodeReader<N> {
    fun childCount(node: N): Int

    fun child(
        node: N,
        index: Int,
    ): N?

    fun copy(
        node: N,
        children: List<UiNode>,
    ): SnapshotNode

    /** Gives a node obtained by [child] back to the system. */
    fun release(node: N)
}

/**
 * Copies an element tree into [SnapshotNode]s, depth-first, visiting at most [maxNodes] nodes and
 * [maxDepth] levels. Every child node it obtains is released; the caller owns the root.
 */
internal object UiSnapshot {
    const val MAX_NODES = 1_500
    const val MAX_DEPTH = 40

    fun <N> capture(
        root: N,
        reader: NodeReader<N>,
        maxNodes: Int = MAX_NODES,
        maxDepth: Int = MAX_DEPTH,
    ): SnapshotNode {
        require(maxNodes >= 1 && maxDepth >= 0) { "bad limits" }
        val budget = intArrayOf(maxNodes)
        return copy(root, reader, 0, maxDepth, budget)
    }

    private fun <N> copy(
        node: N,
        reader: NodeReader<N>,
        depth: Int,
        maxDepth: Int,
        budget: IntArray,
    ): SnapshotNode {
        budget[0]--
        if (depth >= maxDepth) return reader.copy(node, emptyList())
        val count = reader.childCount(node)
        val children = ArrayList<UiNode>(minOf(count, budget[0].coerceAtLeast(0)))
        for (i in 0 until count) {
            if (budget[0] <= 0) break
            val child = reader.child(node, i) ?: continue
            try {
                children.add(copy(child, reader, depth + 1, maxDepth, budget))
            } finally {
                reader.release(child)
            }
        }
        return reader.copy(node, children)
    }
}

/** Reads `AccessibilityNodeInfo`. Releases nodes on Android 11 and 12, where recycling still matters. */
internal object AccessibilityNodeReader : NodeReader<AccessibilityNodeInfo> {
    private val rect = Rect()

    override fun childCount(node: AccessibilityNodeInfo): Int = node.childCount

    override fun child(
        node: AccessibilityNodeInfo,
        index: Int,
    ): AccessibilityNodeInfo? = node.getChild(index)

    override fun copy(
        node: AccessibilityNodeInfo,
        children: List<UiNode>,
    ): SnapshotNode {
        synchronized(rect) {
            node.getBoundsInScreen(rect)
            return SnapshotNode(
                text = node.text?.toString(),
                contentDescription = node.contentDescription?.toString(),
                viewIdResourceName = node.viewIdResourceName,
                className = node.className?.toString(),
                isClickable = node.isClickable,
                boundsInScreen = boxOf(rect),
                children = children,
                isScrollable = node.isScrollable,
                // Android 13+ no longer recycles nodes, so one stays valid after the copy.
                handle = node.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU },
                isVisibleToUser = node.isVisibleToUser,
            )
        }
    }

    override fun release(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            @Suppress("DEPRECATION")
            node.recycle()
        }
    }

    /** Off-screen nodes can report inverted bounds; those become empty boxes. */
    fun boxOf(rect: Rect): BoundingBox {
        val left = rect.left.toFloat()
        val top = rect.top.toFloat()
        return BoundingBox(left, top, maxOf(left, rect.right.toFloat()), maxOf(top, rect.bottom.toFloat()))
    }
}
