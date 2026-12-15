package com.ghadd.core.detection

import com.ghadd.core.model.BoundingBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YoloDecoderTest {
    private val anchors = 5

    /** Rows: cx, cy, w, h, person, other. One column per anchor. */
    private fun output(vararg columns: FloatArray): FloatArray {
        val out = FloatArray(6 * anchors)
        columns.forEachIndexed { i, col -> for (c in 0 until 6) out[c * anchors + i] = col[c] }
        return out
    }

    private fun frame(): PixelFrame = PixelFrame().apply { reset(320, 640, screenLeft = 10f, screenTop = 20f, screenScale = 2f) }

    private fun decoder(coordinates: String = "normalized") =
        YoloDecoder(ModelSpec.parse(modelsJson(detector = detectorJson(shape = "[1, 6, $anchors]", coordinates = coordinates))).detector)

    private fun assertBox(
        expected: BoundingBox,
        actual: BoundingBox,
    ) {
        assertEquals(expected.left, actual.left, 0.01f)
        assertEquals(expected.top, actual.top, 0.01f)
        assertEquals(expected.right, actual.right, 0.01f)
        assertEquals(expected.bottom, actual.bottom, 0.01f)
    }

    @Test
    fun `decodes person anchors, drops low scores and other classes, suppresses overlaps`() {
        val out =
            output(
                floatArrayOf(0.5f, 0.25f, 0.25f, 0.25f, 0.9f, 0f),
                floatArrayOf(0.51f, 0.25f, 0.25f, 0.25f, 0.8f, 0f),
                floatArrayOf(0.2f, 0.2f, 0.1f, 0.1f, 0.1f, 0f),
                floatArrayOf(0.7f, 0.7f, 0.1f, 0.1f, 0.2f, 0.99f),
                floatArrayOf(0.3f, 0.75f, 0.1f, 0.2f, 0.5f, 0f),
            )
        val frame = frame()
        val lb = Letterbox().set(0f, 0f, 320f, 640f, 640)
        val detections = decoder().decode(out, lb, frame)
        assertEquals(2, detections.size)
        assertEquals(0.9f, detections[0].score, 1e-6f)
        assertBox(BoundingBox(170f, 180f, 490f, 500f), detections[0].box)
        assertEquals(0.5f, detections[1].score, 1e-6f)
        assertBox(BoundingBox(10f, 852f, 138f, 1108f), detections[1].box)
    }

    @Test
    fun `pixel coordinates are used as they are`() {
        val out = output(floatArrayOf(320f, 160f, 160f, 160f, 0.9f, 0f))
        val detections = decoder("pixels").decode(out, Letterbox().set(0f, 0f, 320f, 640f, 640), frame())
        assertEquals(1, detections.size)
        assertBox(BoundingBox(170f, 180f, 490f, 500f), detections[0].box)
    }

    @Test
    fun `boxes in the padding are clamped to the frame`() {
        val out = output(floatArrayOf(0.3f, 0.5f, 0.2f, 0.2f, 0.9f, 0f))
        val detections = decoder().decode(out, Letterbox().set(0f, 0f, 320f, 640f, 640), frame())
        val box = detections.single().box
        assertEquals(10f, box.left, 0.01f)
        assertTrue(box.right > box.left)
    }

    @Test
    fun `nms keeps the best of overlapping boxes and every separate box`() {
        val boxes =
            floatArrayOf(
                0f,
                0f,
                10f,
                10f,
                1f,
                1f,
                11f,
                11f,
                20f,
                20f,
                30f,
                30f,
                0f,
                0f,
                10f,
                9f,
            )
        val scores = floatArrayOf(0.6f, 0.9f, 0.5f, 0.7f)
        val keep = IntArray(4)
        val kept = Nms.greedy(boxes, scores, 4, 0.5f, keep, BooleanArray(4))
        assertEquals(listOf(1, 2), keep.take(kept))
    }

    @Test
    fun `nms stops at the output cap`() {
        val boxes = FloatArray(3 * 4) { (it / 4) * 100f + if (it % 4 >= 2) 10f else 0f }
        val keep = IntArray(2)
        assertEquals(2, Nms.greedy(boxes, floatArrayOf(0.1f, 0.3f, 0.2f), 3, 0.5f, keep, BooleanArray(3)))
        assertEquals(listOf(1, 2), keep.toList())
    }

    @Test
    fun `iou of identical and disjoint boxes`() {
        val boxes = floatArrayOf(0f, 0f, 2f, 2f, 0f, 0f, 2f, 2f, 5f, 5f, 6f, 6f, 1f, 0f, 3f, 2f)
        assertEquals(1f, Nms.iou(boxes, 0, 1), 1e-6f)
        assertEquals(0f, Nms.iou(boxes, 0, 2), 1e-6f)
        assertEquals(1f / 3f, Nms.iou(boxes, 0, 3), 1e-6f)
    }
}
