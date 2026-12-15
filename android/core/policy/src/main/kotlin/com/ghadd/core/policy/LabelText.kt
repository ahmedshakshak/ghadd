package com.ghadd.core.policy

import java.text.Normalizer
import java.util.Locale

/**
 * Normalizes on-screen text and rule labels the same way, so they compare as plain strings.
 * See `docs/architecture/ad-rules-format.md`, "Matching".
 */
object LabelText {
    private val whitespace = Regex("\\s+")

    fun normalize(text: String): String {
        val folded = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
        val out = StringBuilder(folded.length)
        for (c in folded) {
            when {
                isIgnored(c) -> Unit
                // Turkish dotless i: "REKLAMI" lowercases to "reklami", so fold "reklamı" the same way.
                c == 'ı' -> out.append('i')
                else -> out.append(c)
            }
        }
        return out.toString().replace(whitespace, " ").trim { it.isWhitespace() || it in EDGE_SEPARATORS }
    }

    /** Arabic diacritics and tatweel, the Turkish combining dot, bidi and zero-width marks. */
    private fun isIgnored(c: Char): Boolean =
        c in 'ً'..'ٟ' ||
            c == 'ٰ' ||
            c == 'ـ' ||
            c == '̇' ||
            c in '​'..'‏' ||
            c in '‪'..'‮' ||
            c in '⁠'..'⁤' ||
            c in '⁦'..'⁩' ||
            c == '﻿'

    private const val EDGE_SEPARATORS = "·•|"
}
