package com.ghadd.feature.shield

/** How the shield's covers are drawn (decisions 0029, 0061). The settings preview draws the same. */
object CoverColors {
    /** Calm slate green, fully opaque. */
    const val SOLID = 0xFF3E4A47.toInt()

    /** The slate at 33% over a blurred cover. It mutes the colours, so shapes fade more. */
    const val BLUR_TINT = 0x403E4A47

    /** Round corners of a person's cover. */
    const val PERSON_CORNER_DP = 8f
}
