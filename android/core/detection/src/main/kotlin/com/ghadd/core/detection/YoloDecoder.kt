package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox

/**
 * Greedy non-maximum suppression over boxes stored as `left, top, right, bottom` in [boxes].
 * Writes kept indices, best first, into [keep] and returns their count. Allocation-free.
 */
object Nms {
    fun greedy(
        boxes: FloatArray,
        scores: FloatArray,
        count: Int,
        iouThreshold: Float,
        keep: IntArray,
        suppressed: BooleanArray,
    ): Int {
        require(boxes.size >= count * 4 && scores.size >= count && suppressed.size >= count) { "buffers too small" }
        suppressed.fill(false, 0, count)
        var kept = 0
        while (kept < keep.size) {
            var best = -1
            for (i in 0 until count) {
                if (!suppressed[i] && (best < 0 || scores[i] > scores[best])) best = i
            }
            if (best < 0) break
            keep[kept++] = best
            suppressed[best] = true
            for (i in 0 until count) {
                if (!suppressed[i] && iou(boxes, best, i) > iouThreshold) suppressed[i] = true
            }
        }
        return kept
    }

    fun iou(
        boxes: FloatArray,
        a: Int,
        b: Int,
    ): Float {
        val al = boxes[a * 4]
        val at = boxes[a * 4 + 1]
        val ar = boxes[a * 4 + 2]
        val ab = boxes[a * 4 + 3]
        val bl = boxes[b * 4]
        val bt = boxes[b * 4 + 1]
        val br = boxes[b * 4 + 2]
        val bb = boxes[b * 4 + 3]
        val w = minOf(ar, br) - maxOf(al, bl)
        val h = minOf(ab, bb) - maxOf(at, bt)
        if (w <= 0f || h <= 0f) return 0f
        val inter = w * h
        val union = (ar - al) * (ab - at) + (br - bl) * (bb - bt) - inter
        return if (union <= 0f) 0f else inter / union
    }
}

/**
 * Decodes the person class from a YOLO output `[1, 4 + classes, anchors]` (Ultralytics export):
 * row-major, so value `c` of anchor `i` is at `c * anchors + i`. Rows 0 to 3 are cx, cy, w, h.
 * Keeps anchors at or above the score threshold, runs NMS, and maps boxes to screen pixels.
 * Reuses its buffers; not thread-safe.
 */
class YoloDecoder(
    private val spec: ModelSpec.Detector,
    private val maxDetections: Int = MAX_DETECTIONS,
) {
    private var boxes = FloatArray(INITIAL_CANDIDATES * 4)
    private var scores = FloatArray(INITIAL_CANDIDATES)
    private var suppressed = BooleanArray(INITIAL_CANDIDATES)
    private val keep = IntArray(maxDetections)

    /** Detections in screen pixels, best first. [letterbox] maps model input to [frame] pixels. */
    fun decode(
        output: FloatArray,
        letterbox: Letterbox,
        frame: PixelFrame,
    ): List<Detection> {
        val out = spec.output
        val anchors = out.anchors
        require(output.size >= out.channels * anchors) { "output has ${output.size} values, expected ${out.channels * anchors}" }
        val unit = if (out.coordinates == ModelSpec.Coordinates.NORMALIZED) letterbox.size.toFloat() else 1f
        val scoreRow = (4 + out.personClass) * anchors
        var count = 0
        for (i in 0 until anchors) {
            val score = output[scoreRow + i]
            if (!(score >= spec.scoreThreshold)) continue
            val cx = output[i] * unit
            val cy = output[anchors + i] * unit
            val w = output[2 * anchors + i] * unit
            val h = output[3 * anchors + i] * unit
            if (!(w > 0f && h > 0f)) continue
            ensureCapacity(count + 1)
            // Model pixels to frame pixels, clamped to the letterboxed region of the frame.
            boxes[count * 4] = clampX(letterbox.toSourceX(cx - w / 2), letterbox, frame)
            boxes[count * 4 + 1] = clampY(letterbox.toSourceY(cy - h / 2), letterbox, frame)
            boxes[count * 4 + 2] = clampX(letterbox.toSourceX(cx + w / 2), letterbox, frame)
            boxes[count * 4 + 3] = clampY(letterbox.toSourceY(cy + h / 2), letterbox, frame)
            if (boxes[count * 4 + 2] <= boxes[count * 4] || boxes[count * 4 + 3] <= boxes[count * 4 + 1]) continue
            scores[count] = score
            count++
        }
        val kept = Nms.greedy(boxes, scores, count, spec.iouThreshold, keep, suppressed)
        val result = ArrayList<Detection>(kept)
        for (k in 0 until kept) {
            val i = keep[k]
            val box =
                BoundingBox(
                    frame.toScreenX(boxes[i * 4]),
                    frame.toScreenY(boxes[i * 4 + 1]),
                    frame.toScreenX(boxes[i * 4 + 2]),
                    frame.toScreenY(boxes[i * 4 + 3]),
                )
            result.add(Detection(box, scores[i].coerceAtMost(1f)))
        }
        return result
    }

    private fun clampX(
        x: Float,
        letterbox: Letterbox,
        frame: PixelFrame,
    ): Float = x.coerceIn(maxOf(0f, letterbox.srcLeft), minOf(frame.width.toFloat(), letterbox.srcLeft + letterbox.srcWidth))

    private fun clampY(
        y: Float,
        letterbox: Letterbox,
        frame: PixelFrame,
    ): Float = y.coerceIn(maxOf(0f, letterbox.srcTop), minOf(frame.height.toFloat(), letterbox.srcTop + letterbox.srcHeight))

    private fun ensureCapacity(n: Int) {
        if (scores.size >= n) return
        val grown = scores.size * 2
        boxes = boxes.copyOf(grown * 4)
        scores = scores.copyOf(grown)
        suppressed = BooleanArray(grown)
    }

    companion object {
        /** More people than this on one screen are not worth separate boxes. */
        const val MAX_DETECTIONS = 50
        private const val INITIAL_CANDIDATES = 256
    }
}
