package com.ghadd.core.policy

import com.ghadd.core.model.BoundingBox

data class FakeNode(
    override val text: String? = null,
    override val contentDescription: String? = null,
    override val viewIdResourceName: String? = null,
    override val className: String? = null,
    override val isClickable: Boolean = false,
    override val boundsInScreen: BoundingBox = BoundingBox(0f, 0f, 1080f, 2400f),
    override val children: List<UiNode> = emptyList(),
    override val isScrollable: Boolean = false,
    override val isVisibleToUser: Boolean = true,
) : UiNode

fun node(
    vararg children: UiNode,
    text: String? = null,
    desc: String? = null,
    id: String? = null,
    clickable: Boolean = false,
    bounds: BoundingBox = BoundingBox(0f, 0f, 1080f, 2400f),
    scrollable: Boolean = false,
    visible: Boolean = true,
    cls: String? = null,
): FakeNode = FakeNode(text, desc, id, cls, clickable, bounds, children.toList(), scrollable, visible)
