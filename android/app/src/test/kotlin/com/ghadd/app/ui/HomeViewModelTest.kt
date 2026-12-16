package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.PrivateDnsMode
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.home.HomeWarning
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private val catalog = FakeListCatalog(SampleData.manifest())
    private val env = FakeSystemEnvironment()

    private val apps = FakeInstalledApps(SampleData.apps)

    private val prefs = FakeAppPrefs()

    private fun vm() = HomeViewModel(settings, protection, shield, catalog, env, apps, prefs)

    @Test
    fun `reports status and the list date`() {
        val state = vm().state.value
        assertEquals(VpnState.RUNNING, state.vpnState)
        assertTrue(state.shieldEnabled)
        assertEquals("2026-12-14T03:00:00Z", state.listsGeneratedAt)
        assertTrue(state.warnings.isEmpty())
    }

    @Test
    fun `no list date before the first download`() {
        catalog.manifest = null
        assertEquals(null, vm().state.value.listsGeneratedAt)
    }

    @Test
    fun `stop protection stops the vpn in one call`() {
        val vm = vm()
        vm.stopProtection()
        assertEquals(VpnState.STOPPED, vm.state.value.vpnState)
        vm.startProtection()
        assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
    }

    @Test
    fun `warns when another vpn took over`() {
        val vm = vm()
        protection.emit(VpnState.REPLACED)
        assertTrue(HomeWarning.OTHER_VPN in vm.state.value.warnings)
    }

    @Test
    fun `warns about a foreign vpn network only while ours is off`() {
        env.vpnActive = true
        val vm = vm()
        assertFalse(HomeWarning.OTHER_VPN in vm.state.value.warnings)
        protection.emit(VpnState.STOPPED)
        assertTrue(HomeWarning.OTHER_VPN in vm.state.value.warnings)
    }

    @Test
    fun `opening home brings a stopped filter back`() {
        val vm = vm()
        assertEquals(1, protection.restoreRequests)
        vm.refresh()
        assertEquals(2, protection.restoreRequests)
    }

    @Test
    fun `a filter that stopped without the user is shown as such`() {
        val vm = vm()
        protection.emit(VpnState.STOPPED, VpnDetails(interrupted = true))
        assertTrue(HomeWarning.FILTER_STOPPED in vm.state.value.warnings)
        protection.emit(VpnState.STOPPED)
        assertFalse("the user's own stop", HomeWarning.FILTER_STOPPED in vm.state.value.warnings)
    }

    @Test
    fun `another vpn explains the stop by itself`() {
        env.vpnActive = true
        val vm = vm()
        protection.emit(VpnState.STOPPED, VpnDetails(interrupted = true))
        assertEquals(setOf(HomeWarning.OTHER_VPN), vm.state.value.warnings)
    }

    @Test
    fun `suggests always-on only while running without it`() {
        val vm = vm()
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3, alwaysOn = false))
        assertTrue(vm.state.value.suggestAlwaysOn)
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3, alwaysOn = true))
        assertFalse(vm.state.value.suggestAlwaysOn)
        protection.emit(VpnState.STOPPED)
        assertFalse(vm.state.value.suggestAlwaysOn)
    }

    @Test
    fun `refresh rereads the environment`() {
        val vm = vm()
        env.privateDns = PrivateDnsMode.SPECIFIC_PROVIDER
        vm.refresh()
        assertTrue(HomeWarning.PRIVATE_DNS in vm.state.value.warnings)
    }

    @Test
    fun `private dns automatic or off gives no warning`() {
        env.privateDns = PrivateDnsMode.OFF
        assertTrue(
            vm()
                .state.value.warnings
                .isEmpty(),
        )
        env.privateDns = PrivateDnsMode.UNKNOWN
        assertTrue(
            vm()
                .state.value.warnings
                .isEmpty(),
        )
    }

    @Test
    fun `warns on android 11 to 13 when the mode needs cover-first`() {
        env.sdkInt = 33
        assertTrue(HomeWarning.OLD_ANDROID in vm().state.value.warnings)
        env.sdkInt = 30
        assertTrue(HomeWarning.OLD_ANDROID in vm().state.value.warnings)
    }

    @Test
    fun `no old android warning on 14 or for blur`() {
        env.sdkInt = 34
        assertFalse(HomeWarning.OLD_ANDROID in vm().state.value.warnings)
        env.sdkInt = 31
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR)
        assertFalse(HomeWarning.OLD_ANDROID in vm().state.value.warnings)
    }

    @Test
    fun `update now refreshes and reports failure`() {
        val vm = vm()
        catalog.refreshResult = Result.failure(java.io.IOException("offline"))
        vm.updateListsNow()
        assertEquals(1, catalog.refreshCalls)
        assertTrue(vm.state.value.refreshFailed)
        assertFalse(vm.state.value.refreshing)
        catalog.refreshResult =
            Result.success(
                com.ghadd.core.data
                    .RefreshOutcome("x", 1),
            )
        vm.updateListsNow()
        assertFalse(vm.state.value.refreshFailed)
    }

    @Test
    fun `paused state keeps the end time`() {
        val vm = vm()
        protection.emit(VpnState.PAUSED, VpnDetails(pausedUntilMillis = 123L))
        assertEquals(VpnState.PAUSED, vm.state.value.vpnState)
        assertEquals(123L, vm.state.value.vpnDetails.pausedUntilMillis)
        assertFalse(HomeWarning.OTHER_VPN in vm.state.value.warnings)
    }

    @Test
    fun `resume ends a pause`() {
        val vm = vm()
        protection.emit(VpnState.PAUSED, VpnDetails(pausedUntilMillis = 123L))
        vm.resumeProtection()
        assertEquals(VpnState.RUNNING, vm.state.value.vpnState)
    }

    @Test
    fun `warns when the service reports a private dns host`() {
        val vm = vm()
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3, privateDnsHostname = "dns.example"))
        assertTrue(HomeWarning.PRIVATE_DNS in vm.state.value.warnings)
        assertEquals("dns.example", vm.state.value.vpnDetails.privateDnsHostname)
    }

    @Test
    fun `warns when the filter runs without lists`() {
        val vm = vm()
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 0))
        assertTrue(HomeWarning.NO_LISTS in vm.state.value.warnings)
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 4))
        assertFalse(HomeWarning.NO_LISTS in vm.state.value.warnings)
    }

    @Test
    fun `shows what the shield service reports`() {
        val vm = vm()
        assertEquals(FakeShieldStatus.RUNNING, vm.state.value.shield)
        shield.current.value = ShieldState.ModelsMissing
        assertEquals(ShieldState.ModelsMissing, vm.state.value.shield)
        assertTrue(vm.state.value.shieldEnabled)
        shield.setEnabled(false)
        assertFalse(vm.state.value.shieldEnabled)
    }

    @Test
    fun `pauses the shield for a time or until resumed`() {
        val vm = vm()
        vm.pauseShield(15.minutes)
        assertEquals(ShieldState.PausedByUser(FakeShieldStatus.PAUSE_START + 15 * 60_000L), vm.state.value.shield)
        vm.pauseShield(1.hours)
        assertEquals(ShieldState.PausedByUser(FakeShieldStatus.PAUSE_START + 3_600_000L), vm.state.value.shield)
        vm.pauseShield(null)
        assertEquals(ShieldState.PausedByUser(null), vm.state.value.shield)
        assertTrue("a paused shield is still switched on", vm.state.value.shieldEnabled)
        vm.resumeShield()
        assertEquals(FakeShieldStatus.RUNNING, vm.state.value.shield)
    }

    @Test
    fun `offers to allow the last app and to undo it`() {
        val vm = vm()
        assertEquals(null, vm.state.value.lastApp)
        shield.last.value = "com.example.bank"
        assertEquals(
            "Bank",
            vm.state.value.lastApp
                ?.label,
        )
        assertFalse(vm.state.value.lastAppAllowed)
        vm.setLastAppAllowed(true)
        assertEquals(setOf("com.example.bank"), settings.state.value?.shieldAllowlist)
        assertTrue(vm.state.value.lastAppAllowed)
        vm.setLastAppAllowed(false)
        assertTrue(
            settings.state.value!!
                .shieldAllowlist
                .isEmpty(),
        )
    }

    @Test
    fun `no allow action for apps without a launcher icon`() {
        val vm = vm()
        shield.last.value = "com.example.launcher"
        assertEquals(null, vm.state.value.lastApp)
        vm.setLastAppAllowed(true)
        assertTrue(
            settings.state.value!!
                .shieldAllowlist
                .isEmpty(),
        )
    }
}
