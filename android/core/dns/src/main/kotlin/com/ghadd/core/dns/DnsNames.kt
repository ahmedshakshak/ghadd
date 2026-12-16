package com.ghadd.core.dns

/** Lowercases ASCII letters and drops one trailing dot, so names compare as DNS does. */
internal fun normalizeName(name: String): String {
    val trimmed = if (name.endsWith('.') && !name.endsWith("\\.")) name.dropLast(1) else name
    if (trimmed.none { it in 'A'..'Z' }) return trimmed
    return buildString(trimmed.length) { for (c in trimmed) append(if (c in 'A'..'Z') c + 32 else c) }
}

/**
 * True when [name] is a host name we can put in an answer: ASCII letters, digits and hyphens,
 * labels of 1 to 63 bytes that do not start or end with a hyphen, at most 253 bytes. One trailing
 * dot is allowed.
 */
internal fun isHostName(name: String): Boolean {
    val trimmed = name.removeSuffix(".")
    if (trimmed.isEmpty() || trimmed.length > MAX_HOST_NAME) return false
    return trimmed.split('.').all { label ->
        label.length in 1..MAX_LABEL &&
            label.first() != '-' &&
            label.last() != '-' &&
            label.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }
    }
}

private const val MAX_HOST_NAME = 253
private const val MAX_LABEL = 63
