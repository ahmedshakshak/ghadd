package com.ghadd.core.policy

/**
 * Where one classifier answer came from (decision 0043). The debug view and the logs show it.
 * [label] is ASCII in every language.
 */
enum class AnswerSource(
    val label: String,
) {
    /** The body head on the person crop: no usable face, or the body was surer. */
    BODY("body"),

    /** The face head on a usable face. */
    FACE("face"),

    /** Face and body disagreed and neither rule picked one: no answer, so no vote. */
    CONFLICT("conflict"),
}
