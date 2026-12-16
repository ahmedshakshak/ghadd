package com.ghadd.core.detection

import com.ghadd.core.model.Gender
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Turns a classifier output into a [GenderResult].
 *
 * - `embedding` with a `head`: sigmoid(weights · e + bias), e the L2-normalized embedding (decision 0043).
 * - `embedding` without one: cosine similarity between the image embedding and each class's averaged
 *   prompt embedding, times `logitScale`, then softmax (zero-shot, CLIP style).
 * - `logits`: softmax over the labels. A winning label other than female or male gives UNKNOWN.
 */
class GenderHead(
    private val spec: ModelSpec.Classifier,
) {
    private val female: FloatArray?
    private val male: FloatArray?
    private val labels: List<String> = spec.output.labels.orEmpty()
    private val femaleIndex = labels.indexOf(FEMALE)
    private val maleIndex = labels.indexOf(MALE)
    private val probabilities = FloatArray(labels.size)
    private val headWeights: FloatArray? = spec.head?.weights?.toFloatArray()
    private val headBias: Float = spec.head?.bias ?: 0f

    init {
        val prompts = spec.prompts
        if (spec.output.format == ModelSpec.ClassifierFormat.EMBEDDING && spec.head == null && prompts != null) {
            female = classEmbedding(prompts.female)
            male = classEmbedding(prompts.male)
        } else {
            female = null
            male = null
        }
    }

    fun decode(output: FloatArray): GenderResult =
        when (spec.output.format) {
            ModelSpec.ClassifierFormat.EMBEDDING -> fromEmbedding(output)
            ModelSpec.ClassifierFormat.LOGITS -> fromLogits(output)
        }

    fun fromEmbedding(embedding: FloatArray): GenderResult {
        headWeights?.let { return fromHead(embedding, it) }
        val f = female ?: return GenderResult.UNKNOWN
        val m = male ?: return GenderResult.UNKNOWN
        require(embedding.size >= f.size) { "embedding has ${embedding.size} values, expected ${f.size}" }
        val norm = norm(embedding, f.size)
        if (!(norm > 0f)) return GenderResult.UNKNOWN
        val scale = spec.effectiveLogitScale
        val femaleLogit = scale * dot(embedding, f) / norm
        val maleLogit = scale * dot(embedding, m) / norm
        // Two-way softmax, written to avoid overflow.
        val pFemale = 1f / (1f + exp(maleLogit - femaleLogit))
        if (pFemale.isNaN()) return GenderResult.UNKNOWN
        return if (pFemale >= 0.5f) GenderResult(Gender.FEMALE, pFemale) else GenderResult(Gender.MALE, 1f - pFemale)
    }

    private fun fromHead(
        embedding: FloatArray,
        weights: FloatArray,
    ): GenderResult {
        require(embedding.size >= weights.size) { "embedding has ${embedding.size} values, expected ${weights.size}" }
        val norm = norm(embedding, weights.size)
        if (!(norm > 0f)) return GenderResult.UNKNOWN
        val logit = dot(embedding, weights) / norm + headBias
        val pFemale = 1f / (1f + exp(-logit))
        if (pFemale.isNaN()) return GenderResult.UNKNOWN
        return if (pFemale >= 0.5f) GenderResult(Gender.FEMALE, pFemale) else GenderResult(Gender.MALE, 1f - pFemale)
    }

    fun fromLogits(logits: FloatArray): GenderResult {
        require(logits.size >= labels.size) { "output has ${logits.size} values, expected ${labels.size}" }
        if (labels.isEmpty()) return GenderResult.UNKNOWN
        var max = Float.NEGATIVE_INFINITY
        for (i in labels.indices) if (logits[i] > max) max = logits[i]
        if (!max.isFinite()) return GenderResult.UNKNOWN
        var sum = 0f
        for (i in labels.indices) {
            probabilities[i] = exp(logits[i] - max)
            sum += probabilities[i]
        }
        var best = 0
        for (i in labels.indices) if (probabilities[i] > probabilities[best]) best = i
        val confidence = (probabilities[best] / sum).coerceIn(0f, 1f)
        val gender =
            when (best) {
                femaleIndex -> Gender.FEMALE
                maleIndex -> Gender.MALE
                else -> Gender.UNKNOWN
            }
        return GenderResult(gender, if (gender == Gender.UNKNOWN) 0f else confidence)
    }

    private fun dot(
        a: FloatArray,
        b: FloatArray,
    ): Float {
        var sum = 0f
        for (i in b.indices) sum += a[i] * b[i]
        return sum
    }

    private fun norm(
        a: FloatArray,
        size: Int,
    ): Float {
        var sum = 0f
        for (i in 0 until size) sum += a[i] * a[i]
        return sqrt(sum)
    }

    companion object {
        /** Mean of the L2-normalized prompt embeddings, normalized again. */
        internal fun classEmbedding(prompts: List<List<Float>>): FloatArray {
            val dim = prompts.first().size
            val mean = FloatArray(dim)
            for (prompt in prompts) {
                var sum = 0f
                for (v in prompt) sum += v * v
                val norm = sqrt(sum)
                if (norm > 0f) for (i in 0 until dim) mean[i] += prompt[i] / norm
            }
            var sum = 0f
            for (v in mean) sum += v * v
            val norm = sqrt(sum)
            if (norm > 0f) for (i in 0 until dim) mean[i] /= norm
            return mean
        }
    }
}
