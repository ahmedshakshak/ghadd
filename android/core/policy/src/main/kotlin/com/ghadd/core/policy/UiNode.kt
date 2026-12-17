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

    /** The view scrolls its content, such as a feed list (decision 0049). */
    val isScrollable: Boolean get() = false

    /** Android says the user can see the view. A list row scrolled off keeps its nodes, unseen (decision 0049). */
    val isVisibleToUser: Boolean get() = true
}

/** Decision 0049: the first node of [root]'s subtree, [root] included, that [match]es; null after [maxNodes] nodes. Pre-order. */
internal inline fun firstNode(
    root: UiNode,
    maxNodes: Int,
    match: (UiNode) -> Boolean,
): UiNode? {
    val stack = ArrayDeque<UiNode>()
    stack.addLast(root)
    var visited = 0
    while (stack.isNotEmpty() && visited < maxNodes) {
        val node = stack.removeLast()
        visited++
        if (match(node)) return node
        val children = node.children
        for (i in children.indices.reversed()) stack.addLast(children[i])
    }
    return null
}

/**
 * Walks [root] depth-first, pre-order, visiting at most [maxNodes] nodes. Stops early when [visit]
 * returns true. [visit] also gets the node's ancestors: the root first, the parent last. The list
 * is reused: copy it to keep it.
 */
internal inline fun walkWithAncestors(
    root: UiNode,
    maxNodes: Int,
    visit: (node: UiNode, ancestors: List<UiNode>) -> Boolean,
) {
    val stack = ArrayDeque<UiNode>()
    val depths = ArrayDeque<Int>()
    val path = ArrayList<UiNode>()
    stack.addLast(root)
    depths.addLast(0)
    var visited = 0
    while (stack.isNotEmpty() && visited < maxNodes) {
        val node = stack.removeLast()
        val depth = depths.removeLast()
        visited++
        // Pre-order: the nodes on the path deeper than this one belong to subtrees already done.
        while (path.size > depth) path.removeAt(path.size - 1)
        if (visit(node, path)) return
        path.add(node)
        val children = node.children
        for (i in children.indices.reversed()) {
            stack.addLast(children[i])
            depths.addLast(depth + 1)
        }
    }
}
