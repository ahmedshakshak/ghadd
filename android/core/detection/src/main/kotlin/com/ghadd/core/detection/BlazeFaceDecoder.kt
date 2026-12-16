package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import kotlin.math.exp

/**
 * Decodes BlazeFace output (decision 0043, `docs/architecture/model-format.md`). Mirrors
 * `ml/ghadd_ml/blazeface.py`.
 *
 * `boxes` holds `boxValues` floats per anchor: cx, cy, w, h in model-input pixels, with cx and cy
 * relative to the anchor center, then keypoints (unused). `scores` holds one logit per anchor.
 * Keeps faces whose sigmoid score reaches the threshold, runs NMS in model pixels, and maps the kept
 * boxes to screen pixels. Reuses its buffers; not thread-safe.
 */
class BlazeFaceDecoder(
    private val spec: ModelSpec.FaceDetector,
    private val maxFaces: Int = MAX_FACES,
) {
    private val out = spec.output

    /** Anchor centers in model-input pixels, in output order. */
    internal val anchorX = FloatArray(out.anchorCount)
    internal val anchorY = FloatArray(out.anchorCount)

    private var boxes = FloatArray(INITIAL_CANDIDATES * 4)
    private var scores = FloatArray(INITIAL_CANDIDATES)
    private var suppressed = BooleanArray(INITIAL_CANDIDATES)
    private val keep = IntArray(maxFaces)

    init {
        val size = spec.inputSize
        var i = 0
        for (group in out.anchors) {
            val cells = (size + group.stride - 1) / group.stride
            for (y in 0 until cells) {
                for (x in 0 until cells) {
                    val cx = (x + out.anchorOffset) / cells * size
                    val cy = (y + out.anchorOffset) / cells * size
                    repeat(group.perCell) {
                        anchorX[i] = cx
                        anchorY[i] = cy
                        i++
                    }
                }
            }
        }
        require(i == out.anchorCount) { "anchors give $i boxes, output has ${out.anchorCount}" }
    }

    /** Faces in screen pixels, best first. [letterbox] maps model input to [frame] pixels. */
    fun decode(
        boxOutput: FloatArray,
        scoreOutput: FloatArray,
        letterbox: Letterbox,
        frame: PixelFrame,
    ): List<FaceDetection> {
        val anchors = out.anchorCount
        val stride = out.boxValues
        require(boxOutput.size >= anchors * stride && scoreOutput.size >= anchors) { "face detector output is too small" }
        var count = 0
        for (i in 0 until anchors) {
            val score = sigmoid(scoreOutput[i])
            if (!(score >= spec.scoreThreshold)) continue
            val base = i * stride
            val cx = boxOutput[base] + anchorX[i]
            val cy = boxOutput[base + 1] + anchorY[i]
            val w = boxOutput[base + 2]
            val h = boxOutput[base + 3]
            if (!(w > 0f && h > 0f)) continue
            ensureCapacity(count + 1)
            boxes[count * 4] = cx - w / 2
            boxes[count * 4 + 1] = cy - h / 2
            boxes[count * 4 + 2] = cx + w / 2
            boxes[count * 4 + 3] = cy + h / 2
            scores[count] = score
            count++
        }
        val kept = Nms.greedy(boxes, scores, count, spec.iouThreshold, keep, suppressed)
        val result = ArrayList<FaceDetection>(kept)
        for (k in 0 until kept) {
            val i = keep[k]
            val left = clampX(letterbox.toSourceX(boxes[i * 4]), letterbox)
            val top = clampY(letterbox.toSourceY(boxes[i * 4 + 1]), letterbox)
            val right = clampX(letterbox.toSourceX(boxes[i * 4 + 2]), letterbox)
            val bottom = clampY(letterbox.toSourceY(boxes[i * 4 + 3]), letterbox)
            if (right <= left || bottom <= top) continue
            val box = BoundingBox(frame.toScreenX(left), frame.toScreenY(top), frame.toScreenX(right), frame.toScreenY(bottom))
            result.add(FaceDetection(box, scores[i]))
        }
        return result
    }

    private fun clampX(
        x: Float,
        letterbox: Letterbox,
    ): Float = x.coerceIn(letterbox.srcLeft, letterbox.srcLeft + letterbox.srcWidth)

    private fun clampY(
        y: Float,
        letterbox: Letterbox,
    ): Float = y.coerceIn(letterbox.srcTop, letterbox.srcTop + letterbox.srcHeight)

    private fun ensureCapacity(n: Int) {
        if (scores.size >= n) return
        val grown = scores.size * 2
        boxes = boxes.copyOf(grown * 4)
        scores = scores.copyOf(grown)
        suppressed = BooleanArray(grown)
    }

    companion object {
        /** More faces than this in one person box are not useful. */
        const val MAX_FACES = 10
        private const val INITIAL_CANDIDATES = 64
        private const val SCORE_CLIP = 100f

        internal fun sigmoid(logit: Float): Float = 1f / (1f + exp(-logit.coerceIn(-SCORE_CLIP, SCORE_CLIP)))
    }
}
