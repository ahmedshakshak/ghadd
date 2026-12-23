package com.ghadd.core.detection

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * How much one face looks like a baby (decision 0062). [baby] is the log-odds of age 0-2 against every
 * other age, [child] of age 0-9 against 10 and up. [isBaby] is true when both pass the head's limits.
 */
data class BabyScore(
    val baby: Float,
    val child: Float,
    val isBaby: Boolean,
)

/**
 * The age head on the face encoder's embedding (decision 0062): 9 age groups, linear, then softmax.
 * It belongs to one encoder file, so [forEncoder] gives a head only for a file it was checked on.
 * Its weights ship in the app (`baby_head.json`), not in the models release.
 */
class BabyHead internal constructor(
    private val spec: Spec,
) {
    @Serializable
    internal class Spec(
        /** Lowercase sha256 of the encoder files this head was checked on. */
        val encoders: List<String>,
        @SerialName("babyLogOdds") val babyLimit: Float,
        @SerialName("childLogOdds") val childLimit: Float,
        /** One per age group. The first group is 0-2, the second 3-9. */
        val bias: FloatArray,
        /** Per age group, one weight per embedding value. */
        val weights: List<FloatArray>,
    ) {
        init {
            require(bias.size == weights.size && bias.size > CHILD_GROUPS) { "one bias per age group" }
            require(weights.all { it.size == weights[0].size }) { "age groups have different sizes" }
        }
    }

    private val logits = FloatArray(spec.bias.size)

    /** Null when [embedding] is all zeros or not a number. */
    fun decode(embedding: FloatArray): BabyScore? {
        val dim = spec.weights[0].size
        require(embedding.size == dim) { "embedding has ${embedding.size} values, expected $dim" }
        var sum = 0f
        for (v in embedding) sum += v * v
        val norm = sqrt(sum)
        if (!(norm > 0f) || norm.isInfinite()) return null
        for (g in logits.indices) {
            val w = spec.weights[g]
            var dot = 0f
            for (i in w.indices) dot += w[i] * embedding[i]
            logits[g] = dot / norm + spec.bias[g]
        }
        val baby = logOdds(1)
        val child = logOdds(CHILD_GROUPS)
        return BabyScore(baby, child, baby > spec.babyLimit && child > spec.childLimit)
    }

    /** Log-odds of the [first] youngest groups against the rest. */
    private fun logOdds(first: Int): Float = logSumExp(0, first) - logSumExp(first, logits.size)

    private fun logSumExp(
        from: Int,
        until: Int,
    ): Float {
        var max = Float.NEGATIVE_INFINITY
        for (i in from until until) if (logits[i] > max) max = logits[i]
        var sum = 0f
        for (i in from until until) sum += exp(logits[i] - max)
        return max + ln(sum)
    }

    companion object {
        /** Ages 0-2 and 3-9. */
        private const val CHILD_GROUPS = 2
        private const val RESOURCE = "baby_head.json"

        private val json = Json { ignoreUnknownKeys = true }

        private val shipped: Spec by lazy {
            val stream = checkNotNull(BabyHead::class.java.getResourceAsStream(RESOURCE)) { "$RESOURCE is absent" }
            json.decodeFromString(Spec.serializer(), stream.use { it.readBytes().decodeToString() })
        }

        /** The shipped head, or null when it was not checked on the encoder file with this [sha256]. Then nobody is a baby. */
        fun forEncoder(sha256: String): BabyHead? = if (sha256.lowercase() in shipped.encoders) BabyHead(shipped) else null
    }
}
