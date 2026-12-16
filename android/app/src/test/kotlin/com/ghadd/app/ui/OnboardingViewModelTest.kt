package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.onboarding.OnboardingStep
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class OnboardingViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = FakeSettingsStore()
    private val prefs = FakeAppPrefs()
    private val protection = InMemoryProtectionController()
    private val shield = FakeShieldStatus()
    private val language = InMemoryLanguageSetting()
    private var returned = 0
    private val vm by lazy { OnboardingViewModel(settings, prefs, protection, shield, language, returnToApp = { returned++ }) }

    private fun step() = vm.state.value.step

    private fun welcome(choice: HideChoice = HideChoice.WOMEN) {
        vm.selectChoice(choice)
        vm.next()
    }

    @Test
    fun `four screens in order, each Android step after its Agree`() =
        runTest {
            assertEquals(OnboardingStep.WELCOME, step())
            welcome()
            assertEquals(OnboardingStep.FILTER, step())
            assertFalse(prefs.state.value.vpnDisclosureAccepted)
            vm.agreeFilter()
            assertTrue(prefs.state.value.vpnDisclosureAccepted)
            assertEquals("Agree lets the VPN prompt through", Disclosure.VPN, vm.disclosures.steps.first())
            vm.onVpnPermissionResult(true)
            assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
            assertEquals(OnboardingStep.SHIELD, step())
            vm.agreeShield()
            assertTrue(prefs.state.value.shieldDisclosureAccepted)
            assertEquals(Disclosure.SHIELD, vm.disclosures.steps.first())
            assertEquals(OnboardingStep.SHIELD, step())
            shield.setEnabled(true)
            assertEquals(OnboardingStep.DONE, step())
            assertEquals("Ghadd comes back by itself", 1, returned)
            assertTrue(vm.state.value.filterOn && vm.state.value.shieldEnabled)
            vm.finish()
            assertTrue(prefs.state.value.onboardingCompleted)
            assertTrue(vm.state.value.finished)
        }

    @Test
    fun `continue needs a choice`() {
        vm.next()
        assertEquals(OnboardingStep.WELCOME, step())
        assertNull(settings.state.value)
    }

    @Test
    fun `the choice is saved with defaults from the decisions`() {
        welcome(HideChoice.WOMEN)
        val saved = settings.state.value!!
        assertEquals(GenderTarget.WOMEN, saved.genderTarget)
        assertFalse(saved.hideAllPeople)
        assertEquals(ShieldMode.SMART_STRICT, saved.shieldMode)
        assertEquals(FilterSettings.DEFAULT_HIDE_SENSITIVITY, saved.hideSensitivity)
    }

    @Test
    fun `all people saves both and hide all`() {
        welcome(HideChoice.ALL)
        assertEquals(GenderTarget.BOTH, settings.state.value?.genderTarget)
        assertTrue(settings.state.value!!.hideAllPeople)
    }

    @Test
    fun `choosing again keeps other settings`() {
        settings.state.value = FilterSettings(GenderTarget.MEN, shieldMode = ShieldMode.BLUR)
        welcome(HideChoice.WOMEN)
        assertEquals(GenderTarget.WOMEN, settings.state.value?.genderTarget)
        assertEquals(ShieldMode.BLUR, settings.state.value?.shieldMode)
    }

    @Test
    fun `not now on both starts nothing, stores nothing and reaches done`() {
        welcome()
        vm.declineFilter()
        assertEquals(OnboardingStep.SHIELD, step())
        vm.declineShield()
        assertEquals(OnboardingStep.DONE, step())
        assertFalse(prefs.state.value.vpnDisclosureAccepted)
        assertFalse(prefs.state.value.shieldDisclosureAccepted)
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
    }

    @Test
    fun `a refused VPN prompt starts nothing and moves on`() {
        welcome()
        vm.agreeFilter()
        vm.onVpnPermissionResult(false)
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
        assertEquals(OnboardingStep.SHIELD, step())
    }

    @Test
    fun `the shield switched on without the Agree on screen 3 does not skip it`() {
        welcome()
        vm.declineFilter()
        shield.setEnabled(true)
        assertEquals(OnboardingStep.SHIELD, step())
        assertEquals(0, returned)
    }

    @Test
    fun `turn on from done goes back to that part's disclosure, then to done`() {
        welcome()
        vm.declineFilter()
        vm.declineShield()
        vm.turnOnFromDone(OnboardingStep.SHIELD)
        assertEquals(OnboardingStep.SHIELD, step())
        vm.back()
        assertEquals("back returns to done", OnboardingStep.DONE, step())
        vm.turnOnFromDone(OnboardingStep.FILTER)
        assertEquals(OnboardingStep.FILTER, step())
        vm.agreeFilter()
        vm.onVpnPermissionResult(true)
        assertEquals("after the filter, done, not the shield", OnboardingStep.DONE, step())
        vm.turnOnFromDone(OnboardingStep.SHIELD)
        vm.agreeShield()
        shield.setEnabled(true)
        assertEquals(OnboardingStep.DONE, step())
    }

    @Test
    fun `back walks the screens in reverse`() {
        welcome()
        vm.declineFilter()
        assertEquals(OnboardingStep.SHIELD, step())
        vm.back()
        assertEquals(OnboardingStep.FILTER, step())
        vm.back()
        assertEquals(OnboardingStep.WELCOME, step())
        vm.back()
        assertEquals(OnboardingStep.WELCOME, step())
    }

    @Test
    fun `the language switch sets the app language`() {
        assertEquals(AppLanguage.SYSTEM, vm.language.value)
        vm.setLanguage(AppLanguage.ARABIC)
        assertEquals(AppLanguage.ARABIC, language.current.value)
        assertEquals(AppLanguage.ARABIC, vm.language.value)
        vm.setLanguage(AppLanguage.ENGLISH)
        assertEquals(AppLanguage.ENGLISH, vm.language.value)
    }
}
