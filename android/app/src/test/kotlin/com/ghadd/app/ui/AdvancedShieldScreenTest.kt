package com.ghadd.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.settings.AdvancedShieldScreen
import com.ghadd.app.ui.settings.COVER_ADS_TAG
import com.ghadd.app.ui.settings.COVER_REST_TAG
import com.ghadd.app.ui.settings.HIDE_PEOPLE_TAG
import com.ghadd.app.ui.settings.LIGHT_MODE_TAG
import com.ghadd.app.ui.settings.SAFETY_CHECK_TAG
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.ShieldModeScreen
import com.ghadd.app.ui.settings.WAYS_OUT_SEEN_TAG
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
import com.ghadd.core.model.LightMode
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings, then Screen shield, then Advanced (decision 0047). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class AdvancedShieldScreenTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val shield = FakeShieldStatus(true)

    private fun show(
        sdkInt: Int = 34,
        adCoverAllowed: Boolean = true,
        content: @Composable (SettingsViewModel) -> Unit = { AdvancedShieldScreen(it, onBack = {}) },
    ): SettingsViewModel {
        val vm = SettingsViewModel(settings, sdkInt = sdkInt, shield = shield, adCoverAllowed = adCoverAllowed)
        compose.setContent { GhaddTheme { content(vm) } }
        return vm
    }

    private fun text(value: String) = compose.onNodeWithText(value).performScrollTo()

    private companion object {
        const val NEEDS_GENDER = "Needs Women or Men in Who to hide. All people hides everyone at once."
        const val RISKY = "At risky moments, people stay covered until Ghadd is sure, even when this is off."
        const val WAYS_OUT =
            "The shield opens a hole over the ad's X. The four corners open after 5 s, but never over a hidden person."
        const val SWITCH_DESC =
            "Off: people are still hidden in full-screen ads, Reels and Shorts, and Sponsored posts, if those are on."
        const val SMART_BODY =
            "Without Hide people while scrolling, the shield checks people only in full-screen ads, Reels and Shorts, " +
                "and Sponsored posts. None of them is on now, so the shield would do nothing. " +
                "You can pause the shield instead, until you turn it back on."
        const val BLUR_BODY =
            "Blur after it shows has no risky moments, so without Hide people while scrolling the shield would do nothing. " +
                "You can pause the shield instead, until you turn it back on."

        /** Decision 0059: the switch off with no special case left. The app never stores it; tests start one step before. */
        val NO_SPECIAL_CASE =
            FilterSettings(
                GenderTarget.WOMEN,
                hidePeople = false,
                coverAds = false,
                coverFirstSponsored = false,
                coverFirstShortVideoStart = false,
            )
    }

    private fun count(value: String) = compose.onAllNodesWithText(value, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun `the close-button delay moved from Settings to Advanced`() {
        var opened = false
        show { SettingsScreen(it, SettingsNavigation(advanced = { opened = true })) }
        compose.onNodeWithText("Show an ad's close button after").assertDoesNotExist()
        text("Hides people and covers full-screen ads").assertIsDisplayed()
        text("Advanced").performClick()
        assertTrue(opened)
    }

    @Test
    fun `every part is on by default and each switch is stored`() {
        show()
        compose.onNodeWithText("Advanced shield settings").assertIsDisplayed()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsOn()
        text("Show an ad's close button after").assertIsDisplayed()
        text("10 s").performClick()
        text("Keep it covered to the end").performClick()
        text("Sponsored posts").performClick()
        text("Start of Reels and Shorts").performClick()
        compose.waitForIdle()
        val s = settings.state.value!!
        assertEquals(CloseButtonDelay.TEN, s.closeButtonDelay)
        assertEquals(AdWithNobody.KEEP_COVERED, s.adWithNobody)
        assertEquals(false, s.coverFirstSponsored)
        assertEquals(false, s.coverFirstShortVideoStart)
    }

    /** Decision 0053: Safety check first follows the mode until the user flips it. */
    @Test
    fun `safety check first is on in cover every change first and follows the mode until flipped`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.STRICT_EVERYWHERE)
        show { ShieldModeScreen(it, onBack = {}) }
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsEnabled()
        text("Safety check first").assertIsDisplayed()
        text("On by default in this mode.").assertIsDisplayed()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.safetyCheckFirst)
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsOff()
        assertEquals(0, count("On by default in this mode."))
        // The choice stays when the mode changes.
        settings.state.value = settings.state.value!!.copy(shieldMode = ShieldMode.SMART_STRICT)
        compose.waitForIdle()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsOff()
    }

    @Test
    fun `safety check first is off by default in cover risky moments first`() {
        settings.state.value = FilterSettings(GenderTarget.MEN, shieldMode = ShieldMode.SMART_STRICT)
        show { ShieldModeScreen(it, onBack = {}) }
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsOff()
        text("Off by default in this mode.").assertIsDisplayed()
        text(RISKY).assertIsDisplayed()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.safetyCheckFirst)
    }

    @Test
    fun `safety check first is dimmed under all people, with a note`() {
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = true)
        show { ShieldModeScreen(it, onBack = {}) }
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsNotEnabled()
        assertEquals(1, count(NEEDS_GENDER))
    }

    /** Moved to How the shield hides (2026-12-22). */
    @Test
    fun `advanced no longer has safety check first`() {
        show()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertDoesNotExist()
    }

    @Test
    fun `the note on risky moments shows only in cover risky moments first`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR)
        show { ShieldModeScreen(it, onBack = {}) }
        assertEquals(0, count(RISKY))
    }

    /** Decision 0047, amended 2026-12-22: the hole over the X and the corner peek are always on. */
    @Test
    fun `the ways to close an ad have no switch`() {
        show()
        text(WAYS_OUT).assertIsDisplayed()
        compose.onNodeWithTag(WAYS_OUT_SEEN_TAG).assertDoesNotExist()
    }

    @Test
    fun `a user who had turned off a way to close an ad is told it is back, until OK`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, adCornerPeek = false)
        show()
        text("The ways to close an ad are always on now").assertIsDisplayed()
        compose.onNodeWithTag(WAYS_OUT_SEEN_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(WAYS_OUT_SEEN_TAG).assertDoesNotExist()
        assertEquals(FilterSettings(GenderTarget.WOMEN), settings.state.value)
    }

    /** Decision 0055: light mode for slow phones, Automatic by default. */
    @Test
    fun `light mode is automatic by default and each choice is stored`() {
        show()
        compose.onNodeWithTag(LIGHT_MODE_TAG).performScrollTo()
        text("Light mode").assertIsDisplayed()
        text("For slower phones: checks faces only, and only the 2 biggest people.").assertIsDisplayed()
        text("Automatic turns it on when this is a slow phone.").assertIsDisplayed()
        text("Automatic").assertIsSelected()
        // The shield has not measured this phone yet.
        assertEquals(0, count("Light mode is on now: this is a slow phone."))
        text("On").performClick()
        compose.waitForIdle()
        assertEquals(LightMode.ON, settings.state.value!!.lightMode)
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsEnabled()
        text("Off").performClick()
        compose.waitForIdle()
        assertEquals(LightMode.OFF, settings.state.value!!.lightMode)
        // Light mode Off checks everyone: Cover the rest does nothing.
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsNotEnabled()
        text("Light mode is Off, so Ghadd checks everyone.").assertIsDisplayed()
        text("Automatic").performClick()
        compose.waitForIdle()
        assertEquals(LightMode.AUTOMATIC, settings.state.value!!.lightMode)
    }

    @Test
    fun `the light mode row says whether light mode is on for this phone now`() {
        shield.genderMillis.value = 1614L
        show()
        text("Light mode is on now: this is a slow phone.").assertIsDisplayed()
        shield.genderMillis.value = 39L
        compose.waitForIdle()
        text("Light mode is off now: this phone is fast enough.").assertIsDisplayed()
        settings.state.value = settings.state.value!!.copy(lightMode = LightMode.ON)
        compose.waitForIdle()
        assertEquals("the user chose On", 0, count("Light mode is on now: this is a slow phone."))
        assertEquals(0, count("Light mode is off now: this phone is fast enough."))
    }

    /** Row 29: the 78 MB download is no surprise. */
    @Test
    fun `the light mode row says where the faster model's download is`() {
        show()
        assertEquals(0, compose.onAllNodesWithText("faster model", substring = true).fetchSemanticsNodes().size)

        fun shows(
            phase: GpuDownloadPhase,
            line: String,
            bytes: Long? = null,
        ) {
            shield.download.value = GpuDownloadStatus(phase, bytes = bytes, size = 78_000_000L)
            compose.waitForIdle()
            text(line).assertIsDisplayed()
        }
        shows(GpuDownloadPhase.WAITING_FOR_WIFI, "A faster model (78 MB) downloads when this phone is on Wi-Fi.")
        shows(GpuDownloadPhase.DOWNLOADING, "Downloading a faster model: 12 of 78 MB.", bytes = 12_100_000L)
        shows(GpuDownloadPhase.DOWNLOADED, "The faster model (78 MB) is on this phone.")
        shows(GpuDownloadPhase.FAILED, "The faster model (78 MB) did not download. Ghadd tries again later.")
        shield.download.value = GpuDownloadStatus(GpuDownloadPhase.NOT_NEEDED, size = 78_000_000L)
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithText("faster model", substring = true).fetchSemanticsNodes().size)
    }

    /** Decision 0055: Cover the rest follows the mode until the user flips it, as Safety check first does. */
    @Test
    fun `cover the rest follows the mode until flipped`() {
        show()
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithTag(COVER_REST_TAG).assertIsEnabled()
        text("Cover the rest").assertIsDisplayed()
        text("Light mode checks only the 2 biggest people. On: everyone else stays covered. Off: everyone else shows.").assertIsDisplayed()
        text("Follows How the shield hides: covered in this mode.").assertIsDisplayed()
        compose.onNodeWithTag(COVER_REST_TAG).performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.coverRest)
        compose.onNodeWithTag(COVER_REST_TAG).assertIsOff()
        assertEquals(0, count("Follows How the shield hides: covered in this mode."))
        // The choice stays when the mode changes.
        settings.state.value = settings.state.value!!.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE)
        compose.waitForIdle()
        compose.onNodeWithTag(COVER_REST_TAG).assertIsOff()
    }

    @Test
    fun `cover the rest is off by default in blur after it shows`() {
        settings.state.value = FilterSettings(GenderTarget.MEN, shieldMode = ShieldMode.BLUR)
        show()
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsOff()
        text("Follows How the shield hides: shown in this mode.").assertIsDisplayed()
        compose.onNodeWithTag(COVER_REST_TAG).performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.coverRest)
    }

    @Test
    fun `light mode and cover the rest are dimmed under all people`() {
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = true)
        show()
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsNotEnabled()
        text("Automatic").assertIsNotEnabled()
        text("On").assertIsNotEnabled()
    }

    @Test
    fun `switching off the last part asks first, and Pause the shield pauses it`() {
        settings.state.value = NO_SPECIAL_CASE.copy(hidePeople = true)
        show()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose.onNodeWithText(SMART_BODY).assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        compose.onNodeWithText("The shield would do nothing").assertDoesNotExist()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        assertEquals(FakeShieldStatus.RUNNING, shield.current.value)

        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText("Pause the shield").performClick()
        compose.waitForIdle()
        assertEquals(ShieldState.PausedByUser(null), shield.current.value)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsOff()
        assertEquals(true, settings.state.value!!.hidePeople)
    }

    /** Decision 0059: with the switch off, the last special case left cannot go off. */
    @Test
    fun `the last special case cannot go off while the switch is off`() {
        settings.state.value = NO_SPECIAL_CASE.copy(coverFirstShortVideoStart = true)
        show()
        text("Start of Reels and Shorts").performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        assertEquals(true, settings.state.value!!.coverFirstShortVideoStart)
        // With one more special case on, the first can go off.
        text("Sponsored posts").performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.coverFirstSponsored)
        text("Start of Reels and Shorts").performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.coverFirstShortVideoStart)
        compose.onNodeWithTag(COVER_ADS_TAG).performScrollTo().assertIsOff()
        text("Sponsored posts").performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        assertEquals(false, settings.state.value!!.hidePeople)
    }

    @Test
    fun `cover ads cannot go off when it is the last special case`() {
        settings.state.value = NO_SPECIAL_CASE.copy(coverAds = true)
        show()
        compose.onNodeWithTag(COVER_ADS_TAG).performScrollTo().performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsOn()
    }

    @Test
    fun `with the switch off the rows about people are not dimmed`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOff()
        text("Hide people while scrolling").assertIsDisplayed()
        text(SWITCH_DESC).assertIsDisplayed()
        // Ads are checked for people as with the switch on, so the ad choices apply.
        text("Show it").assertIsEnabled()
        text("Keep it covered to the end").assertIsEnabled()
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsEnabled()
        text("Automatic").assertIsEnabled()
        text("10 s").assertIsEnabled()
        text("Sponsored posts").assertIsEnabled()
        text("Start of Reels and Shorts").assertIsEnabled()
        assertEquals(0, count("Needs Hide people."))
        text("Keep it covered to the end").performClick()
        compose.waitForIdle()
        assertEquals(AdWithNobody.KEEP_COVERED, settings.state.value!!.adWithNobody)
    }

    @Test
    fun `with the switch off the risky moments still apply only in cover risky moments first`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false, shieldMode = ShieldMode.STRICT_EVERYWHERE)
        show()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOff()
        text("Sponsored posts").assertIsNotEnabled()
        text("Start of Reels and Shorts").assertIsNotEnabled()
        assertEquals(2, count("Only in Cover risky moments first. You can change it in How the shield hides."))
        // The full-screen ad is its only special case there.
        compose.onNodeWithTag(COVER_ADS_TAG).performScrollTo().performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
    }

    @Test
    fun `with the switch off Settings keeps who to hide, sensitivity, the mode and protected screens usable`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show { SettingsScreen(it, SettingsNavigation()) }
        text("Women").assertIsEnabled()
        text("How the shield hides").assertIsEnabled()
        text("Apps that block screenshots").assertIsEnabled()
        text("Apps the shield ignores").assertIsEnabled()
        text("Hides people at risky moments only").assertIsDisplayed()
        assertEquals(0, count("Needs Hide people, in Advanced."))
        text("Men").performClick()
        compose.waitForIdle()
        assertEquals(GenderTarget.MEN, settings.state.value!!.genderTarget)
    }

    /** Decision 0059: a mode with no special case turns the switch on, so the shield never does nothing. */
    @Test
    fun `picking blur after it shows with the switch off turns it on`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show { ShieldModeScreen(it, onBack = {}) }
        text("Blur after it shows").performClick()
        compose.waitForIdle()
        assertEquals(ShieldMode.BLUR, settings.state.value!!.shieldMode)
        assertEquals(true, settings.state.value!!.hidePeople)
    }

    /** Settings stored before decision 0059 may have the switch off in Blur after it shows. It reads as on. */
    @Test
    fun `stored switch-off settings with no special case read as on, and stay stored`() {
        val stored = FilterSettings(GenderTarget.WOMEN, hidePeople = false, shieldMode = ShieldMode.BLUR)
        settings.state.value = stored
        show()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        assertEquals(stored, settings.state.value)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText(BLUR_BODY).assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        assertEquals(stored, settings.state.value)
    }

    @Test
    fun `with cover ads off the ad rows are dimmed`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, coverAds = false)
        show()
        text("Show it").assertIsNotEnabled()
        text("10 s").assertIsNotEnabled()
        text("Sponsored posts").assertIsEnabled()
    }

    @Test
    fun `risky moments apply only in cover risky moments first`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.STRICT_EVERYWHERE)
        show()
        assertEquals("one note per row", 2, count("Only in Cover risky moments first. You can change it in How the shield hides."))
        text("Sponsored posts").assertIsNotEnabled()
        text("Start of Reels and Shorts").assertIsNotEnabled()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsEnabled()
    }

    @Test
    fun `blur after it shows covers no ads, so the ad switch is dimmed with a note`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR)
        show()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsNotEnabled()
        text("Blur after it shows does not cover ads. You can change it in How the shield hides.").assertIsDisplayed()
        // Decision 0059: Blur after it shows has no special case, so the switch cannot go off.
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText(BLUR_BODY).assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        assertEquals(true, settings.state.value!!.hidePeople)
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsNotEnabled()
    }

    /** Decision 0060: Android 11 to 13 cover full-screen ads with a short peek. Reels and Sponsored posts need Android 14. */
    @Test
    fun `android 11 to 13 cover ads with a peek, so only the risky rows are dimmed`() {
        show(sdkInt = 33)
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsEnabled()
        text("On Android 13 and older the shield lifts the cover for a moment to check the ad. The ad may flash.").assertIsDisplayed()
        for (row in listOf(
            "Show it",
            "Keep it covered to the end",
        )) {
            text(row).assertIsEnabled()
        }
        assertEquals("only the two risky-moment rows", 2, count("Needs Android 14 or newer."))
        text("Sponsored posts").assertIsNotEnabled()
        text("Start of Reels and Shorts").assertIsNotEnabled()
        // Full-screen ads are a special case there, so the switch can go off.
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performScrollTo().performClick()
        assertEquals(false, settings.state.value!!.hidePeople)
    }

    @Test
    fun `android 11 to 13 refuse the switch off when cover full-screen ads is off`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, coverAds = false)
        show(sdkInt = 33)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performScrollTo().performClick()
        compose
            .onNodeWithText(
                "On Android 13 and older, without Hide people while scrolling, the shield checks people only in full-screen ads. " +
                    "Cover full-screen ads is off now, so the shield would do nothing. " +
                    "You can pause the shield instead, until you turn it back on.",
            ).assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        assertEquals(true, settings.state.value!!.hidePeople)
    }

    @Test
    fun `android 11 to 13 in blur after it shows say blur has no risky moments`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR)
        show(sdkInt = 33)
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performScrollTo().performClick()
        compose.onNodeWithText(BLUR_BODY).assertIsDisplayed()
    }

    @Test
    fun `android 14 shows no peek note`() {
        show(sdkInt = 34)
        assertEquals(0, count("On Android 13 and older the shield lifts the cover for a moment to check the ad. The ad may flash."))
    }

    // Decision 0011 fallback: a build that may not cover ads (AD_COVER_ALLOWED false).

    @Test
    fun `without ad covering the ad rows and the sponsored row are gone`() {
        show(adCoverAllowed = false)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        compose.onNodeWithTag(COVER_ADS_TAG).assertDoesNotExist()
        for (row in listOf("Full-screen ads", "When an ad has nobody to hide", WAYS_OUT)) {
            compose.onNodeWithText(row).assertDoesNotExist()
        }
        compose.onNodeWithText("Show an ad's close button after").assertDoesNotExist()
        compose.onNodeWithText("Sponsored posts").assertDoesNotExist()
        text("Start of Reels and Shorts").assertIsEnabled()
        assertEquals(0, count("Needs Android 14 or newer."))
    }

    @Test
    fun `without ad covering hide people cannot go off, as on android 11 to 13`() {
        show(adCoverAllowed = false)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose
            .onNodeWithText(
                "This copy of Ghadd does not cover ads, so Hide people while scrolling stays on. " +
                    "You can pause the shield instead, until you turn it back on.",
            ).assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        assertEquals(true, settings.state.value!!.hidePeople)
    }

    @Test
    fun `without ad covering stored ads-only settings read as hiding people, and stay stored`() {
        val adsOnly = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        settings.state.value = adsOnly
        show(adCoverAllowed = false) { SettingsScreen(it, SettingsNavigation()) }
        text("Women").assertIsEnabled()
        text("How the shield hides").assertIsEnabled()
        text("Hides people. Does not cover ads.").assertIsDisplayed()
        assertEquals(adsOnly, settings.state.value)
    }

    @Test
    fun `without ad covering how the shield hides names no ad`() {
        show(adCoverAllowed = false) { ShieldModeScreen(it, onBack = {}) }
        text(
            "People show until a check finds someone you hide. Covers first at risky moments, such as the start of Reels and Shorts.",
        ).assertIsDisplayed()
        compose
            .onNodeWithText(
                "People show until a check finds someone you hide. Covers first at risky moments, such as full-screen ads.",
            ).assertDoesNotExist()
    }
}
