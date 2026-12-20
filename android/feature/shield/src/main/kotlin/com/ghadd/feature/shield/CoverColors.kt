package com.ghadd.feature.shield

/** How the shield's covers are drawn (decisions 0029, 0061). The settings preview draws the same. */
object CoverColors {
    /** Calm slate green, fully opaque. */
    const val SOLID = 0xFF3E4A47.toInt()

    /** Mutes the coarse blur's colours a little more. */
    const val BLUR_TINT = 0x553E4A47

    /** Decision 0061: the slate at 40% over a frosted cover. It mutes the colours, so shapes fade more. */
    const val FROST_TINT = 0x663E4A47

    /** Round corners of a person's cover. A frosted window uses the same. */
    const val PERSON_CORNER_DP = 8f
}
