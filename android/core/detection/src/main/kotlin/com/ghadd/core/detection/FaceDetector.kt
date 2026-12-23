package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import java.io.Closeable
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min

/** One face found in a frame (decision 0043). [box] is in screen pixels. [score] is the face detector's confidence, 0 to 1. */
data class FaceDetection(
    val box: BoundingBox,
    val score: Float,
    /** False when the detector found other faces in the same person box. Then it may be somebody else's (decision 0062). */
    val alone: Boolean = true,
)

/**
 * Finds the face of one detected person (decision 0043). It looks only in the person's search
 * region ([FaceRegion.search]), so every face belongs to a person box.
 * Not thread-safe: create, use and close an instance on one thread.
 */
interface FaceDetector : Closeable {
    /** The best face inside [person] (screen pixels), or null when none is found. */
    fun detect(
        frame: PixelFrame,
        person: BoundingBox,
    ): FaceDetection?
}

/**
 * Judges gender from one face (decision 0043).
 * Not thread-safe: create, use and close an instance on one thread.
 */
interface FaceGenderClassifier : Closeable {
    /** Classifies the face in [frame] inside [face] (screen pixels), grown by the model's `crop.expand`. */
    fun classify(
        frame: PixelFrame,
        face: BoundingBox,
    ): GenderResult

    /** The age head's score for the last classified face (decision 0062). Null: no age head, or no answer. */
    val lastBaby: BabyScore? get() = null
}

/** Where the face detector looks inside a person box. Mirrors `ml/ghadd_ml/faces.py` `search_region`. */
object FaceRegion {
    /** `topSquare`: the top of [person], as tall as the box is wide; the whole box when it is wider than tall. */
    fun search(person: BoundingBox): BoundingBox =
        BoundingBox(
            person.left,
            person.top,
            person.right,
            min(
                person.bottom,
                person.top + person.width,
            ),
        )
}

/**
 * Whole-pixel bounds of a frame-pixel box grown by `expand` of its size on each side and clipped to the
 * frame. Left and top round down, right and bottom up; at least one pixel wide and high. Mirrors
 * `crop_bounds` in `ml/ghadd_ml/boxes.py`. Reused between calls.
 */
class PixelBounds {
    var left: Int = 0
        private set
    var top: Int = 0
        private set
    var right: Int = 0
        private set
    var bottom: Int = 0
        private set

    /** False when the box lies wholly outside the frame. Then the bounds must not be read. */
    var inside: Boolean = false
        private set

    val width: Int get() = right - left
    val height: Int get() = bottom - top

    fun set(
        frameWidth: Int,
        frameHeight: Int,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        expand: Float = 0f,
    ): PixelBounds {
        val dx = (x2 - x1) * expand
        val dy = (y2 - y1) * expand
        left = floor(maxOf(0f, x1 - dx)).toInt()
        top = floor(maxOf(0f, y1 - dy)).toInt()
        right = maxOf(ceil(minOf(frameWidth.toFloat(), x2 + dx)).toInt(), left + 1)
        bottom = maxOf(ceil(minOf(frameHeight.toFloat(), y2 + dy)).toInt(), top + 1)
        inside = left < frameWidth && top < frameHeight && x2 + dx > 0f && y2 + dy > 0f
        return this
    }

    /** Sets the bounds of [box] (screen pixels) in [frame] pixels. */
    fun setFromScreen(
        frame: PixelFrame,
        box: BoundingBox,
        expand: Float = 0f,
    ): PixelBounds =
        set(
            frame.width,
            frame.height,
            frame.toFrameX(box.left),
            frame.toFrameY(box.top),
            frame.toFrameX(box.right),
            frame.toFrameY(box.bottom),
            expand,
        )

    /** Points [letterbox] at these bounds for a model input of side [size]. */
    fun into(
        letterbox: Letterbox,
        size: Int,
    ): Letterbox = letterbox.set(left.toFloat(), top.toFloat(), width.toFloat(), height.toFloat(), size)
}
