package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.settings.AllowlistViewModel
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class AllowlistAndAboutViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, shieldAllowlist = setOf("com.example.bank")))

    @Test
    fun `allowlist shows installed apps and marks allowed ones`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals(listOf("Bank", "Quran Reader"), state.items.map { it.app.label })
        assertEquals(listOf(true, false), state.items.map { it.allowed })
    }

    @Test
    fun `allowlist toggles a package`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        vm.setAllowed("com.example.reader", true)
        assertEquals(setOf("com.example.bank", "com.example.reader"), store.state.value!!.shieldAllowlist)
        vm.setAllowed("com.example.bank", false)
        assertEquals(setOf("com.example.reader"), store.state.value!!.shieldAllowlist)
    }

    @Test
    fun `allowlist search filters by label ignoring case`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        vm.setQuery("quran")
        assertEquals(
            listOf("Quran Reader"),
            vm.state.value.items
                .map { it.app.label },
        )
        vm.setQuery("zzz")
        assertTrue(
            vm.state.value.items
                .isEmpty(),
        )
    }

    @Test
    fun `about lists distinct attributions and skips ads in play`() {
        val play = AboutViewModel(FakeListCatalog(SampleData.manifest()), Distribution.PLAY, false).state.value
        assertTrue(play.loaded)
        assertEquals(1, play.attributions.size)
        assertTrue(
            play.attributions
                .single()
                .text
                .contains("HaGeZi"),
        )
    }

    @Test
    fun `about is empty before the first download`() {
        val state = AboutViewModel(FakeListCatalog(null), Distribution.APK, true).state.value
        assertTrue(state.loaded)
        assertTrue(state.attributions.isEmpty())
    }
}
