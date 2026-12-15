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
                c == '\u0131' -> out.append('i')
                // Alef with hamza or madda is often typed as bare alef.
                c in ALEF_VARIANTS -> out.append('\u0627')
                c == '\u2018' || c == '\u2019' -> out.append('\'')
                else -> out.append(c)
            }
        }
        return out.toString().replace(whitespace, " ").trim { it.isWhitespace() || it in EDGE_SEPARATORS }
    }

    /** Arabic diacritics and tatweel, the Turkish combining dot, bidi and zero-width marks. */
    private fun isIgnored(c: Char): Boolean =
        c in '\u064B'..'\u065F' ||
            c == '\u0670' ||
            c == '\u0640' ||
            c == '\u0307' ||
            c in '\u200B'..'\u200F' ||
            c in '\u202A'..'\u202E' ||
            c in '\u2060'..'\u2064' ||
            c in '\u2066'..'\u2069' ||
            c == '\uFEFF'

    private const val EDGE_SEPARATORS = "\u00B7\u2022|"
    private const val ALEF_VARIANTS = "\u0622\u0623\u0625\u0671"
}
