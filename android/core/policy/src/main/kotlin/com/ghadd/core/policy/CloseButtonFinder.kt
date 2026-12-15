package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox
import kotlin.math.hypot
import kotlin.math.min

/** A close or skip control on a covered ad. The cover cuts a hole over [bounds]. */
data class CloseButton(
    val bounds: BoundingBox,
    val matchedBy: Match,
    /** Lower is better: distance to the nearest corner plus area, both relative to the screen. */
    val score: Float,
) {
    enum class Match { LABEL, VIEW_ID }
}

/**
 * Finds close and skip controls on a covered ad (decision 0014).
 * It only reports bounds. The app never taps them: Play bans autonomous accessibility actions.
 */
class CloseButtonFinder(
    private val rules: AdRules,
) {
    /** Candidates, best first. Empty when none is found. */
    fun find(
        root: UiNode,
        screenWidth: Int,
        screenHeight: Int,
    ): List<CloseButton> {
        require(screenWidth > 0 && screenHeight > 0) { "screen size must be positive" }
        val screen = BoundingBox(0f, 0f, screenWidth.toFloat(), screenHeight.toFloat())
        val found = ArrayList<CloseButton>()
        val nodes = ArrayDeque<UiNode>()
        val clickableAncestors = ArrayDeque<UiNode?>()
        nodes.addLast(root)
        clickableAncestors.addLast(null)
        var visited = 0
        while (nodes.isNotEmpty() && visited < MAX_NODES) {
            val node = nodes.removeLast()
            val ancestor = clickableAncestors.removeLast()
            visited++
            val target = if (node.isClickable) node else ancestor
            val match = matchOf(node)
            if (match != null && target != null) {
                candidate(target.boundsInScreen, match, screen)?.let { add(found, it) }
            }
            val children = node.children
            for (i in children.indices.reversed()) {
                nodes.addLast(children[i])
                clickableAncestors.addLast(target)
            }
        }
        found.sortBy { it.score }
        return found
    }

    fun best(
        root: UiNode,
        screenWidth: Int,
        screenHeight: Int,
    ): CloseButton? = find(root, screenWidth, screenHeight).firstOrNull()

    private fun matchOf(node: UiNode): CloseButton.Match? {
        val text = node.text
        if (text != null && rules.isCloseLabel(text)) return CloseButton.Match.LABEL
        val description = node.contentDescription
        if (description != null && rules.isCloseLabel(description)) return CloseButton.Match.LABEL
        val viewId = node.viewIdResourceName
        if (viewId != null && rules.isCloseViewId(viewId)) return CloseButton.Match.VIEW_ID
        return null
    }

    private fun candidate(
        bounds: BoundingBox,
        match: CloseButton.Match,
        screen: BoundingBox,
    ): CloseButton? {
        if (bounds.area <= 0f || bounds.intersection(screen) <= 0f) return null
        val areaFraction = bounds.area / screen.area
        if (areaFraction > MAX_AREA_FRACTION) return null
        val cx = (bounds.left + bounds.right) / 2f
        val cy = (bounds.top + bounds.bottom) / 2f
        val dx = min(cx, screen.right - cx)
        val dy = min(cy, screen.bottom - cy)
        val cornerDistance = hypot(dx, dy) / hypot(screen.right, screen.bottom)
        val penalty = if (match == CloseButton.Match.VIEW_ID) VIEW_ID_PENALTY else 0f
        return CloseButton(bounds, match, cornerDistance + areaFraction + penalty)
    }

    /** A button and its label child often both match; keep the better match once. */
    private fun add(
        found: MutableList<CloseButton>,
        button: CloseButton,
    ) {
        val same = found.indexOfFirst { it.bounds == button.bounds }
        if (same < 0) {
            found.add(button)
        } else if (button.score < found[same].score) {
            found[same] = button
        }
    }

    companion object {
        /** Larger elements are not buttons; cutting them out would reveal the ad. */
        const val MAX_AREA_FRACTION = 0.05f

        /** View id words are a weaker signal than a visible label. */
        const val VIEW_ID_PENALTY = 0.05f

        const val MAX_NODES = 3_000
    }
}
