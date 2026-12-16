package com.ghadd.app.ui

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
import com.ghadd.app.ui.common.DisclosureGate
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** No system prompt before the matching disclosure was agreed to (decisions 0026, 0040). */
class DisclosureGateTest {
    @get:Rule val main = MainDispatcherRule()

    private val prefs = FakeAppPrefs()

    /** Collects every step the gate lets through. */
    private fun TestScope.record(steps: Flow<Disclosure>): List<Disclosure> {
        val seen = mutableListOf<Disclosure>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { steps.collect { seen += it } }
        return seen
    }

    @Test
    fun `without the flag a request shows the disclosure and lets nothing through`() =
        runTest {
            val gate = DisclosureGate(prefs)
            val steps = record(gate.steps)
            gate.request(Disclosure.VPN)
            assertEquals(Disclosure.VPN, gate.pending.value)
            assertTrue(steps.isEmpty())
        }

    @Test
    fun `not now stores nothing and lets nothing through`() =
        runTest {
            val gate = DisclosureGate(prefs)
            val steps = record(gate.steps)
            gate.request(Disclosure.SHIELD)
            gate.decline()
            assertNull(gate.pending.value)
            assertTrue(steps.isEmpty())
            assertFalse(prefs.state.value.shieldDisclosureAccepted)
        }

    @Test
    fun `agree stores the flag, then lets the step through once`() =
        runTest {
            val gate = DisclosureGate(prefs)
            val steps = record(gate.steps)
            gate.request(Disclosure.VPN)
            gate.agree()
            assertTrue(prefs.state.value.vpnDisclosureAccepted)
            assertFalse(prefs.state.value.shieldDisclosureAccepted)
            assertNull(gate.pending.value)
            assertEquals(listOf(Disclosure.VPN), steps)
        }

    @Test
    fun `with the flag a request goes straight to the system step`() =
        runTest {
            val gate = DisclosureGate(FakeAppPrefs(AppPrefsState(shieldDisclosureAccepted = true)))
            val steps = record(gate.steps)
            gate.request(Disclosure.SHIELD)
            assertNull(gate.pending.value)
            assertEquals(listOf(Disclosure.SHIELD), steps)
            // The VPN flag is separate: that request still shows its disclosure.
            gate.request(Disclosure.VPN)
            assertEquals(Disclosure.VPN, gate.pending.value)
            assertEquals(listOf(Disclosure.SHIELD), steps)
        }

    @Test
    fun `agree with nothing on screen does nothing`() =
        runTest {
            val gate = DisclosureGate(prefs)
            val steps = record(gate.steps)
            gate.agree()
            assertTrue(steps.isEmpty())
            assertEquals(AppPrefsState(), prefs.state.value)
        }

    @Test
    fun `home start and shield settings wait for their disclosures`() =
        runTest {
            val vm =
                HomeViewModel(
                    FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)),
                    InMemoryProtectionController(VpnState.STOPPED),
                    FakeShieldStatus(false),
                    FakeSystemEnvironment(),
                    FakeInstalledApps(SampleData.apps),
                    prefs,
                )
            val steps = record(vm.disclosures.steps)
            vm.turnOnFilter()
            vm.turnOnShield()
            assertTrue(steps.isEmpty())
            assertEquals(Disclosure.SHIELD, vm.disclosures.pending.value)
            vm.disclosures.agree()
            vm.turnOnFilter()
            assertEquals(Disclosure.VPN, vm.disclosures.pending.value)
            assertEquals(listOf(Disclosure.SHIELD), steps)
        }

    @Test
    fun `first run lets a system step through only after its Agree`() =
        runTest {
            val vm =
                com.ghadd.app.ui.onboarding.OnboardingViewModel(
                    FakeSettingsStore(),
                    prefs,
                    InMemoryProtectionController(),
                    FakeShieldStatus(false),
                )
            val steps = record(vm.disclosures.steps)
            vm.selectChoice(com.ghadd.app.ui.common.HideChoice.WOMEN)
            vm.next()
            vm.declineFilter()
            vm.declineShield()
            assertTrue("Not now lets nothing through", steps.isEmpty())
            vm.turnOnFromDone(com.ghadd.app.ui.onboarding.OnboardingStep.FILTER)
            assertTrue(steps.isEmpty())
            vm.agreeFilter()
            assertTrue(prefs.state.value.vpnDisclosureAccepted)
            assertEquals(listOf(Disclosure.VPN), steps)
        }

    @Test
    fun `keep running waits for the shield disclosure`() =
        runTest {
            val vm = KeepRunningViewModel({ false }, OemBrand.OTHER, prefs)
            val steps = record(vm.disclosures.steps)
            vm.requestShieldSettings()
            assertTrue(steps.isEmpty())
            vm.disclosures.agree()
            assertEquals(listOf(Disclosure.SHIELD), steps)
            assertTrue(prefs.state.value.shieldDisclosureAccepted)
        }
}
