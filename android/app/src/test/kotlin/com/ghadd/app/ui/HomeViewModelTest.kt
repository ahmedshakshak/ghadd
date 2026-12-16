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
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.common.Disclosure
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.home.Feature
import com.ghadd.app.ui.home.FilterStatus
import com.ghadd.app.ui.home.HomeUiState
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.home.ShieldRowStatus
import com.ghadd.app.ui.home.Tone
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class HomeViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val protection = InMemoryProtectionController(VpnState.RUNNING)
    private val shield = FakeShieldStatus(true)
    private val env = FakeSystemEnvironment()
    private val apps = FakeInstalledApps(SampleData.apps)
    private val prefs =
        FakeAppPrefs(AppPrefsState(vpnDisclosureAccepted = true, shieldDisclosureAccepted = true, onboardingCompleted = true))

    private fun vm() = HomeViewModel(settings, protection, shield, env, apps, prefs)

    private val running = VpnDetails(listsLoaded = 3, alwaysOn = true)

    @Test
    fun `all on reads as you are protected`() {
        protection.emit(VpnState.RUNNING, running)
        val state = vm().state.value
        assertEquals(FilterStatus.ON, state.filter)
        assertEquals(ShieldRowStatus.ON, state.shield)
        assertEquals(HideChoice.WOMEN, state.choice)
        assertEquals(Tone.ON, state.headline)
    }

    @Test
    fun `the headline follows amber, then grey, then teal`() {
        fun headline(
            filter: FilterStatus,
            shield: ShieldRowStatus,
        ) = HomeUiState(filter = filter, shield = shield).headline
        assertEquals(Tone.ON, headline(FilterStatus.ON, ShieldRowStatus.ON))
        assertEquals(Tone.ON, headline(FilterStatus.GETTING_LISTS, ShieldRowStatus.LOADING))
        assertEquals(Tone.PAUSED, headline(FilterStatus.PAUSED, ShieldRowStatus.ON))
        assertEquals(Tone.PAUSED, headline(FilterStatus.ON, ShieldRowStatus.PAUSED))
        assertEquals(Tone.ATTENTION, headline(FilterStatus.PAUSED, ShieldRowStatus.OFF_IN_SETTINGS))
        assertEquals(Tone.ATTENTION, headline(FilterStatus.NOT_SET_UP, ShieldRowStatus.PAUSED))
        assertEquals("a skipped part needs attention", Tone.ATTENTION, headline(FilterStatus.ON, ShieldRowStatus.NOT_SET_UP))
        assertEquals(Tone.ATTENTION, headline(FilterStatus.PRIVATE_DNS, ShieldRowStatus.ON))
    }

    @Test
    fun `a part never turned on is not set up`() {
        prefs.update { AppPrefsState() }
        protection.emit(VpnState.STOPPED)
        shield.setEnabled(false)
        val state = vm().state.value
        assertEquals(FilterStatus.NOT_SET_UP, state.filter)
        assertEquals(ShieldRowStatus.NOT_SET_UP, state.shield)
    }

    @Test
    fun `once a part ran, a stop reads as off in Android settings`() {
        prefs.update { AppPrefsState() }
        val vm = vm()
        assertTrue("seen running", prefs.state.value.filterSetUp)
        assertTrue(prefs.state.value.shieldSetUp)
        protection.emit(VpnState.STOPPED)
        shield.setEnabled(false)
        assertEquals(FilterStatus.OFF_IN_SETTINGS, vm.state.value.filter)
        assertEquals(ShieldRowStatus.OFF_IN_SETTINGS, vm.state.value.shield)
    }

    @Test
    fun `a filter the phone stopped says so`() {
        val vm = vm()
        protection.emit(VpnState.STOPPED, VpnDetails(interrupted = true))
        assertEquals(FilterStatus.STOPPED_BY_PHONE, vm.state.value.filter)
        assertEquals(Tone.ATTENTION, vm.state.value.headline)
    }

    @Test
    fun `another vpn explains the stop by itself`() {
        val vm = vm()
        protection.emit(VpnState.REPLACED)
        assertEquals(FilterStatus.OTHER_VPN, vm.state.value.filter)
        env.vpnActive = true
        protection.emit(VpnState.STOPPED, VpnDetails(interrupted = true))
        vm.refresh()
        assertEquals(FilterStatus.OTHER_VPN, vm.state.value.filter)
    }

    @Test
    fun `a foreign vpn network counts only while ours is off`() {
        env.vpnActive = true
        protection.emit(VpnState.RUNNING, running)
        assertEquals(FilterStatus.ON, vm().state.value.filter)
    }

    @Test
    fun `private dns with a provider skips the filter`() {
        protection.emit(VpnState.RUNNING, running)
        val vm = vm()
        env.privateDns = PrivateDnsMode.SPECIFIC_PROVIDER
        vm.refresh()
        assertEquals(FilterStatus.PRIVATE_DNS, vm.state.value.filter)
        env.privateDns = PrivateDnsMode.AUTOMATIC
        vm.refresh()
        protection.emit(VpnState.RUNNING, running.copy(privateDnsHostname = "dns.example"))
        assertEquals(FilterStatus.PRIVATE_DNS, vm.state.value.filter)
        assertEquals("dns.example", vm.state.value.privateDnsHost)
    }

    @Test
    fun `before the first download the filter is on and getting lists`() {
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 0))
        assertEquals(FilterStatus.GETTING_LISTS, vm().state.value.filter)
        assertEquals(Tone.ON, vm().state.value.headline)
    }

    @Test
    fun `opening home brings a stopped filter back`() {
        val vm = vm()
        assertEquals(1, protection.restoreRequests)
        vm.refresh()
        assertEquals(2, protection.restoreRequests)
    }

    @Test
    fun `the filter pauses for a time or until turned back on`() {
        protection.emit(VpnState.RUNNING, running)
        val vm = vm()
        vm.pause(Feature.FILTER, 15.minutes)
        assertEquals(FilterStatus.PAUSED, vm.state.value.filter)
        assertEquals(InMemoryProtectionController.PAUSE_START + 15 * 60_000L, vm.state.value.filterPausedUntil)
        assertEquals(Tone.PAUSED, vm.state.value.headline)
        vm.pause(Feature.FILTER, null)
        assertEquals(FilterStatus.PAUSED, vm.state.value.filter)
        assertNull("until turned back on", vm.state.value.filterPausedUntil)
        vm.resumeFilter()
        assertEquals(FilterStatus.ON, vm.state.value.filter)
    }

    @Test
    fun `a custom time pauses for exactly that long`() {
        protection.emit(VpnState.RUNNING, running)
        val vm = vm()
        vm.pause(Feature.FILTER, 2.hours + 35.minutes)
        assertEquals(InMemoryProtectionController.PAUSE_START + (2 * 60 + 35) * 60_000L, vm.state.value.filterPausedUntil)
        vm.pause(Feature.SHIELD, 45.minutes)
        assertEquals(FakeShieldStatus.PAUSE_START + 45 * 60_000L, vm.state.value.shieldPausedUntil)
    }

    @Test
    fun `the shield pauses for a time or until turned back on`() {
        val vm = vm()
        vm.pause(Feature.SHIELD, 1.hours)
        assertEquals(ShieldRowStatus.PAUSED, vm.state.value.shield)
        assertEquals(FakeShieldStatus.PAUSE_START + 3_600_000L, vm.state.value.shieldPausedUntil)
        vm.pause(Feature.SHIELD, null)
        assertEquals(ShieldState.PausedByUser(null), shield.current.value)
        assertNull(vm.state.value.shieldPausedUntil)
        vm.resumeShield()
        assertEquals(ShieldRowStatus.ON, vm.state.value.shield)
    }

    @Test
    fun `shows what the shield service reports`() {
        val vm = vm()
        shield.current.value = ShieldState.Running(com.ghadd.core.model.ShieldMode.BLUR, modelsReady = false)
        assertEquals(ShieldRowStatus.LOADING, vm.state.value.shield)
        shield.current.value = ShieldState.Paused
        assertEquals("our own app in front: still on", ShieldRowStatus.ON, vm.state.value.shield)
        shield.current.value = ShieldState.ModelsMissing
        assertEquals(ShieldRowStatus.NO_MODELS, vm.state.value.shield)
        assertEquals(Tone.ATTENTION, vm.state.value.headline)
    }

    @Test
    fun `the old women and men choice shows as all people`() {
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = false)
        assertEquals(HideChoice.ALL, vm().state.value.choice)
    }

    @Test
    fun `turn on asks for the disclosure before any system step`() {
        prefs.update { AppPrefsState() }
        val vm = vm()
        vm.turnOnFilter()
        assertEquals(Disclosure.VPN, vm.disclosures.pending.value)
        vm.disclosures.decline()
        vm.turnOnShield()
        assertEquals(Disclosure.SHIELD, vm.disclosures.pending.value)
    }

    @Test
    fun `counts the apps each part ignores`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldAllowlist = setOf("a", "b"), filterBypassApps = setOf("c"))
        val state = vm().state.value
        assertEquals(2, state.shieldIgnoredApps)
        assertEquals(1, state.filterIgnoredApps)
    }

    @Test
    fun `ignoring the last app shows the bar, and undo takes it back`() {
        val vm = vm()
        assertEquals(null, vm.state.value.lastApp)
        shield.last.value = "com.example.bank"
        assertEquals(
            "Bank",
            vm.state.value.lastApp
                ?.label,
        )
        assertFalse(vm.state.value.lastAppIgnored)
        vm.ignoreLastApp()
        assertEquals(setOf("com.example.bank"), settings.state.value?.shieldAllowlist)
        assertTrue(vm.state.value.lastAppIgnored)
        assertEquals("Bank", vm.ignoredBar.value?.label)
        vm.undoIgnore()
        assertTrue(
            settings.state.value!!
                .shieldAllowlist
                .isEmpty(),
        )
        assertNull(vm.ignoredBar.value)
    }

    @Test
    fun `no ignore action for apps without a launcher icon`() {
        val vm = vm()
        shield.last.value = "com.example.launcher"
        assertEquals(null, vm.state.value.lastApp)
        vm.ignoreLastApp()
        assertTrue(
            settings.state.value!!
                .shieldAllowlist
                .isEmpty(),
        )
    }

    @Test
    fun `home starts loading and never shows a false attention state`() {
        val pending =
            object : com.ghadd.app.data.SettingsStore by settings {
                val gate = kotlinx.coroutines.flow.MutableSharedFlow<FilterSettings?>()
                override val settings = gate
            }
        val vm = HomeViewModel(pending, protection, shield, env, apps, prefs)
        assertTrue("loading before settings arrive", vm.state.value.loading)
        kotlinx.coroutines.runBlocking { pending.gate.emit(FilterSettings(GenderTarget.WOMEN)) }
        assertEquals(false, vm.state.value.loading)
    }
}
