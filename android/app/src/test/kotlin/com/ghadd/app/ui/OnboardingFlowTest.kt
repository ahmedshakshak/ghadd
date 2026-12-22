package com.ghadd.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingStep
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.onboarding.stepTag
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h891dp")
class OnboardingFlowTest {
    @get:Rule val compose = createComposeRule()

    private val settings = FakeSettingsStore()
    private val prefs = FakeAppPrefs()
    private val protection = InMemoryProtectionController()
    private val shield = FakeShieldStatus()
    private val language = InMemoryLanguageSetting()
    private var finished = false
    private var vpnAsked = 0
    private var accessibilityOpened = 0
    private var keepRunningOpened = 0

    private fun start(brand: OemBrand = OemBrand.OTHER): OnboardingViewModel {
        val vm = OnboardingViewModel(settings, prefs, protection, shield, language, brand)
        compose.setContent {
            GhaddTheme {
                OnboardingScreen(
                    viewModel = vm,
                    requestVpnPermission = {
                        vpnAsked++
                        vm.onVpnPermissionResult(true)
                    },
                    openAccessibilitySettings = { accessibilityOpened++ },
                    onFinished = { finished = true },
                    onOpenKeepRunning = { keepRunningOpened++ },
                )
            }
        }
        return vm
    }

    private fun click(text: String) {
        val node = compose.onNodeWithText(text)
        // Footer buttons sit outside the scrolling part.
        runCatching { node.performScrollTo() }
        node.performClick()
    }

    private fun assertStep(step: OnboardingStep) = compose.onNodeWithTag(stepTag(step)).assertIsDisplayed()

    @Test
    fun `walks the four screens with the Agree buttons`() {
        val vm = start()
        assertStep(OnboardingStep.WELCOME)
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        click("Women")
        compose.onNodeWithText("Continue").assertIsEnabled()
        click("Continue")
        assertEquals(GenderTarget.WOMEN, settings.state.value?.genderTarget)
        assertStep(OnboardingStep.FILTER)
        compose.onNodeWithText("Step 2 of 4").assertIsDisplayed()
        assertEquals("no prompt before Agree", 0, vpnAsked)
        click("Agree and turn on")
        compose.waitForIdle()
        assertEquals(1, vpnAsked)
        assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
        assertStep(OnboardingStep.SHIELD)
        compose.onNodeWithText("Tap Ghadd").assertIsDisplayed()
        assertEquals("no settings before Agree", 0, accessibilityOpened)
        click("Agree and open settings")
        compose.waitForIdle()
        assertEquals(1, accessibilityOpened)
        shield.setEnabled(true)
        compose.waitForIdle()
        assertStep(OnboardingStep.DONE)
        compose.onNodeWithText("You are protected").assertIsDisplayed()
        compose.onNodeWithText("On, hiding women").assertIsDisplayed()
        click("Go to Home")
        compose.waitForIdle()
        assertTrue(finished)
        assertTrue(prefs.state.value.onboardingCompleted)
    }

    @Test
    fun `not now opens no Android step and done tells the truth`() {
        start()
        click("All people")
        click("Continue")
        click("Not now")
        assertStep(OnboardingStep.SHIELD)
        click("Not now")
        assertStep(OnboardingStep.DONE)
        assertEquals(0, vpnAsked)
        assertEquals(0, accessibilityOpened)
        assertFalse(prefs.state.value.vpnDisclosureAccepted)
        compose.onNodeWithText("Almost there").assertIsDisplayed()
        compose.onNodeWithText("Neither part is on yet.").assertIsDisplayed()
    }

    @Test
    fun `turn on from done shows the shield disclosure again first`() {
        start()
        click("Men")
        click("Continue")
        click("Agree and turn on")
        click("Not now")
        assertStep(OnboardingStep.DONE)
        compose.onNodeWithText("One part is not on yet.").assertIsDisplayed()
        click("Turn on")
        assertStep(OnboardingStep.SHIELD)
        assertEquals(0, accessibilityOpened)
        click("Agree and open settings")
        compose.waitForIdle()
        assertEquals(1, accessibilityOpened)
    }

    @Test
    fun `the top arrow goes back a screen`() {
        start()
        click("Women")
        click("Continue")
        compose.onNodeWithContentDescription("Back").performClick()
        assertStep(OnboardingStep.WELCOME)
    }

    @Test
    fun `the language switch sets English or Arabic`() {
        start()
        compose.onNodeWithText("English").assertIsSelected()
        click("العربية")
        assertEquals(AppLanguage.ARABIC, language.current.value)
    }

    @Test
    fun `brands that close apps get the battery tip on done`() {
        start(OemBrand.SAMSUNG)
        click("Women")
        click("Continue")
        click("Not now")
        click("Not now")
        compose.onNodeWithText("Samsung phones may close Ghadd to save battery.").performScrollTo().assertIsDisplayed()
        click("Keep Ghadd running")
        assertEquals(1, keepRunningOpened)
    }

    private fun scrollOffset(step: OnboardingStep): Float =
        compose
            .onNodeWithTag(stepTag(step))
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun `each screen opens scrolled to the top`() {
        start()
        click("Women")
        click("Continue")
        compose.onNodeWithTag(stepTag(OnboardingStep.FILTER)).performScrollToNode(hasText("There is no PIN", substring = true))
        assertTrue(scrollOffset(OnboardingStep.FILTER) > 0f)
        click("Agree and turn on")
        assertStep(OnboardingStep.SHIELD)
        assertEquals(0f, scrollOffset(OnboardingStep.SHIELD))
    }

    private val slipLine = "A person can show for a moment before the cover appears."
    private val buttonLine = "One tap on the floating pause button pauses the shield for 15 minutes. You can drag it away."

    private fun finishWithShieldOn(choice: String) {
        start()
        click(choice)
        click("Continue")
        click("Not now")
        click("Agree and open settings")
        compose.waitForIdle()
        shield.setEnabled(true)
        compose.waitForIdle()
        assertStep(OnboardingStep.DONE)
    }

    private fun change(transform: (FilterSettings) -> FilterSettings) {
        settings.state.value = transform(settings.state.value!!)
        compose.waitForIdle()
    }

    @Test
    fun `done with the shield on says both lines, each while it is true`() {
        finishWithShieldOn("Women")
        compose.onNodeWithText(slipLine).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(buttonLine).performScrollTo().assertIsDisplayed()
        change { it.copy(safetyCheckFirst = true) }
        compose.onNodeWithText(slipLine).assertDoesNotExist()
        change { it.withPauseButton(false) }
        compose.onNodeWithText(buttonLine).assertDoesNotExist()
    }

    @Test
    fun `done with all people hidden says only the pause button line`() {
        finishWithShieldOn("All people")
        compose.onNodeWithText(slipLine).assertDoesNotExist()
        compose.onNodeWithText(buttonLine).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `done without the shield says neither line`() {
        start()
        click("Women")
        click("Continue")
        click("Not now")
        click("Not now")
        compose.onNodeWithText(slipLine).assertDoesNotExist()
        compose.onNodeWithText(buttonLine).assertDoesNotExist()
    }
}
