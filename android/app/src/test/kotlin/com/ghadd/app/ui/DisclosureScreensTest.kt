package com.ghadd.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.AppPrefsState
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.disclosureTag
import com.ghadd.app.ui.home.FILTER_ROW_TAG
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.home.SHIELD_ROW_TAG
import com.ghadd.app.ui.keeprunning.KeepRunningScreen
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Home and Keep running never open a system prompt before its disclosure (decision 0040). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class DisclosureScreensTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private var vpnPrompts = 0
    private var accessibilityOpens = 0

    private fun show(content: @Composable () -> Unit) = compose.setContent { GhaddTheme { content() } }

    private fun click(text: String) {
        val node = compose.onNodeWithText(text)
        runCatching { node.performScrollTo() }
        node.performClick()
    }

    /** The button with [text] inside the row with [tag]. */
    private fun clickIn(
        tag: String,
        text: String,
    ) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag))).performScrollTo().performClick()

    private fun disclosure(d: Disclosure) = compose.onNodeWithTag(disclosureTag(d))

    private fun showHome(prefs: FakeAppPrefs) {
        val vm =
            HomeViewModel(
                FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)),
                InMemoryProtectionController(VpnState.STOPPED),
                FakeShieldStatus(false),
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                prefs,
            )
        show {
            HomeScreen(
                vm,
                HomeNavigation(),
                askVpnPermission = { vpnPrompts++ },
                openAccessibilitySettings = { accessibilityOpens++ },
            )
        }
    }

    @Test
    fun `home turn on shows the vpn disclosure first and not now asks nothing`() {
        val prefs = FakeAppPrefs()
        showHome(prefs)
        clickIn(FILTER_ROW_TAG, "Turn on")
        disclosure(Disclosure.VPN).assertIsDisplayed()
        compose.onNodeWithText("Block harmful sites").assertIsDisplayed()
        assertEquals(0, vpnPrompts)
        click("Not now")
        compose.onNodeWithText("Something needs attention").assertIsDisplayed()
        assertEquals(0, vpnPrompts)
        assertFalse(prefs.state.value.vpnDisclosureAccepted)
    }

    @Test
    fun `home turn on asks for the vpn only after agree, then directly`() {
        val prefs = FakeAppPrefs()
        showHome(prefs)
        clickIn(FILTER_ROW_TAG, "Turn on")
        click("Agree and turn on")
        compose.waitForIdle()
        assertEquals(1, vpnPrompts)
        assertTrue(prefs.state.value.vpnDisclosureAccepted)
        clickIn(FILTER_ROW_TAG, "Turn on")
        compose.waitForIdle()
        disclosure(Disclosure.VPN).assertDoesNotExist()
        assertEquals(2, vpnPrompts)
        assertEquals(0, accessibilityOpens)
    }

    @Test
    fun `home shield turn on shows the shield disclosure first`() {
        val prefs = FakeAppPrefs(AppPrefsState(vpnDisclosureAccepted = true))
        showHome(prefs)
        clickIn(SHIELD_ROW_TAG, "Turn on")
        disclosure(Disclosure.SHIELD).assertIsDisplayed()
        compose.onNodeWithText("Tap Allow").assertIsDisplayed()
        assertEquals(0, accessibilityOpens)
        click("Agree and open settings")
        compose.waitForIdle()
        assertEquals(1, accessibilityOpens)
        assertTrue(prefs.state.value.shieldDisclosureAccepted)
        assertEquals(0, vpnPrompts)
    }

    @Test
    fun `keep running shows the shield disclosure before accessibility settings`() {
        val prefs = FakeAppPrefs()
        val vm = KeepRunningViewModel({ true }, OemBrand.OTHER, prefs)
        show { KeepRunningScreen(vm, onBack = {}, openAccessibilitySettings = { accessibilityOpens++ }) }
        click("Accessibility settings")
        disclosure(Disclosure.SHIELD).assertIsDisplayed()
        click("Not now")
        assertEquals(0, accessibilityOpens)
        click("Accessibility settings")
        click("Agree and open settings")
        compose.waitForIdle()
        assertEquals(1, accessibilityOpens)
    }
}
