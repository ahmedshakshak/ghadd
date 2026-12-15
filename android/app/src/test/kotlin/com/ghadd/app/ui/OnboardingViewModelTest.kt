package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.onboarding.OnboardingStep
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    private val vm by lazy { OnboardingViewModel(settings, prefs, protection, shield) }

    private fun step() = vm.state.value.step

    private fun agreeBoth() {
        vm.next()
        vm.agreeVpnDisclosure()
        vm.agreeShieldDisclosure()
    }

    @Test
    fun `starts at welcome`() {
        assertEquals(OnboardingStep.WELCOME, step())
    }

    @Test
    fun `full flow runs in the documented order`() {
        vm.next()
        assertEquals(OnboardingStep.VPN_DISCLOSURE, step())
        vm.agreeVpnDisclosure()
        assertEquals(OnboardingStep.SHIELD_DISCLOSURE, step())
        assertTrue(prefs.state.value.vpnDisclosureAccepted)
        vm.agreeShieldDisclosure()
        assertEquals(OnboardingStep.TARGET, step())
        assertTrue(prefs.state.value.shieldDisclosureAccepted)
        vm.selectChoice(HideChoice.WOMEN)
        vm.next()
        assertEquals(OnboardingStep.VPN_START, step())
        vm.onVpnPermissionResult(true)
        assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
        assertEquals(OnboardingStep.SHIELD_ENABLE, step())
        shield.enabled.value = true
        assertEquals(OnboardingStep.DONE, step())
        vm.finish()
        assertTrue(prefs.state.value.onboardingCompleted)
        assertTrue(vm.state.value.finished)
    }

    @Test
    fun `target step needs a choice`() {
        agreeBoth()
        vm.next()
        assertEquals(OnboardingStep.TARGET, step())
        assertNull(settings.state.value)
    }

    @Test
    fun `choice is saved with defaults from the decisions`() {
        agreeBoth()
        vm.selectChoice(HideChoice.MEN)
        vm.next()
        val saved = settings.state.value
        assertNotNull(saved)
        assertEquals(GenderTarget.MEN, saved!!.genderTarget)
        assertFalse(saved.hideAllPeople)
        assertEquals(ShieldMode.SMART_STRICT, saved.shieldMode)
        assertTrue(saved.blockedApps.isEmpty())
    }

    @Test
    fun `all people saves both and hide all`() {
        agreeBoth()
        vm.selectChoice(HideChoice.ALL)
        vm.next()
        assertEquals(GenderTarget.BOTH, settings.state.value!!.genderTarget)
        assertTrue(settings.state.value!!.hideAllPeople)
    }

    @Test
    fun `choosing again keeps other settings`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldAllowlist = setOf("com.bank"))
        agreeBoth()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        assertEquals(setOf("com.bank"), settings.state.value!!.shieldAllowlist)
        assertEquals(GenderTarget.BOTH, settings.state.value!!.genderTarget)
    }

    @Test
    fun `declining both disclosures starts nothing and skips to done`() {
        vm.next()
        vm.declineVpnDisclosure()
        vm.declineShieldDisclosure()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        assertEquals(OnboardingStep.DONE, step())
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
        assertFalse(prefs.state.value.vpnDisclosureAccepted)
        assertFalse(prefs.state.value.shieldDisclosureAccepted)
    }

    @Test
    fun `declining the vpn disclosure still offers the shield`() {
        vm.next()
        vm.declineVpnDisclosure()
        vm.agreeShieldDisclosure()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        assertEquals(OnboardingStep.SHIELD_ENABLE, step())
    }

    @Test
    fun `denied vpn permission stays on the step and starts nothing`() {
        agreeBoth()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        vm.onVpnPermissionResult(false)
        assertEquals(OnboardingStep.VPN_START, step())
        assertTrue(vm.state.value.vpnPermissionDenied)
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
    }

    @Test
    fun `skipping the vpn step goes to the shield step`() {
        agreeBoth()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        vm.next()
        assertEquals(OnboardingStep.SHIELD_ENABLE, step())
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
    }

    @Test
    fun `shield already on when the step opens still reaches done on the next change`() {
        agreeBoth()
        vm.selectChoice(HideChoice.BOTH)
        vm.next()
        vm.onVpnPermissionResult(true)
        shield.enabled.value = true
        assertEquals(OnboardingStep.DONE, step())
    }

    @Test
    fun `back walks the steps in reverse`() {
        agreeBoth()
        assertEquals(OnboardingStep.TARGET, step())
        vm.back()
        assertEquals(OnboardingStep.SHIELD_DISCLOSURE, step())
        vm.back()
        assertEquals(OnboardingStep.VPN_DISCLOSURE, step())
        vm.back()
        assertEquals(OnboardingStep.WELCOME, step())
        vm.back()
        assertEquals(OnboardingStep.WELCOME, step())
    }
}
