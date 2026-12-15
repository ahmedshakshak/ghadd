package com.ghadd.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasText
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingStep
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.onboarding.stepTag
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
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
    private var finished = false
    private var accessibilityOpened = 0

    private fun start(): OnboardingViewModel {
        val vm = OnboardingViewModel(settings, prefs, protection, shield)
        compose.setContent {
            GhaddTheme(dynamicColor = false) {
                OnboardingScreen(
                    viewModel = vm,
                    requestVpnPermission = { vm.onVpnPermissionResult(true) },
                    openAccessibilitySettings = { accessibilityOpened++ },
                    onFinished = { finished = true },
                )
            }
        }
        return vm
    }

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    private fun assertStep(step: OnboardingStep) = compose.onNodeWithTag(stepTag(step)).assertIsDisplayed()

    @Test
    fun `walks through every step with the Agree buttons`() {
        val vm = start()
        assertStep(OnboardingStep.WELCOME)
        click("Continue")
        assertStep(OnboardingStep.VPN_DISCLOSURE)
        compose.onNodeWithText("Agree").assertIsDisplayed()
        click("Agree")
        assertStep(OnboardingStep.SHIELD_DISCLOSURE)
        compose.onNodeWithText("The shield never taps, types or acts for you.", substring = true).assertIsDisplayed()
        click("Agree")
        assertStep(OnboardingStep.TARGET)
        compose.onNodeWithText("Continue").assertIsNotEnabled()
        click("Women")
        compose.onNodeWithText("Continue").assertIsEnabled()
        click("Continue")
        assertStep(OnboardingStep.VPN_START)
        assertEquals(GenderTarget.WOMEN, settings.state.value?.genderTarget)
        click("Start the filter")
        assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
        assertStep(OnboardingStep.SHIELD_ENABLE)
        click("Accessibility settings")
        assertEquals(1, accessibilityOpened)
        shield.enabled.value = true
        compose.waitForIdle()
        assertStep(OnboardingStep.DONE)
        click("Open Ghadd")
        compose.waitForIdle()
        assertTrue(finished)
        assertTrue(prefs.state.value.onboardingCompleted)
    }

    @Test
    fun `Not now skips the feature and Back returns`() {
        start()
        click("Continue")
        click("Not now")
        assertStep(OnboardingStep.SHIELD_DISCLOSURE)
        click("Not now")
        assertStep(OnboardingStep.TARGET)
        click("Back")
        assertStep(OnboardingStep.SHIELD_DISCLOSURE)
        click("Back")
        assertStep(OnboardingStep.VPN_DISCLOSURE)
        assertTrue(!prefs.state.value.vpnDisclosureAccepted)
    }

    @Test
    fun `shield step shows the restricted-setting hint and a skip`() {
        start()
        click("Continue")
        click("Agree")
        click("Agree")
        click("All people, with no gender check")
        click("Continue")
        click("Skip for now")
        assertStep(OnboardingStep.SHIELD_ENABLE)
        compose.onNodeWithText("Restricted setting", substring = true).assertIsDisplayed()
        click("Skip for now")
        assertStep(OnboardingStep.DONE)
    }

    private fun scrollOffset(step: OnboardingStep): Float =
        compose
            .onNodeWithTag(stepTag(step))
            .fetchSemanticsNode()
            .config[SemanticsProperties.VerticalScrollAxisRange]
            .value()

    @Test
    @Config(qualifiers = "w320dp-h480dp")
    fun `each step opens scrolled to the top`() {
        start()
        click("Continue")
        compose.onNodeWithTag(stepTag(OnboardingStep.VPN_DISCLOSURE)).performScrollToNode(hasText("There is no PIN", substring = true))
        assertTrue(scrollOffset(OnboardingStep.VPN_DISCLOSURE) > 0f)
        click("Agree")
        assertStep(OnboardingStep.SHIELD_DISCLOSURE)
        assertEquals(0f, scrollOffset(OnboardingStep.SHIELD_DISCLOSURE))
        compose.onNodeWithText("Screen shield: how Ghadd uses Accessibility").assertIsDisplayed()
    }
}
