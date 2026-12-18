package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.settings.RESET_CONFIRM_TAG
import com.ghadd.app.ui.settings.RESET_FILTER_TAG
import com.ghadd.app.ui.settings.RESET_LISTS_TAG
import com.ghadd.app.ui.settings.RESET_SHIELD_TAG
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0054: Reset screen shield settings and Reset site filter settings, each on its own. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class ResetSettingsTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val custom =
        FilterSettings(
            genderTarget = GenderTarget.MEN,
            shieldMode = ShieldMode.BLUR,
            hideSensitivity = 0.80f,
            hideSensitivityChosen = true,
            coverAds = false,
            safetyCheckFirst = true,
            shieldAllowlist = setOf("com.example.bank"),
            youTubeRestriction = YouTubeRestriction.STRICT,
            listOverrides = mapOf("hagezi-pro" to true),
            dnsServer = "https://dns.example.com/dns-query",
            recordActivity = false,
            filterBypassApps = setOf("com.example.car"),
            allowedDomains = setOf("example.org"),
        )
    private val settings = FakeSettingsStore(custom)
    private val shield = FakeShieldStatus(ShieldState.PausedByUser(null))

    private fun open(tag: String) {
        val vm = SettingsViewModel(settings, shield = shield)
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun reset(clearLists: Boolean) {
        compose.onNodeWithTag(RESET_LISTS_TAG).assertIsOff()
        if (clearLists) compose.onNodeWithTag(RESET_LISTS_TAG).performClick().assertIsOn()
        compose.onNodeWithTag(RESET_CONFIRM_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `reset screen shield restores its defaults, keeps the lists and the pause`() {
        open(RESET_SHIELD_TAG)
        compose.onNodeWithText("Reset screen shield settings?").assertIsDisplayed()
        compose.onNodeWithText("Also clear my lists").assertIsDisplayed()
        reset(clearLists = false)
        assertEquals(custom.resetShield(clearLists = false), settings.state.value)
        assertEquals(setOf("com.example.bank"), settings.state.value!!.shieldAllowlist)
        assertEquals(ShieldState.PausedByUser(null), shield.current.value)
        compose.onNodeWithText("Reset screen shield settings?").assertDoesNotExist()
    }

    @Test
    fun `reset screen shield with the lists empties apps the shield ignores, not the filter's`() {
        open(RESET_SHIELD_TAG)
        reset(clearLists = true)
        val s = settings.state.value!!
        assertEquals(custom.resetShield(clearLists = true), s)
        assertEquals(emptySet<String>(), s.shieldAllowlist)
        assertEquals(setOf("com.example.car"), s.filterBypassApps)
        assertEquals(YouTubeRestriction.STRICT, s.youTubeRestriction)
    }

    @Test
    fun `reset site filter restores its defaults and leaves the shield alone`() {
        open(RESET_FILTER_TAG)
        compose.onNodeWithText("Reset site filter settings?").assertIsDisplayed()
        reset(clearLists = false)
        val s = settings.state.value!!
        assertEquals(custom.resetSiteFilter(clearLists = false), s)
        assertEquals(ShieldMode.BLUR, s.shieldMode)
        assertEquals(setOf("example.org"), s.allowedDomains)
    }

    @Test
    fun `reset site filter with the lists empties its ignored apps and always-allowed sites`() {
        open(RESET_FILTER_TAG)
        reset(clearLists = true)
        val s = settings.state.value!!
        assertEquals(custom.resetSiteFilter(clearLists = true), s)
        assertEquals(emptySet<String>(), s.filterBypassApps)
        assertEquals(emptySet<String>(), s.allowedDomains)
        assertEquals(setOf("com.example.bank"), s.shieldAllowlist)
    }

    @Test
    fun `cancel changes nothing`() {
        open(RESET_SHIELD_TAG)
        compose.onNodeWithTag(RESET_LISTS_TAG).performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(custom, settings.state.value)
        compose.onNodeWithText("Reset screen shield settings?").assertDoesNotExist()
        // The next dialog starts with the box unchecked again.
        compose.onNodeWithTag(RESET_FILTER_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(RESET_LISTS_TAG).assertIsOff()
        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()
        assertEquals(custom, settings.state.value)
    }
}
