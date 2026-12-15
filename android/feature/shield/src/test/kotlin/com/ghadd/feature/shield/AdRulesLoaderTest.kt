package com.ghadd.feature.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class AdRulesLoaderTest {
    private val asset = File("src/main/assets/ad_rules.json").readText()
    private val warnings = ArrayList<String>()

    private fun rules(
        version: Int,
        minAppVersion: Int = 1,
    ): String =
        asset
            .replaceFirst(Regex("\"version\":\\s*\\d+"), "\"version\": $version")
            .replaceFirst(Regex("\"minAppVersion\":\\s*\\d+"), "\"minAppVersion\": $minAppVersion")

    private fun load(vararg texts: String?) =
        AdRulesLoader.load(
            texts.map { text ->
                AdRulesProvider {
                    text
                }
            },
            appVersionCode = 5,
        ) { m, _ -> warnings.add(m) }

    @Test
    fun `the asset alone is used`() {
        assertEquals(1, load(null, rules(1))?.version)
        assertTrue(warnings.isEmpty())
    }

    @Test
    fun `a newer download wins over the asset`() {
        assertEquals(7, load(rules(7), rules(1))?.version)
    }

    @Test
    fun `a download for a newer app falls back to the asset`() {
        assertEquals(1, load(rules(7, minAppVersion = 9), rules(1))?.version)
        assertTrue(warnings.single().contains("APP_TOO_OLD"))
    }

    @Test
    fun `a broken download falls back to the asset`() {
        assertEquals(1, load("{ not json", rules(1))?.version)
        assertTrue(warnings.single().contains("MALFORMED"))
    }

    @Test
    fun `a stale download loses to a newer asset, and ties go to the download`() {
        assertEquals(3, load(rules(2), rules(3))?.version)
        assertEquals(2, load(rules(3, minAppVersion = 2), rules(3))?.minAppVersion)
    }

    @Test
    fun `no usable source means no rules`() {
        val failing = AdRulesProvider { throw IOException("gone") }
        assertNull(AdRulesLoader.load(listOf(failing), 5) { m, _ -> warnings.add(m) })
        assertEquals(2, warnings.size)
    }
}
