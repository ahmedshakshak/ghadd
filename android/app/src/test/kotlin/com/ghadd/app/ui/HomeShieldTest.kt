package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class HomeShieldTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val shield = FakeShieldStatus(true)

    private fun show() {
        val vm =
            HomeViewModel(
                settings,
                InMemoryProtectionController(VpnState.RUNNING),
                shield,
                FakeListCatalog(SampleData.manifest()),
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(),
            )
        compose.setContent { GhaddTheme(dynamicColor = false) { HomeScreen(vm, onOpenSettings = {}) } }
    }

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    @Test
    fun `pause for an hour, then resume`() {
        show()
        compose.onNodeWithText("only you can switch off an accessibility service", substring = true).assertIsDisplayed()
        click("Pause shield")
        click("For 1 hour")
        compose.onNodeWithText("Paused until", substring = true).assertIsDisplayed()
        click("Resume shield")
        assertEquals(FakeShieldStatus.RUNNING, shield.current.value)
        compose.onNodeWithText("Pause shield").assertIsDisplayed()
    }

    @Test
    fun `pause until resumed says so`() {
        show()
        click("Pause shield")
        click("Until I resume")
        compose.onNodeWithText("Paused until you resume").assertIsDisplayed()
    }

    @Test
    fun `allow the last app and undo`() {
        shield.last.value = "com.example.bank"
        show()
        click("Let the shield ignore Bank")
        compose.onNodeWithText("The shield ignores Bank.").assertIsDisplayed()
        assertEquals(setOf("com.example.bank"), settings.state.value?.shieldAllowlist)
        click("Undo")
        compose.onNodeWithText("Let the shield ignore Bank").assertIsDisplayed()
    }

    @Test
    fun `missing models get a card and no pause when the shield is off`() {
        shield.current.value = ShieldState.ModelsMissing
        show()
        compose.onNodeWithText("Shield needs its detection models").assertIsDisplayed()
        compose.onNodeWithText("Needs detection models").assertIsDisplayed()
        shield.setEnabled(false)
        compose.waitForIdle()
        compose.onNodeWithText("Pause shield").assertDoesNotExist()
        compose.onNodeWithText("The shield is off. Turn it on in Accessibility settings.").assertIsDisplayed()
    }
}
