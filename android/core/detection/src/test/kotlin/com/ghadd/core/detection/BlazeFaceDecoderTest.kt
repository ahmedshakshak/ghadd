package com.ghadd.core.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BlazeFaceDecoderTest {
    private val spec = ModelSpec.parse(modelsJsonWithFaces()).faceDetector!!

    private fun shortRange(): ModelSpec.FaceDetector =
        spec.copy(
            inputSize = 128,
            output =
                spec.output.copy(
                    boxesShape = listOf(1, 896, 16),
                    scoresShape = listOf(1, 896, 1),
                    anchors = listOf(ModelSpec.AnchorGroup(8, 2), ModelSpec.AnchorGroup(16, 6)),
                ),
        )

    /** One face per entry: anchor index to (cx, cy, w, h relative to the anchor) and score logit. */
    private fun outputs(
        anchors: Int,
        hits: Map<Int, Pair<FloatArray, Float>>,
    ): Pair<FloatArray, FloatArray> {
        val boxes = FloatArray(anchors * 16)
        val scores = FloatArray(anchors) { -10f }
        for ((i, hit) in hits) {
            hit.first.copyInto(boxes, i * 16)
            scores[i] = hit.second
        }
        return boxes to scores
    }

    private fun frame(
        width: Int,
        height: Int,
        scale: Float = 1f,
    ) = PixelFrame().apply { reset(width, height, screenScale = scale) }

    @Test
    fun `anchor layout matches MediaPipe's short range model`() {
        val decoder = BlazeFaceDecoder(shortRange())
        assertEquals(4f, decoder.anchorX[0])
        assertEquals(4f, decoder.anchorX[1])
        assertEquals(12f, decoder.anchorX[2])
        assertEquals(12f, decoder.anchorY[32])
        for (i in 512 until 518) {
            assertEquals(8f, decoder.anchorX[i])
            assertEquals(8f, decoder.anchorY[i])
        }
        assertEquals(120f, decoder.anchorX[895])
        assertEquals(120f, decoder.anchorY[895])
    }

    @Test
    fun `boxes are relative to the anchor and map back through the region`() {
        // Region 40 x 40 at (10, 20) of the frame: scale 16 / 40 = 0.4, no padding.
        val letterbox = Letterbox().set(10f, 20f, 40f, 40f, 16)
        // Anchor 5 is cell (1, 1), centered at (6, 6) of the 16 px input.
        val (boxes, scores) = outputs(16, mapOf(5 to (floatArrayOf(0f, 0f, 4f, 4f) to 3f)))
        val faces = BlazeFaceDecoder(spec).decode(boxes, scores, letterbox, frame(100, 100, scale = 2f))
        assertEquals(1, faces.size)
        val box = faces[0].box
        // Model (4, 4)-(8, 8) is frame (20, 30)-(30, 40), screen times 2.
        assertEquals(40f, box.left, 1e-4f)
        assertEquals(60f, box.top, 1e-4f)
        assertEquals(60f, box.right, 1e-4f)
        assertEquals(80f, box.bottom, 1e-4f)
        assertEquals(BlazeFaceDecoder.sigmoid(3f), faces[0].score, 1e-6f)
    }

    @Test
    fun `threshold, NMS and empty boxes`() {
        val letterbox = Letterbox().set(0f, 0f, 16f, 16f, 16)
        val hits =
            mapOf(
                0 to (floatArrayOf(0f, 0f, 4f, 4f) to 1f),
                1 to (floatArrayOf(-4f, 0f, 4f, 4f) to 2f), // same place as anchor 0, higher score
                10 to (floatArrayOf(0f, 0f, 4f, 4f) to 0.5f),
                12 to (floatArrayOf(0f, 0f, 4f, 4f) to -1f), // below 0.5 after the sigmoid
                14 to (floatArrayOf(0f, 0f, 0f, 4f) to 4f), // zero width
            )
        val (boxes, scores) = outputs(16, hits)
        val faces = BlazeFaceDecoder(spec).decode(boxes, scores, letterbox, frame(16, 16))
        assertEquals(2, faces.size)
        assertEquals(BlazeFaceDecoder.sigmoid(2f), faces[0].score, 1e-6f)
        assertEquals(BlazeFaceDecoder.sigmoid(0.5f), faces[1].score, 1e-6f)
    }

    @Test
    fun `faces are clamped to the region`() {
        val letterbox = Letterbox().set(0f, 0f, 16f, 16f, 16)
        val (boxes, scores) = outputs(16, mapOf(0 to (floatArrayOf(0f, 0f, 10f, 10f) to 3f)))
        val box = BlazeFaceDecoder(spec).decode(boxes, scores, letterbox, frame(16, 16)).single().box
        assertEquals(0f, box.left)
        assertEquals(0f, box.top)
        assertEquals(7f, box.right, 1e-5f)
        assertTrue(box.bottom <= 16f)
    }

    @Test
    fun `scores are clipped before the sigmoid`() {
        assertEquals(1f, BlazeFaceDecoder.sigmoid(1e9f), 0f)
        assertEquals(0f, BlazeFaceDecoder.sigmoid(-1e9f), 1e-30f)
    }
}
