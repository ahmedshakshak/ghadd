package com.ghadd.app.ui.guide

import android.app.Application
import android.provider.Settings
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.AppPrefsState
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.OemBrand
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
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Decision 0052: a short guide before Android settings open, then "Open settings". */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class SettingsGuideSheetTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val opened = mutableListOf<SystemScreen>()
    private val samsung = PhoneInfo("samsung", "samsung", 34, "play")
    private val pixelApk = PhoneInfo("Google", "google", 34, "apk")

    private fun host(
        phone: PhoneInfo,
        darkTheme: Boolean = false,
        content: @Composable () -> Unit,
    ) = compose.setContent {
        GhaddTheme(darkTheme = darkTheme) { SettingsGuideHost(phone, open = { opened += it }, content = content) }
    }

    /** A button that asks for [topic]'s settings page, as a screen does. */
    @Composable
    private fun Trigger(topic: GuideTopic) {
        val open = rememberSettingsOpener(topic)
        TextButton(onClick = open) { Text("Go") }
    }

    private fun sheet() = compose.onNodeWithTag(SETTINGS_GUIDE_TAG)

    private fun inSheet(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(SETTINGS_GUIDE_TAG)))

    private fun top(text: String) = inSheet(text).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun `samsung accessibility guide shows the steps in order, then opens settings and closes`() {
        host(samsung) { Trigger(GuideTopic.ACCESSIBILITY) }
        compose.onNodeWithText("Go").performClick()
        sheet().assertIsDisplayed()
        inSheet("Turn on the screen shield").assertIsDisplayed()
        val steps = listOf("Tap Installed apps", "Tap Ghadd", "Switch it on", "Tap Allow")
        steps.forEach { inSheet(it).assertIsDisplayed() }
        assertEquals(steps.map { top(it) }.sorted(), steps.map { top(it) })
        inSheet("Is the switch grey, with Restricted setting?").assertDoesNotExist()
        assertTrue(opened.isEmpty())
        inSheet("Open settings").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.ACCESSIBILITY), opened)
        sheet().assertDoesNotExist()
    }

    @Test
    fun `not now closes the guide and opens nothing`() {
        host(samsung) { Trigger(GuideTopic.ACCESSIBILITY) }
        compose.onNodeWithText("Go").performClick()
        inSheet("Not now").performScrollTo().performClick()
        compose.waitForIdle()
        sheet().assertDoesNotExist()
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `the guide shows again each time`() {
        host(samsung) { Trigger(GuideTopic.ACCESSIBILITY) }
        compose.onNodeWithText("Go").performClick()
        inSheet("Not now").performScrollTo().performClick()
        compose.onNodeWithText("Go").performClick()
        sheet().assertIsDisplayed()
    }

    @Test
    fun `apk build on android 13 and later adds the restricted setting help with app info`() {
        host(pixelApk, darkTheme = true) { Trigger(GuideTopic.ACCESSIBILITY) }
        compose.onNodeWithText("Go").performClick()
        inSheet("Tap Ghadd under Downloaded apps").assertIsDisplayed()
        inSheet("Turn on Use Ghadd").assertIsDisplayed()
        inSheet("Is the switch grey, with Restricted setting?").performScrollTo().assertIsDisplayed()
        inSheet("Choose Allow restricted settings, then switch Ghadd on").performScrollTo().assertIsDisplayed()
        inSheet("Open App info").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.APP_INFO), opened)
        sheet().assertDoesNotExist()
    }

    @Test
    fun `without a host the page opens at once, with no guide`() {
        compose.setContent { GhaddTheme { Trigger(GuideTopic.ACCESSIBILITY) } }
        compose.onNodeWithText("Go").performClick()
        compose.waitForIdle()
        sheet().assertDoesNotExist()
        val started = shadowOf(ApplicationProvider.getApplicationContext<Application>()).nextStartedActivity
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, started.action)
    }

    private fun homeViewModel(
        shield: FakeShieldStatus,
        protection: InMemoryProtectionController,
    ) = HomeViewModel(
        FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)),
        protection,
        shield,
        FakeSystemEnvironment(),
        FakeInstalledApps(SampleData.apps),
        FakeAppPrefs(AppPrefsState(vpnDisclosureAccepted = true, shieldDisclosureAccepted = true, filterSetUp = true, shieldSetUp = true)),
    )

    @Test
    fun `home turn it back on shows the guide before accessibility settings`() {
        val shield = FakeShieldStatus(true)
        val protection = InMemoryProtectionController(VpnState.RUNNING)
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3))
        val vm = homeViewModel(shield, protection)
        shield.setEnabled(false)
        host(samsung) { HomeScreen(vm, HomeNavigation(), askVpnPermission = {}) }
        compose.onNode(hasText("Turn it back on") and hasAnyAncestor(hasTestTag(SHIELD_ROW_TAG))).performClick()
        compose.waitForIdle()
        inSheet("Tap Installed apps").assertIsDisplayed()
        assertTrue(opened.isEmpty())
        inSheet("Open settings").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.ACCESSIBILITY), opened)
    }

    @Test
    fun `home private dns fix shows the samsung steps`() {
        val protection = InMemoryProtectionController(VpnState.RUNNING)
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3, privateDnsHostname = "dns.example"))
        val vm = homeViewModel(FakeShieldStatus(true), protection)
        host(samsung) { HomeScreen(vm, HomeNavigation(), askVpnPermission = {}) }
        compose.onNode(hasText("Open the setting") and hasAnyAncestor(hasTestTag(FILTER_ROW_TAG))).performClick()
        compose.waitForIdle()
        val steps = listOf("Tap More connection settings", "Tap Private DNS", "Choose Automatic", "Tap Save")
        steps.forEach { inSheet(it).assertIsDisplayed() }
        inSheet("Open settings").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.NETWORK), opened)
    }

    @Test
    fun `keep running battery on samsung opens app info after the guide`() {
        val vm = KeepRunningViewModel({ false }, OemBrand.SAMSUNG, FakeAppPrefs())
        host(samsung) { KeepRunningScreen(vm, onBack = {}) }
        compose.onNodeWithText("Open battery optimization").performScrollTo().performClick()
        compose.waitForIdle()
        inSheet("Remove battery limits").assertIsDisplayed()
        inSheet("Tap Battery").assertIsDisplayed()
        inSheet("Choose Unrestricted").assertIsDisplayed()
        inSheet("Open settings").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.APP_INFO), opened)
    }

    @Test
    fun `keep running always-on vpn shows the gear step`() {
        val vm = KeepRunningViewModel({ true }, OemBrand.OTHER, FakeAppPrefs())
        host(pixelApk) { KeepRunningScreen(vm, onBack = {}) }
        compose.onNodeWithText("Open VPN settings").performScrollTo().performClick()
        compose.waitForIdle()
        inSheet("Tap the gear next to Ghadd").assertIsDisplayed()
        inSheet("Turn on Always-on VPN").assertIsDisplayed()
        inSheet("Open settings").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf(SystemScreen.VPN), opened)
    }
}
