package com.ghadd.core.dns

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Thrown when `safesearch.json` breaks its contract (`docs/architecture/safesearch-format.md`). */
class SafeSearchFormatException(
    message: String,
) : RuntimeException(message)

/** Safe-search rewrite rules with exact host lookup. Immutable and thread safe. */
class SafeSearchRules(
    val rules: List<SafeSearchRule>,
) {
    private val byHost: Map<String, SafeSearchRule>

    init {
        val ids = HashSet<String>()
        val map = HashMap<String, SafeSearchRule>()
        for (rule in rules) {
            if (rule.id.isBlank() || !ids.add(rule.id)) fail("Missing or duplicate rule id '${rule.id}'")
            // Targets go into answers. A bad one would make every lookup of its hosts fail (review 2026-12-16).
            for (target in listOfNotNull(rule.target, rule.strictTarget)) {
                if (!isHostName(target)) fail("Rule ${rule.id}: target '$target' is not a host name")
            }
            if (rule.hosts.isEmpty()) fail("Rule ${rule.id}: no hosts")
            for (host in rule.hosts) {
                val key = normalizeName(host)
                if (key.isBlank()) fail("Rule ${rule.id}: blank host")
                val other = map.put(key, rule)
                if (other != null) fail("Host $key is in rules ${other.id} and ${rule.id}")
            }
        }
        for (rule in rules) {
            for (target in listOfNotNull(rule.target, rule.strictTarget)) {
                if (normalizeName(target) in map) fail("Rule ${rule.id}: target $target is itself rewritten")
            }
        }
        byHost = map
    }

    /** The rule whose hosts contain [name] exactly, ignoring case and a trailing dot. */
    fun ruleFor(name: String): SafeSearchRule? = byHost[normalizeName(name)]

    companion object {
        const val FORMAT_VERSION = 1
        val EMPTY = SafeSearchRules(emptyList())

        private val json = Json { ignoreUnknownKeys = true }

        /** Parses and validates `safesearch.json`. Throws [SafeSearchFormatException]. */
        fun parse(text: String): SafeSearchRules {
            val file =
                try {
                    json.decodeFromString(SafeSearchFile.serializer(), text)
                } catch (e: SerializationException) {
                    fail("Invalid safesearch.json: ${e.message}")
                } catch (e: IllegalArgumentException) {
                    fail("Invalid safesearch.json: ${e.message}")
                }
            if (file.version != FORMAT_VERSION) fail("Unsupported safesearch.json version ${file.version}")
            return SafeSearchRules(file.rules)
        }

        private fun fail(message: String): Nothing = throw SafeSearchFormatException(message)
    }

    @Serializable
    private class SafeSearchFile(
        val version: Int,
        val rules: List<SafeSearchRule>,
    )
}
