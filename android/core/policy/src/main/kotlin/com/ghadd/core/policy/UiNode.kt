package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox

/**
 * One element of another app's screen, as an accessibility service sees it.
 * `feature:shield` adapts `AccessibilityNodeInfo` to this; tests use plain objects.
 */
interface UiNode {
    val text: String?
    val contentDescription: String?

    /** For example `com.instagram.android:id/clips_viewer_view_pager`. */
    val viewIdResourceName: String?
    val className: String?
    val isClickable: Boolean
    val boundsInScreen: BoundingBox
    val children: List<UiNode>
}

/** Walks [root] depth-first, pre-order, visiting at most [maxNodes] nodes. Stops early when [visit] returns true. */
internal inline fun walk(
    root: UiNode,
    maxNodes: Int,
    visit: (UiNode) -> Boolean,
) {
    val stack = ArrayDeque<UiNode>()
    stack.addLast(root)
    var visited = 0
    while (stack.isNotEmpty() && visited < maxNodes) {
        val node = stack.removeLast()
        visited++
        if (visit(node)) return
        val children = node.children
        for (i in children.indices.reversed()) stack.addLast(children[i])
    }
}
