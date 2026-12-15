package com.ghadd.core.blocklist

import java.net.IDN

/** Domain normalization and FNV-1a hashing, as defined in `blocklist-format.md`. */
object DomainHash {
    private const val OFFSET_BASIS = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
    private const val PRIME = 0x100000001b3L

    private val reservedNames =
        setOf("localhost", "localhost.localdomain", "local", "broadcasthost", "0.0.0.0")
    private val ipv4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")

    /** Returns the normalized name, or null when the entry must be rejected. */
    fun normalize(name: String): String? {
        var s = name.trim()
        if (s.startsWith("||")) s = s.substring(2)
        if (s.endsWith("^")) s = s.substring(0, s.length - 1)
        if (s.startsWith("*.")) s = s.substring(2)
        if (s.endsWith(".")) s = s.substring(0, s.length - 1)
        if (s.isEmpty() || s.any { it == ' ' || it.isWhitespace() }) return null
        s = asciiLowercase(s)
        if (s.any { it.code > 127 }) {
            s =
                try {
                    asciiLowercase(IDN.toASCII(s))
                } catch (_: IllegalArgumentException) {
                    return null
                }
            if (s.endsWith(".")) s = s.substring(0, s.length - 1)
        }
        if (s.isEmpty() || s in reservedNames || ':' in s || ipv4.matches(s)) return null
        return s
    }

    /**
     * Query-side form of a name: ASCII lowercase, one trailing dot removed, nothing rejected.
     * Use [normalize] for list entries.
     */
    fun normalizeQuery(name: String): String {
        val trimmed = if (name.endsWith('.')) name.substring(0, name.length - 1) else name
        return asciiLowercase(trimmed)
    }

    /** FNV-1a 64-bit over the UTF-8 bytes. The unsigned value is stored in a signed Long. */
    fun fnv1a64(name: String): Long {
        var hash = OFFSET_BASIS
        for (b in name.toByteArray(Charsets.UTF_8)) {
            hash = (hash xor (b.toLong() and 0xff)) * PRIME
        }
        return hash
    }

    /**
     * Hash of `name` from index [from], without allocating. Equals [fnv1a64] for ASCII.
     * Other chars are hashed by their code. List entries are ASCII, so such a suffix never equals one.
     */
    internal fun fnv1a64Ascii(
        name: String,
        from: Int,
    ): Long {
        var hash = OFFSET_BASIS
        for (i in from until name.length) {
            hash = (hash xor name[i].code.toLong()) * PRIME
        }
        return hash
    }

    private fun asciiLowercase(s: String): String {
        var i = 0
        while (i < s.length && s[i] !in 'A'..'Z') i++
        if (i == s.length) return s
        val out = StringBuilder(s.length)
        for (c in s) out.append(if (c in 'A'..'Z') c + 32 else c)
        return out.toString()
    }
}
