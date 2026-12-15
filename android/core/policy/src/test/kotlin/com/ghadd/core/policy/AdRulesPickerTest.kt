package com.ghadd.core.policy

import com.ghadd.core.policy.AdRulesException.Reason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AdRulesPickerTest {
    private val app = 5

    private fun rules(
        version: Int,
        minAppVersion: Int = 2,
    ) = AdRulesTest.BASE
        .replaceFirst("\"version\": 3,", "\"version\": $version,")
        .replaceFirst("\"minAppVersion\": 2,", "\"minAppVersion\": $minAppVersion,")

    @Test
    fun `a newer download wins`() {
        val picked = AdRulesPicker.pick(rules(3), rules(4), app)!!
        assertTrue(picked.downloaded)
        assertEquals(4, picked.rules.version)
    }

    @Test
    fun `the same version prefers the download`() {
        assertTrue(AdRulesPicker.pick(rules(3), rules(3), app)!!.downloaded)
    }

    @Test
    fun `an older download loses to the bundled file`() {
        val picked = AdRulesPicker.pick(rules(6), rules(4), app)!!
        assertFalse(picked.downloaded)
        assertEquals(6, picked.rules.version)
    }

    @Test
    fun `a download for a newer app is skipped`() {
        val rejected = mutableListOf<Pair<Boolean, Reason>>()
        val picked = AdRulesPicker.pick(rules(3), rules(9, minAppVersion = 7), app) { d, e -> rejected += d to e.reason }!!
        assertFalse(picked.downloaded)
        assertEquals(listOf(true to Reason.APP_TOO_OLD), rejected)
    }

    @Test
    fun `a broken download is skipped`() {
        assertFalse(AdRulesPicker.pick(rules(3), "{", app)!!.downloaded)
        assertFalse(AdRulesPicker.pick(rules(3), rules(9).replace("\"closeSymbols\"", "\"closeSymbolz\""), app)!!.downloaded)
    }

    @Test
    fun `no download uses the bundled file, and nothing usable gives null`() {
        assertFalse(AdRulesPicker.pick(rules(3), null, app)!!.downloaded)
        assertTrue(AdRulesPicker.pick(null, rules(3), app)!!.downloaded)
        assertNull(AdRulesPicker.pick("{", null, app))
        assertNull(AdRulesPicker.pick(null, null, app))
    }
}
