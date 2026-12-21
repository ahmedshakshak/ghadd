package com.ghadd.core.model

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.nullable
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** How the shield's covers look (decision 0061). */
enum class CoverLook {
    /** A calm solid colour. Nothing shows through. */
    SOLID,

    /** What is behind a cover shows heavily blurred, from the shield's own screenshots. */
    BLURRED,
    ;

    companion object {
        /** Blur after it shows blurs. The cover-first modes are solid. */
        fun defaultFor(mode: ShieldMode): CoverLook = if (mode == ShieldMode.BLUR) BLURRED else SOLID

        /**
         * A saved value. The frosted build (2026-12-21) saved `STANDARD` (the mode's look, so null) and
         * `FROSTED` (now [BLURRED]). Anything unknown also follows the mode.
         */
        fun fromSaved(name: String): CoverLook? =
            when (name) {
                "SOLID" -> SOLID
                "BLURRED", "FROSTED" -> BLURRED
                else -> null
            }
    }
}

/** Reads old saved looks with [CoverLook.fromSaved]. Null follows the mode. */
@OptIn(ExperimentalSerializationApi::class)
internal object SavedCoverLook : KSerializer<CoverLook?> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("com.ghadd.CoverLook", PrimitiveKind.STRING).nullable

    override fun serialize(
        encoder: Encoder,
        value: CoverLook?,
    ) {
        if (value == null) encoder.encodeNull() else encoder.encodeString(value.name)
    }

    override fun deserialize(decoder: Decoder): CoverLook? =
        if (decoder.decodeNotNullMark()) CoverLook.fromSaved(decoder.decodeString()) else decoder.decodeNull()
}

/**
 * The strength slider of blurred covers (decision 0061). Strength is 0 to 100. The shield shrinks
 * the covered picture into cells of [cellDp], smooths them [PASSES] times, and stretches them back.
 */
object BlurStrength {
    const val MIN = 0
    const val MAX = 100
    const val DEFAULT = 50

    /** The weakest stop. Ahmed asked for lighter (2026-12-21): a body's rough shape can show, no face. */
    const val MIN_CELL_DP = 20f

    /** The strongest stop. A cover reads as a soft colour wash. */
    const val MAX_CELL_DP = 72f

    /** Smoothing passes over the small picture. They hide the cell edges. */
    const val PASSES = 2

    /** The size of one cell in dp for [strength]. Values outside 0 to 100 are pulled in. */
    fun cellDp(strength: Int): Float {
        val s = strength.coerceIn(MIN, MAX)
        return MIN_CELL_DP + (MAX_CELL_DP - MIN_CELL_DP) * s / MAX
    }
}
