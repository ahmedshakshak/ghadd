package com.ghadd.core.detection

import com.ghadd.core.model.Gender
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.sqrt

class GenderHeadTest {
    private fun head(classifier: String) = GenderHead(ModelSpec.parse(modelsJson(classifier = classifier)).genderClassifier)

    @Test
    fun `class embedding is the normalized mean of normalized prompts`() {
        val mean = GenderHead.classEmbedding(listOf(listOf(2f, 0f), listOf(0f, 3f)))
        val v = 1f / sqrt(2f)
        assertArrayEquals(floatArrayOf(v, v), mean, 1e-6f)
    }

    @Test
    fun `embedding closer to the female prompts is female`() {
        val head = head(embeddingClassifierJson(female = "[[1, 0, 0]]", male = "[[0, 1, 0]]", logitScale = "10"))
        val result = head.decode(floatArrayOf(3f, 1f, 0f))
        val norm = sqrt(10f)
        val expected = 1f / (1f + exp(10f * (1f / norm - 3f / norm)))
        assertEquals(Gender.FEMALE, result.gender)
        assertEquals(expected, result.confidence, 1e-5f)
    }

    @Test
    fun `embedding closer to the male prompts is male, and scale sharpens confidence`() {
        val soft = head(embeddingClassifierJson(female = "[[1, 0, 0]]", male = "[[0, 1, 0]]", logitScale = "1"))
        val sharp = head(embeddingClassifierJson(female = "[[1, 0, 0]]", male = "[[0, 1, 0]]", logitScale = "100"))
        val embedding = floatArrayOf(0.9f, 1f, 0.2f)
        assertEquals(Gender.MALE, soft.decode(embedding).gender)
        assertEquals(Gender.MALE, sharp.decode(embedding).gender)
        assertTrue(sharp.decode(embedding).confidence > soft.decode(embedding).confidence)
    }

    @Test
    fun `embedding length does not change the answer`() {
        val head = head(embeddingClassifierJson())
        val a = head.decode(floatArrayOf(1f, 0.2f, 0.1f))
        val b = head.decode(floatArrayOf(10f, 2f, 1f))
        assertEquals(a.gender, b.gender)
        assertEquals(a.confidence, b.confidence, 1e-5f)
    }

    @Test
    fun `zero or NaN embedding is unknown`() {
        val head = head(embeddingClassifierJson())
        assertEquals(GenderResult.UNKNOWN, head.decode(floatArrayOf(0f, 0f, 0f)))
        assertEquals(GenderResult.UNKNOWN, head.decode(floatArrayOf(Float.NaN, 0f, 0f)))
    }

    @Test
    fun `logits use softmax over the labels`() {
        val head = head(logitsClassifierJson())
        val result = head.decode(floatArrayOf(0f, 2f))
        assertEquals(Gender.MALE, result.gender)
        assertEquals(exp(2f) / (1f + exp(2f)), result.confidence, 1e-6f)
        assertEquals(Gender.FEMALE, head.decode(floatArrayOf(1000f, 0f)).gender)
    }

    @Test
    fun `a winning label other than female or male is unknown`() {
        val head = head(logitsClassifierJson(labels = "[\"male\", \"none\", \"female\"]"))
        assertEquals(GenderResult.UNKNOWN, head.decode(floatArrayOf(0f, 5f, 1f)))
        val female = head.decode(floatArrayOf(0f, 1f, 5f))
        assertEquals(Gender.FEMALE, female.gender)
        assertEquals(exp(5f) / (1f + exp(1f) + exp(5f)), female.confidence, 1e-6f)
    }

    @Test
    fun `non-finite logits are unknown`() {
        assertEquals(GenderResult.UNKNOWN, head(logitsClassifierJson()).decode(floatArrayOf(Float.NaN, Float.NaN)))
    }
}
