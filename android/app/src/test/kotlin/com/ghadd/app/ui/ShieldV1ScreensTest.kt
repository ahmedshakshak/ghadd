package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.DiagnosticsSource
import com.ghadd.app.shield.InMemoryWrongCoverLog
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.about.AboutScreen
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.diagnostics.DiagnosticsScreen
import com.ghadd.app.ui.diagnostics.DiagnosticsViewModel
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.keeprunning.KeepRunningScreen
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.MetricSummary
import com.ghadd.feature.shield.ShieldMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class ShieldV1ScreensTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val wrongCovers = InMemoryWrongCoverLog()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) =
        compose.setContent { GhaddTheme { content() } }

    private fun text(
        value: String,
        substring: Boolean = false,
    ) = compose.onNodeWithText(value, substring = substring)

    @Test
    fun `a wrong cover is counted for the last app, and ignoring the app stays one tap away`() {
        val shield = FakeShieldStatus(true).apply { last.value = "com.example.bank" }
        val vm =
            HomeViewModel(
                settings,
                InMemoryProtectionController(VpnState.RUNNING),
                shield,
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(),
                wrongCovers,
            )
        show { HomeScreen(vm, HomeNavigation()) }
        compose.onNodeWithContentDescription("Wrong cover in Bank?").performScrollTo().performClick()
        assertEquals(mapOf("com.example.bank" to 1), wrongCovers.counts.value)
        text("Noted on this phone only", substring = true).assertIsDisplayed()
        text("Let the shield ignore Bank").performScrollTo().performClick()
        assertEquals(setOf("com.example.bank"), settings.state.value?.shieldAllowlist)
        text("Noted on this phone only", substring = true).assertDoesNotExist()
    }

    @Test
    fun `diagnostics show percentiles against budgets and the wrong-cover counts`() {
        val metrics =
            listOf(
                MetricSummary(ShieldMetric.COVER_FIRST, 3, 10, 30),
                MetricSummary(ShieldMetric.COVER_AFTER_CHECK, 12, 180, 450),
                MetricSummary(ShieldMetric.CAPTURE_TO_RESULT, 0, null, null),
                MetricSummary(ShieldMetric.STAGE_DETECTOR, 4, 70, 95),
            )
        wrongCovers.record("com.example.bank")
        wrongCovers.record("com.example.bank")
        wrongCovers.record("com.gone.app")
        val vm = DiagnosticsViewModel(DiagnosticsSource { metrics }, wrongCovers, FakeInstalledApps(SampleData.apps), settings)
        show { DiagnosticsScreen(vm, onBack = {}) }
        text("p50: 180 ms. p95: 450 ms. Samples: 12.").assertIsDisplayed()
        text("Budget: p95 up to 400 ms. Over budget.").assertIsDisplayed()
        text("Budget: p95 up to 100 ms. Within budget.").assertIsDisplayed()
        text("p50: none. p95: none. Samples: 0.").assertIsDisplayed()
        text("Person detector").performScrollTo().assertIsDisplayed()
        text("p50: 70 ms. p95: 95 ms. Samples: 4.").assertIsDisplayed()
        text("Bank: 2").performScrollTo().assertIsDisplayed()
        text("com.gone.app: 1").performScrollTo().assertIsDisplayed()
        text("Clear the counts").performScrollTo().performClick()
        text("None yet.").assertIsDisplayed()
    }

    /** Phone review 2026-12-16, item 2a (decision 0044). */
    @Test
    fun `diagnostics switch the shield's developer view on and off`() {
        val vm = DiagnosticsViewModel(DiagnosticsSource { emptyList() }, wrongCovers, FakeInstalledApps(SampleData.apps), settings)
        show { DiagnosticsScreen(vm, onBack = {}) }
        assertEquals(false, settings.state.value?.showDetections)
        text("Show detections").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value?.showDetections)
        text("Show detections").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value?.showDetections)
    }

    @Test
    fun `a long press on the version opens diagnostics`() {
        var opened = false
        val vm = AboutViewModel(FakeListCatalog(SampleData.manifest()), Distribution.PLAY, false)
        show { AboutScreen(vm, onBack = {}, onOpenDiagnostics = { opened = true }) }
        text("Version", substring = true).performClick()
        assertTrue(!opened)
        text("Version", substring = true).performTouchInput { longClick() }
        assertTrue(opened)
    }

    @Test
    fun `settings lead to keep Ghadd running`() {
        var opened = false
        val vm = SettingsViewModel(settings)
        show { SettingsScreen(vm, SettingsNavigation(keepRunning = { opened = true })) }
        text("Keep Ghadd running").performScrollTo().performClick()
        assertTrue(opened)
    }

    @Test
    fun `keep running shows the battery step and the maker's steps`() {
        val vm = KeepRunningViewModel({ false }, OemBrand.SAMSUNG, FakeAppPrefs())
        show { KeepRunningScreen(vm, onBack = {}) }
        text("Site filter: always-on VPN").assertIsDisplayed()
        text("Open VPN settings").performScrollTo().assertIsDisplayed()
        text("Android may stop Ghadd to save battery.").performScrollTo().assertIsDisplayed()
        text("Open battery optimization").performScrollTo().assertIsDisplayed()
        text("Steps for Samsung phones").performScrollTo().assertIsDisplayed()
        text("Add Ghadd to Never sleeping apps.").performScrollTo().assertIsDisplayed()
        text("More help on dontkillmyapp.com").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `keep running on an unknown phone with no battery limit`() {
        val vm = KeepRunningViewModel({ true }, OemBrand.OTHER, FakeAppPrefs())
        show { KeepRunningScreen(vm, onBack = {}) }
        text("Android does not limit Ghadd's battery use.").performScrollTo().assertIsDisplayed()
        text("Open battery optimization").assertDoesNotExist()
        text("Steps for your phone").performScrollTo().assertIsDisplayed()
    }
}
