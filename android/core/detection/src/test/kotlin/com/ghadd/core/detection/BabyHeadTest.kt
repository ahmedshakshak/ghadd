package com.ghadd.core.detection

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.ln

/** Decision 0062: the age head on the face embedding. */
class BabyHeadTest {
    /** Three age groups on a 2-value embedding: babies along the first axis, adults along the second. */
    private fun head(
        babyLimit: Float = 1f,
        childLimit: Float = 1f,
    ) = BabyHead(
        BabyHead.Spec(
            encoders = listOf(CLASSIFIER_SHA),
            babyLimit = babyLimit,
            childLimit = childLimit,
            bias = floatArrayOf(0f, 0f, 0f),
            weights = listOf(floatArrayOf(4f, 0f), floatArrayOf(2f, 0f), floatArrayOf(0f, 4f)),
        ),
    )

    @Test
    fun `the scores are log-odds of the youngest groups, whatever the embedding's length`() {
        val score = head().decode(floatArrayOf(7f, 0f))!!
        // Logits 4, 2, 0.
        val e = { x: Float -> kotlin.math.exp(x) }
        assertEquals(4f - ln(e(2f) + 1f), score.baby, 1e-4f)
        assertEquals(ln(e(4f) + e(2f)), score.child, 1e-4f)
        assertTrue(score.isBaby)
    }

    @Test
    fun `an adult is not a baby, and both limits must pass`() {
        assertFalse(head().decode(floatArrayOf(0f, 1f))!!.isBaby)
        assertFalse(head(babyLimit = 3f).decode(floatArrayOf(1f, 0f))!!.isBaby)
        assertFalse(head(childLimit = 5f).decode(floatArrayOf(1f, 0f))!!.isBaby)
    }

    @Test
    fun `an embedding of zeros or no numbers has no answer`() {
        assertNull(head().decode(floatArrayOf(0f, 0f)))
        assertNull(head().decode(floatArrayOf(Float.NaN, 1f)))
    }

    @Test
    fun `the shipped head gives the values of the training script`() {
        val head = BabyHead.forEncoder(SHIPPED_ENCODER.uppercase())!!
        val score = head.decode(FloatArray(512) { cos(it * 0.7f) })!!
        assertEquals(-9.7801f, score.baby, 0.01f)
        assertEquals(-5.1751f, score.child, 0.01f)
        assertFalse(score.isBaby)
    }

    @Test
    fun `an encoder the head was not checked on has no head`() {
        assertNull(BabyHead.forEncoder(CLASSIFIER_SHA))
        assertNotNull(BabyHead.forEncoder(SHIPPED_ENCODER))
    }

    @Test
    fun `the head was checked on both encoders of the pinned release`() {
        // A new encoder needs a new check of the head. Until then nobody is a baby, and this test says so.
        val lock = Json.parseToJsonElement(File("models.lock.json").readText()).jsonObject
        assertNotNull(BabyHead.forEncoder(lock["files"]!!.jsonObject["gender.tflite"]!!.jsonPrimitive.content))
        // The lock does not list the file for the graphics chip, so its release stands for it.
        assertEquals("models-20261220-a403f9b", lock["tag"]!!.jsonPrimitive.content)
        assertNotNull(BabyHead.forEncoder(GPU_ENCODER))
    }

    private companion object {
        /** `gender.tflite` of models-20261220-a403f9b, pinned in models.lock.json. */
        const val SHIPPED_ENCODER = "e4cb8ecd463b475243178aaf2cf0dd1e9cdf3c06a1ca12922c4d721c6bb13db7"

        /** `gender-gpu.tflite` of the same release. */
        const val GPU_ENCODER = "14cc5048484a4ccc9d6c886d429616e002334c9e4266a314bb5b3ff545846d25"
    }
}
