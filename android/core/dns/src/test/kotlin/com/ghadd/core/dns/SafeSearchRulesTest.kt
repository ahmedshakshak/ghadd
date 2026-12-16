package com.ghadd.core.dns

import com.ghadd.core.model.YouTubeRestriction.MODERATE
import com.ghadd.core.model.YouTubeRestriction.STRICT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class SafeSearchRulesTest {
    private val rules = TestData.safeSearch

    @Test
    fun `loads the fixture compiled from safesearch yaml`() {
        assertEquals(listOf("google", "youtube", "bing", "duckduckgo"), rules.rules.map { it.id })
        assertEquals(374, rules.ruleFor("google.com")!!.hosts.size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["www.google.com", "google.com", "www.google.co.uk", "google.cat", "WWW.Google.COM."])
    fun `rewrites every Google search domain to forcesafesearch`(host: String) {
        assertEquals("forcesafesearch.google.com", rules.ruleFor(host)!!.targetFor(STRICT))
    }

    @Test
    fun `YouTube is moderate by default and strict on request`() {
        val rule = rules.ruleFor("m.youtube.com")!!
        assertEquals("restrictmoderate.youtube.com", rule.targetFor(MODERATE))
        assertEquals("restrict.youtube.com", rule.targetFor(STRICT))
    }

    @Test
    fun `Bing and DuckDuckGo have one target`() {
        assertEquals("strict.bing.com", rules.ruleFor("www.bing.com")!!.targetFor(STRICT))
        assertEquals("safe.duckduckgo.com", rules.ruleFor("duckduckgo.com")!!.targetFor(MODERATE))
    }

    @ParameterizedTest
    @ValueSource(strings = ["youtube.com", "youtu.be", "images.google.com", "forcesafesearch.google.com", "google.com.evil.net", ""])
    fun `matches hosts exactly`(host: String) = assertNull(rules.ruleFor(host))

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"version":2,"rules":[]}""",
            """{"version":1}""",
            """{"version":1,"rules":[{"id":"a","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","hosts":[]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","hosts":["a.com"]},{"id":"a","target":"u.com","hosts":["b.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","hosts":["a.com"]},{"id":"b","target":"u.com","hosts":["A.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","hosts":["a.com"]},{"id":"b","target":"a.com","hosts":["b.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","strictTarget":"","hosts":["a.com"]}]}""",
            """not json""",
            // Targets are encoded into answers; a bad one crashed the tunnel (review 2026-12-16).
            """{"version":1,"rules":[{"id":"a","target":"forcesafesearch..google.com","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"t.com","strictTarget":"bad name.com","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx.com","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"bücher.de","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":"-t.com","hosts":["a.com"]}]}""",
            """{"version":1,"rules":[{"id":"a","target":".","hosts":["a.com"]}]}""",
        ],
    )
    fun `rejects files that break the contract`(text: String) {
        assertThrows<SafeSearchFormatException> { SafeSearchRules.parse(text) }
    }

    @Test
    fun `accepts targets with a trailing dot, digits and hyphens`() {
        val parsed = SafeSearchRules.parse("""{"version":1,"rules":[{"id":"a","target":"safe-1.Example.com.","hosts":["a.com"]}]}""")
        assertEquals("safe-1.Example.com.", parsed.ruleFor("a.com")!!.target)
    }

    @Test
    fun `ignores unknown keys`() {
        val parsed = SafeSearchRules.parse("""{"version":1,"note":"x","rules":[{"id":"a","target":"t.com","hosts":["a.com"],"extra":1}]}""")
        assertEquals("t.com", parsed.ruleFor("a.com")!!.target)
    }
}
