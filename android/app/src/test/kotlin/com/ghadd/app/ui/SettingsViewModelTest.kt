package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val vm by lazy { SettingsViewModel(store) }

    @Test
    fun `shows decision defaults`() {
        val s = vm.state.value!!
        assertEquals(ShieldMode.SMART_STRICT, s.shieldMode)
        assertEquals(CloseButtonDelay.THIRTY, s.closeButtonDelay)
        assertEquals(YouTubeRestriction.MODERATE, s.youTubeRestriction)
        assertTrue(s.blockedApps.isEmpty())
    }

    @Test
    fun `no state before onboarding and updates do nothing`() {
        val empty = FakeSettingsStore(null)
        val vm = SettingsViewModel(empty)
        assertNull(vm.state.value)
        vm.setShieldMode(ShieldMode.BLUR)
        assertNull(empty.state.value)
    }

    @Test
    fun `choice maps to target and hide all`() {
        vm.setChoice(HideChoice.MEN)
        assertEquals(GenderTarget.MEN, store.state.value!!.genderTarget)
        assertFalse(store.state.value!!.hideAllPeople)
        vm.setChoice(HideChoice.ALL)
        assertTrue(store.state.value!!.hideAllPeople)
        assertEquals(GenderTarget.BOTH, store.state.value!!.genderTarget)
        vm.setChoice(HideChoice.WOMEN)
        assertFalse(store.state.value!!.hideAllPeople)
    }

    @Test
    fun `changes mode delay and youtube level`() {
        vm.setShieldMode(ShieldMode.STRICT_EVERYWHERE)
        vm.setCloseButtonDelay(CloseButtonDelay.TEN)
        vm.setYouTube(YouTubeRestriction.STRICT)
        val s = vm.state.value!!
        assertEquals(ShieldMode.STRICT_EVERYWHERE, s.shieldMode)
        assertEquals(CloseButtonDelay.TEN, s.closeButtonDelay)
        assertEquals(YouTubeRestriction.STRICT, s.youTubeRestriction)
    }

    @Test
    fun `cover protected screens is off by default and can be turned on`() {
        assertFalse(vm.state.value!!.coverProtectedScreens)
        vm.setCoverProtectedScreens(true)
        assertTrue(store.state.value!!.coverProtectedScreens)
        vm.setCoverProtectedScreens(false)
        assertFalse(store.state.value!!.coverProtectedScreens)
    }
}
