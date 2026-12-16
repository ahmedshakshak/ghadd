package com.ghadd.core.blocklist

import com.ghadd.core.model.Distribution
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ManifestTest {
    private fun entry(
        id: String,
        allowedIn: String,
        defaultOn: String = "{}",
        kind: String = "block",
    ) = """
        {"id":"$id","category":"ads","file":"$id.ghbl","count":3,"sha256":"ab","license":"MIT",
         "attribution":"x","kind":"$kind","defaultOn":$defaultOn,"allowedIn":$allowedIn}
        """

    private fun manifest(
        vararg entries: String,
        version: Int = 1,
    ) = """{"formatVersion":$version,"generatedAt":"2026-12-15T00:00:00Z","lists":[${entries.joinToString(",")}]}"""

    private val contractExample =
        """
        {
          "formatVersion": 1,
          "generatedAt": "2026-12-15T00:00:00Z",
          "lists": [
            {
              "id": "hagezi-nsfw", "category": "adult", "file": "hagezi-nsfw.ghbl", "count": 102345,
              "sha256": "abc", "license": "GPL-3.0",
              "attribution": "HaGeZi DNS Blocklists, https://github.com/hagezi/dns-blocklists",
              "kind": "block",
              "defaultOn": { "play": true, "apk": true, "ios": true },
              "allowedIn": ["play", "apk", "ios"]
            }
          ]
        }
        """.trimIndent()

    @Test
    fun `parses the contract example`() {
        val list = Manifest.parse(contractExample).lists.single()
        assertEquals("hagezi-nsfw", list.id)
        assertEquals(ListKind.BLOCK, list.kind)
        assertEquals(102345L, list.count)
        assertTrue(list.isDefaultOn(Distribution.PLAY))
    }

    @Test
    fun `listsFor returns only lists allowed in the build`() {
        val m =
            Manifest.parse(
                manifest(
                    entry("safe", """["play","apk"]"""),
                    entry("ads", """["apk"]"""),
                    entry("allow", """["play","apk"]""", kind = "allow"),
                ),
            )
        assertEquals(listOf("safe", "allow"), m.listsFor(Distribution.PLAY).map { it.id })
        assertEquals(listOf("safe", "ads", "allow"), m.listsFor(Distribution.APK).map { it.id })
        assertEquals(emptyList<ManifestList>(), m.listsFor(Distribution.IOS))
    }

    @Test
    fun `parses all three kinds`() {
        val m =
            Manifest.parse(
                manifest(
                    entry("a", """["play"]"""),
                    entry("b", """["play"]""", kind = "allow"),
                    entry("c", """["play"]""", defaultOn = """{"play":true}""", kind = "observe"),
                ),
            )
        assertEquals(listOf(ListKind.BLOCK, ListKind.ALLOW, ListKind.OBSERVE), m.lists.map { it.kind })
        assertTrue(m.lists[2].isDefaultOn(Distribution.PLAY))
    }

    @Test
    fun `rejects an unknown kind`() {
        assertThrows(GhblFormatException::class.java) { Manifest.parse(manifest(entry("a", """["play"]""", kind = "warn"))) }
    }

    @Test
    fun `loading a list not allowed in the build is a hard error`() {
        val m = Manifest.parse(manifest(entry("ads", """["apk"]""")))
        assertEquals("ads", m.requireAllowed("ads", Distribution.APK).id)
        val e = assertThrows(GhblFormatException::class.java) { m.requireAllowed("ads", Distribution.PLAY) }
        assertTrue(e.message!!.contains("not allowed"))
    }

    @Test
    fun `unknown list is an error`() {
        val m = Manifest.parse(manifest(entry("a", """["play"]""")))
        assertThrows(GhblFormatException::class.java) { m.requireAllowed("b", Distribution.PLAY) }
    }

    @Test
    fun `default on in a build that is not allowed is rejected`() {
        val bad = manifest(entry("ads", """["apk"]""", defaultOn = """{"play":true,"apk":true}"""))
        assertThrows(GhblFormatException::class.java) { Manifest.parse(bad) }
    }

    @Test
    fun `rejects unknown format version and malformed json`() {
        assertThrows(GhblFormatException::class.java) { Manifest.parse(manifest(version = 2)) }
        assertThrows(GhblFormatException::class.java) { Manifest.parse("{") }
    }

    private fun withExtras(extras: String) =
        """{"formatVersion":1,"generatedAt":"x","lists":[${entry("a", """["play"]""")}],"extras":$extras}"""

    @Test
    fun `manifests without extras still parse`() {
        assertEquals(emptyList<ManifestExtra>(), Manifest.parse(contractExample).extras)
        assertEquals(null, Manifest.parse(contractExample).extra(ManifestExtra.AD_RULES))
    }

    @Test
    fun `parses extras and finds them by id`() {
        val m =
            Manifest.parse(
                withExtras(
                    """[{"id":"safesearch","file":"safesearch.json","sha256":"aa"},
                        {"id":"ad-rules","file":"ad_rules.json","sha256":"bb"},
                        {"id":"future","file":"future.bin","sha256":"cc"}]""",
                ),
            )
        assertEquals("ad_rules.json", m.extra(ManifestExtra.AD_RULES)?.file)
        assertEquals("aa", m.extra(ManifestExtra.SAFE_SEARCH)?.sha256)
        assertEquals(3, m.extras.size)
    }

    @Test
    fun `rejects unsafe or clashing file names`() {
        for (extras in listOf(
            """[{"id":"x","file":"../x.json","sha256":"aa"}]""",
            """[{"id":"x","file":"sub/x.json","sha256":"aa"}]""",
            """[{"id":"x","file":"..","sha256":"aa"}]""",
            """[{"id":"x","file":"manifest.json","sha256":"aa"}]""",
            """[{"id":"x","file":"a.ghbl","sha256":"aa"}]""",
            """[{"id":"x","file":"x.json","sha256":"aa"},{"id":"x","file":"y.json","sha256":"aa"}]""",
            """[{"id":"x","file":"x.json","sha256":"aa"},{"id":"y","file":"x.json","sha256":"aa"}]""",
        )) {
            assertThrows(GhblFormatException::class.java, { Manifest.parse(withExtras(extras)) }, extras)
        }
        val badList = """{"formatVersion":1,"generatedAt":"x","lists":[${entry("a", """["play"]""").replace("a.ghbl", "../a.ghbl")}]}"""
        assertThrows(GhblFormatException::class.java) { Manifest.parse(badList) }
    }

    // Review 2026-12-16: a list named manifest.json overwrote the manifest in the set and turned every list off.
    @Test
    fun `a list cannot take a reserved file name`() {
        for (name in listOf("manifest.json", "CURRENT", "safesearch.json", "ad_rules.json")) {
            val list = """{"formatVersion":1,"generatedAt":"x","lists":[${entry("a", """["play"]""").replace("a.ghbl", name)}]}"""
            assertThrows(GhblFormatException::class.java, { Manifest.parse(list) }, name)
        }
    }

    @Test
    fun `an extra takes a reserved name only when it is its own`() {
        for (extras in listOf(
            """[{"id":"x","file":"CURRENT","sha256":"aa"}]""",
            """[{"id":"future","file":"safesearch.json","sha256":"aa"}]""",
            """[{"id":"safesearch","file":"ad_rules.json","sha256":"aa"}]""",
        )) {
            assertThrows(GhblFormatException::class.java, { Manifest.parse(withExtras(extras)) }, extras)
        }
    }
}
