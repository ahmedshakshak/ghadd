package com.ghadd.app.ui

import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.language.AppLanguage
import com.ghadd.app.ui.language.InMemoryLanguageSetting
import com.ghadd.app.ui.settings.SENSITIVITY_STOPS
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.sensitivityStop
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.core.model.YouTubeRestriction
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val language = InMemoryLanguageSetting()
    private val vm by lazy { SettingsViewModel(store, languages = language) }

    @Test
    fun `shows decision defaults`() {
        val s = vm.state.value.settings!!
        assertEquals(ShieldMode.SMART_STRICT, s.shieldMode)
        assertEquals(CloseButtonDelay.THIRTY, s.closeButtonDelay)
        assertEquals(YouTubeRestriction.MODERATE, s.youTubeRestriction)
        assertTrue(s.blockedApps.isEmpty())
    }

    @Test
    fun `help improve detection is off by default in store builds and stored when switched`() {
        assertFalse(vm.state.value.keepReports)
        vm.setKeepReports(true)
        assertEquals(true, store.state.value!!.keepReports)
        assertTrue(vm.state.value.keepReports)
        vm.setKeepReports(false)
        assertEquals(false, store.state.value!!.keepReports)
        assertFalse(vm.state.value.keepReports)
    }

    /** Decision 0058: the floating pause button. */
    @Test
    fun `the floating pause button is on by default and the switch is stored`() {
        fun shown() = vm.state.value.settings!!
        assertTrue(shown().pauseButton)
        vm.setPauseButton(false)
        assertEquals(false, store.state.value!!.pauseButton)
        assertFalse(shown().pauseButtonShown)
        vm.setPauseButton(true)
        assertEquals(true, store.state.value!!.pauseButton)
        assertTrue(shown().pauseButtonShown)
    }

    @Test
    fun `no state before onboarding and updates do nothing`() {
        val empty = FakeSettingsStore(null)
        val vm = SettingsViewModel(empty)
        assertNull(vm.state.value.settings)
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
        val s = vm.state.value.settings!!
        assertEquals(ShieldMode.STRICT_EVERYWHERE, s.shieldMode)
        assertEquals(CloseButtonDelay.TEN, s.closeButtonDelay)
        assertEquals(YouTubeRestriction.STRICT, s.youTubeRestriction)
    }

    @Test
    fun `cover protected screens is off by default and can be turned on`() {
        assertFalse(
            vm.state.value.settings!!
                .coverProtectedScreens,
        )
        vm.setCoverProtectedScreens(true)
        assertTrue(store.state.value!!.coverProtectedScreens)
        vm.setCoverProtectedScreens(false)
        assertFalse(store.state.value!!.coverProtectedScreens)
    }

    @Test
    fun `the old women and men maps to all people, and all people stays`() {
        assertEquals(HideChoice.ALL, HideChoice.of(FilterSettings(GenderTarget.BOTH, hideAllPeople = false)))
        assertEquals(HideChoice.ALL, HideChoice.of(FilterSettings(GenderTarget.BOTH, hideAllPeople = true)))
        assertEquals(HideChoice.WOMEN, HideChoice.of(FilterSettings(GenderTarget.WOMEN)))
        assertEquals(HideChoice.MEN, HideChoice.of(FilterSettings(GenderTarget.MEN)))
        assertEquals(
            "hide all wins over a stored gender",
            HideChoice.ALL,
            HideChoice.of(FilterSettings(GenderTarget.WOMEN, hideAllPeople = true)),
        )
        assertEquals(3, HideChoice.entries.size)
    }

    @Test
    fun `sensitivity snaps to the five stops and keeps its default`() {
        assertEquals(FilterSettings.DEFAULT_HIDE_SENSITIVITY, store.state.value!!.hideSensitivity)
        assertEquals(0.60f, FilterSettings.DEFAULT_HIDE_SENSITIVITY)
        assertEquals(false, store.state.value!!.hideSensitivityChosen)
        assertEquals(3, sensitivityStop(FilterSettings.DEFAULT_HIDE_SENSITIVITY))
        vm.setSensitivity(0.53f)
        assertEquals(0.50f, store.state.value!!.hideSensitivity)
        assertEquals(true, store.state.value!!.hideSensitivityChosen)
        vm.setSensitivity(0.86f)
        assertEquals(0.90f, store.state.value!!.hideSensitivity)
        vm.setSensitivity(0.79f)
        assertEquals(0.80f, store.state.value!!.hideSensitivity)
        // The slider starts at "Hide less" (0.90) and ends at "Hide more" (0.50); stored values keep their meaning.
        assertEquals(listOf(0.90f, 0.80f, 0.70f, 0.60f, 0.50f), SENSITIVITY_STOPS)
        assertEquals(FilterSettings.MAX_HIDE_SENSITIVITY, SENSITIVITY_STOPS.first())
        assertEquals(FilterSettings.MIN_HIDE_SENSITIVITY, SENSITIVITY_STOPS.last())
        assertEquals(0, sensitivityStop(0.90f))
        assertEquals(4, sensitivityStop(0.50f))
    }

    @Test
    fun `the language choice goes to the per-app language`() {
        assertEquals(AppLanguage.SYSTEM, vm.state.value.language)
        vm.setLanguage(AppLanguage.ARABIC)
        assertEquals(AppLanguage.ARABIC, language.current.value)
        assertEquals(AppLanguage.ARABIC, vm.state.value.language)
        vm.setLanguage(AppLanguage.SYSTEM)
        assertEquals(AppLanguage.SYSTEM, vm.state.value.language)
    }

    @Test
    fun `language tags map to the three choices`() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTags(""))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTags("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTags("en-US"))
        assertEquals(AppLanguage.ARABIC, AppLanguage.fromTags("ar-SA,en"))
        assertEquals("a language the app does not have follows the phone", AppLanguage.SYSTEM, AppLanguage.fromTags("fr"))
        assertEquals("", AppLanguage.SYSTEM.tag)
        assertEquals("ar", AppLanguage.ARABIC.tag)
    }

    @Test
    fun `the phone language shows Arabic only for an Arabic phone`() {
        assertEquals(AppLanguage.ARABIC, AppLanguage.shownFor("ar"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.shownFor("en"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.shownFor("fr"))
    }

    @Test
    fun `the lists summary counts categories that are on`() {
        val vm =
            SettingsViewModel(
                store,
                com.ghadd.app.fakes
                    .FakeListCatalog(
                        com.ghadd.app.fakes.SampleData
                            .manifest(),
                    ),
                com.ghadd.core.model.Distribution.APK,
                adListsAllowed = true,
            )
        assertEquals(listOf("adult", "dating", "ads"), vm.state.value.enabledCategories)
        assertNull("before the first download", SettingsViewModel(store).state.value.enabledCategories)
    }

    // Decision 0047: Advanced shield settings.

    @Test
    fun `every advanced part can be switched and is stored`() {
        vm.setAdWithNobody(AdWithNobody.KEEP_COVERED)
        vm.setAdCloseHole(false)
        vm.setAdCornerPeek(false)
        vm.setCoverFirstSponsored(false)
        vm.setCoverFirstShortVideoStart(false)
        vm.setCoverAds(false)
        val s = store.state.value!!
        assertEquals(AdWithNobody.KEEP_COVERED, s.adWithNobody)
        assertFalse(s.adCloseHole)
        assertFalse(s.adCornerPeek)
        assertFalse(s.coverFirstSponsored)
        assertFalse(s.coverFirstShortVideoStart)
        assertFalse(s.coverAds)
        assertTrue(s.hidePeople)
        vm.setCoverAds(true)
        vm.setHidePeople(false)
        assertFalse(store.state.value!!.hidePeople)
        assertTrue(store.state.value!!.coverAds)
        assertFalse(vm.askPauseInstead.value)
    }

    /** Decision 0059: the switch off needs a special case: a full-screen ad, Sponsored posts or Reels and Shorts. */
    @Test
    fun `the switch never goes off with no special case left, and pause the shield is offered instead`() {
        val shield = FakeShieldStatus(true)
        val vm = SettingsViewModel(store, shield = shield)
        vm.setCoverAds(false)
        vm.setCoverFirstSponsored(false)
        vm.setCoverFirstShortVideoStart(false)
        vm.setHidePeople(false)
        assertTrue(vm.askPauseInstead.value)
        assertTrue(store.state.value!!.hidePeople)
        vm.keepOn()
        assertFalse(vm.askPauseInstead.value)
        assertEquals(FakeShieldStatus.RUNNING, shield.current.value)

        // The other way round: the switch off first, then each special case. The last one is refused.
        vm.setCoverFirstShortVideoStart(true)
        vm.setHidePeople(false)
        assertFalse(store.state.value!!.hidePeople)
        vm.setCoverFirstShortVideoStart(false)
        assertTrue(vm.askPauseInstead.value)
        assertTrue(store.state.value!!.coverFirstShortVideoStart)
        vm.pauseInstead()
        assertFalse(vm.askPauseInstead.value)
        assertEquals("paused until the user turns it back on", ShieldState.PausedByUser(null), shield.current.value)
        assertFalse(store.state.value!!.hidePeople)
    }

    @Test
    fun `with the switch off any one special case keeps it valid`() {
        val off =
            FilterSettings(
                GenderTarget.WOMEN,
                hidePeople = false,
                coverAds = false,
                coverFirstSponsored = false,
                coverFirstShortVideoStart = false,
            )
        store.state.value = off.copy(coverFirstShortVideoStart = true)
        vm.setCoverFirstSponsored(true)
        vm.setCoverFirstShortVideoStart(false)
        assertFalse(vm.askPauseInstead.value)
        vm.setCoverAds(true)
        vm.setCoverFirstSponsored(false)
        assertFalse(vm.askPauseInstead.value)
        assertEquals(off.copy(coverAds = true), store.state.value)
        vm.setCoverAds(false)
        assertTrue(vm.askPauseInstead.value)
    }

    /** Decision 0059: in cover every change first the full-screen ad is the only special case. */
    @Test
    fun `in cover every change first the switch off needs cover full-screen ads`() {
        store.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.STRICT_EVERYWHERE, hidePeople = false)
        vm.setCoverAds(false)
        assertTrue(vm.askPauseInstead.value)
        assertTrue(store.state.value!!.coverAds)
    }

    /** Decision 0059: a mode with no special case turns the switch on. A mode with one keeps it off. */
    @Test
    fun `a mode change that would leave nothing to do turns the switch on`() {
        store.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        vm.setShieldMode(ShieldMode.STRICT_EVERYWHERE)
        assertFalse("the full-screen ad is left", store.state.value!!.hidePeople)
        vm.setShieldMode(ShieldMode.BLUR)
        assertTrue(store.state.value!!.hidePeople)
        assertEquals(ShieldMode.BLUR, store.state.value!!.shieldMode)
        assertFalse(vm.askPauseInstead.value)
        // Blur after it shows has no special case: the switch cannot go off there.
        vm.setHidePeople(false)
        assertTrue(vm.askPauseInstead.value)
    }

    /** Settings stored before decision 0059 may have the switch off in Blur after it shows. They read as on and stay stored. */
    @Test
    fun `stored switch-off settings with no special case read as on`() {
        val stored = FilterSettings(GenderTarget.WOMEN, hidePeople = false, shieldMode = ShieldMode.BLUR)
        store.state.value = stored
        val vm = SettingsViewModel(store)
        assertTrue(
            vm.state.value.settings!!
                .hidePeople,
        )
        vm.setCoverProtectedScreens(true)
        assertEquals(stored.copy(coverProtectedScreens = true), store.state.value)
    }

    /** Decision 0060: Android 11 to 13 cover full-screen ads with a peek, so the switch can go off while that row is on. */
    @Test
    fun `on Android 11 to 13 hide people can go off only while full-screen ads are covered`() {
        val vm = SettingsViewModel(store, sdkInt = 33)
        assertTrue(vm.adsCanBeCovered)
        vm.setHidePeople(false)
        assertFalse(vm.askPauseInstead.value)
        assertFalse(store.state.value!!.hidePeople)
        // The last special case there: Cover full-screen ads cannot go off now.
        vm.setCoverAds(false)
        assertTrue(vm.askPauseInstead.value)
        assertTrue(store.state.value!!.coverAds)
        vm.keepOn()
        // Reels and Sponsored posts are no special case there.
        vm.setCoverFirstShortVideoStart(false)
        vm.setCoverFirstSponsored(false)
        assertFalse(vm.askPauseInstead.value)
        vm.setShieldMode(ShieldMode.BLUR)
        assertTrue("Blur after it shows has no special case", store.state.value!!.hidePeople)
    }

    /** Decision 0011 fallback: a build that may not cover ads (AD_COVER_ALLOWED false). */
    @Test
    fun `without ad covering hide people cannot go off, and the stored choices stay`() {
        val adsOnly = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        store.state.value = adsOnly
        val vm = SettingsViewModel(store, adCoverAllowed = false)
        assertFalse(vm.adsCanBeCovered)
        assertTrue("risky moments still work on Android 14", vm.coverFirstSupported)
        val shown = vm.state.value.settings!!
        assertTrue(shown.hidePeople)
        assertFalse(shown.coverAds)
        vm.setHidePeople(false)
        assertTrue(vm.askPauseInstead.value)
        vm.keepOn()
        // Decision 0059: the switch reads as on, so another row can change. Hide people stays stored as it was.
        vm.setCoverFirstShortVideoStart(false)
        assertFalse(vm.askPauseInstead.value)
        assertEquals("stored settings keep the user's choices", adsOnly.copy(coverFirstShortVideoStart = false), store.state.value)
    }
}
