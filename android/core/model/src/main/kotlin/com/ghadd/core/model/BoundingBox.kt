package com.ghadd.core.model

import kotlinx.serialization.Serializable

/** Axis-aligned box in screen pixels. */
@Serializable
data class BoundingBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    init {
        require(right >= left && bottom >= top) { "Invalid box: $this" }
    }

    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val area: Float get() = width * height

    fun intersection(other: BoundingBox): Float {
        val w = minOf(right, other.right) - maxOf(left, other.left)
        val h = minOf(bottom, other.bottom) - maxOf(top, other.top)
        return if (w <= 0f || h <= 0f) 0f else w * h
    }

    /** Intersection over union, 0 to 1. */
    fun iou(other: BoundingBox): Float {
        val inter = intersection(other)
        val union = area + other.area - inter
        return if (union <= 0f) 0f else inter / union
    }
}
