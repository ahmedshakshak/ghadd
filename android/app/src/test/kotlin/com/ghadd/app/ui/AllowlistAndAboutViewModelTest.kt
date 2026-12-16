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
    fun `ignored apps come first, the rest below`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals(listOf("Bank"), state.ignored.map { it.label })
        assertEquals(listOf("Quran Reader"), state.others.map { it.label })
    }

    @Test
    fun `stop ignoring moves the app down`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        vm.setAllowed("com.example.bank", false)
        assertTrue(
            vm.state.value.ignored
                .isEmpty(),
        )
        assertEquals(
            listOf("Bank", "Quran Reader"),
            vm.state.value.others
                .map { it.label },
        )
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
    fun `search filters the other apps by label, ignoring case, and keeps the ignored ones`() {
        val vm = AllowlistViewModel(store, FakeInstalledApps(SampleData.apps))
        vm.setQuery("quran")
        assertEquals(
            listOf("Quran Reader"),
            vm.state.value.others
                .map { it.label },
        )
        vm.setQuery("zzz")
        assertTrue(
            vm.state.value.others
                .isEmpty(),
        )
        assertEquals(
            "the search never hides what is ignored",
            listOf("Bank"),
            vm.state.value.ignored
                .map { it.label },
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
