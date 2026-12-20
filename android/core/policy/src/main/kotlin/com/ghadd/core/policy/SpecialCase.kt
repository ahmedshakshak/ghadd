package com.ghadd.core.policy

/**
 * Decision 0059: a moment the shield still checks people at with "Hide people while scrolling"
 * off. Inside it the shield works as with the switch on. [label] is the word in the debug log.
 */
enum class SpecialCase(
    val label: String,
) {
    /** A full-screen ad window is in front and Cover full-screen ads is on. */
    AD("ad"),

    /** A Reels or Shorts player fills the window, in Cover risky moments first. */
    SHORT_VIDEO("short_video"),

    /** A Sponsored post is on screen, in Cover risky moments first. People are checked inside its frame. */
    SPONSORED("sponsored"),
}
