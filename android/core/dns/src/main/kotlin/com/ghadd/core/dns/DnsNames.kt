package com.ghadd.core.dns

/** Lowercases ASCII letters and drops one trailing dot, so names compare as DNS does. */
internal fun normalizeName(name: String): String {
    val trimmed = if (name.endsWith('.') && !name.endsWith("\\.")) name.dropLast(1) else name
    if (trimmed.none { it in 'A'..'Z' }) return trimmed
    return buildString(trimmed.length) { for (c in trimmed) append(if (c in 'A'..'Z') c + 32 else c) }
}
