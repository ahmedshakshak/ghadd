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
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.AdWithNobody
import com.ghadd.core.model.CloseButtonDelay
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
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
        text("Hole over the ad's X").performClick()
        text("Corner peek after 5 s").performClick()
        text("Sponsored posts").performClick()
        text("Start of Reels and Shorts").performClick()
        compose.waitForIdle()
        val s = settings.state.value!!
        assertEquals(CloseButtonDelay.TEN, s.closeButtonDelay)
        assertEquals(AdWithNobody.KEEP_COVERED, s.adWithNobody)
        assertEquals(false, s.adCloseHole)
        assertEquals(false, s.adCornerPeek)
        assertEquals(false, s.coverFirstSponsored)
        assertEquals(false, s.coverFirstShortVideoStart)
    }

    /** Decision 0053: Safety check first follows the mode until the user flips it. */
    @Test
    fun `safety check first is on in cover-first modes and follows the mode until flipped`() {
        show()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsEnabled()
        text("Safety check first").assertIsDisplayed()
        text("Follows How the shield hides: on in this mode.").assertIsDisplayed()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.safetyCheckFirst)
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsOff()
        assertEquals(0, count("Follows How the shield hides: on in this mode."))
        // The choice stays when the mode changes.
        settings.state.value = settings.state.value!!.copy(shieldMode = ShieldMode.STRICT_EVERYWHERE)
        compose.waitForIdle()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).assertIsOff()
    }

    @Test
    fun `safety check first is off by default in blur after it shows`() {
        settings.state.value = FilterSettings(GenderTarget.MEN, shieldMode = ShieldMode.BLUR)
        show()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsOff()
        text("Follows How the shield hides: off in this mode.").assertIsDisplayed()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.safetyCheckFirst)
    }

    @Test
    fun `safety check first is dimmed under all people, with a note`() {
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = true)
        show()
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsNotEnabled()
        assertEquals("Safety check first, Light mode and Cover the rest", 3, count(NEEDS_GENDER))
    }

    /** Decision 0055: light mode for slow phones, Automatic by default. */
    @Test
    fun `light mode is automatic by default and each choice is stored`() {
        show()
        compose.onNodeWithTag(LIGHT_MODE_TAG).performScrollTo()
        text("Light mode").assertIsDisplayed()
        text("For slower phones: checks faces only, and only the 2 biggest people.").assertIsDisplayed()
        text("Automatic turns it on when one gender check takes more than 150 ms.").assertIsDisplayed()
        text("Automatic").assertIsSelected()
        // The shield has not measured this phone yet.
        assertEquals(0, count("Light mode is on now. One gender check takes 1614 ms on this phone."))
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
        text("Light mode is on now. One gender check takes 1614 ms on this phone.").assertIsDisplayed()
        shield.genderMillis.value = 39L
        compose.waitForIdle()
        text("Light mode is off now. One gender check takes 39 ms on this phone.").assertIsDisplayed()
        settings.state.value = settings.state.value!!.copy(lightMode = LightMode.ON)
        compose.waitForIdle()
        text("Light mode is on now. One gender check takes 39 ms on this phone.").assertIsDisplayed()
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
        settings.state.value = FilterSettings(GenderTarget.WOMEN, coverAds = false)
        show()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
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

    @Test
    fun `cover ads cannot go off while hide people is off`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show()
        compose.onNodeWithTag(COVER_ADS_TAG).performScrollTo().performClick()
        compose.onNodeWithText("The shield would do nothing").assertIsDisplayed()
        compose.onNodeWithText("Keep it on").performClick()
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsOn()
    }

    @Test
    fun `with hide people off the rows about people are dimmed with a note`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show()
        // An ad is kept covered to the end: there is no person check.
        text("Show it").assertIsNotEnabled()
        text("Keep it covered to the end").assertIsNotEnabled()
        assertEquals("ad, Reels, Safety check first, Light mode and Cover the rest notes", 5, count("Needs Hide people."))
        compose.onNodeWithTag(SAFETY_CHECK_TAG).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(COVER_REST_TAG).performScrollTo().assertIsNotEnabled()
        text("Automatic").assertIsNotEnabled()
        // The X hole, the corner peek and the delay still apply.
        text("Hole over the ad's X").assertIsEnabled()
        text("Corner peek after 5 s").assertIsEnabled()
        text("10 s").assertIsEnabled()
        // Decision 0047, amended 2026-12-18: Sponsored posts are covered in the ads-only mode too, in every mode.
        text("Sponsored posts").assertIsEnabled()
        text("Start of Reels and Shorts").assertIsNotEnabled()
        text("Sponsored posts").performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.coverFirstSponsored)
    }

    @Test
    fun `with hide people off the sponsored row works in every mode`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false, shieldMode = ShieldMode.BLUR)
        show()
        text("Sponsored posts").assertIsEnabled()
        text("Start of Reels and Shorts").assertIsNotEnabled()
        assertEquals(0, count("Only in Cover risky moments first. You can change it in How the shield hides."))
    }

    @Test
    fun `with hide people off Settings dims who to hide, sensitivity and how the shield hides`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show { SettingsScreen(it, SettingsNavigation()) }
        text("Women").assertIsNotEnabled()
        text("How the shield hides").assertIsNotEnabled()
        assertTrue(count("Needs Hide people, in Advanced.") >= 3)
        text("Apps the shield ignores").assertIsEnabled()
        text("Covers only full-screen ads and Sponsored posts").assertIsDisplayed()
    }

    @Test
    fun `with cover ads off the ad rows are dimmed`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, coverAds = false)
        show()
        text("Show it").assertIsNotEnabled()
        text("Hole over the ad's X").assertIsNotEnabled()
        text("Corner peek after 5 s").assertIsNotEnabled()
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
        // Hide people can still go off: then the mode does not apply and ads are covered.
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.hidePeople)
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsEnabled()
    }

    @Test
    fun `android 11 to 13 cannot cover ads, so the ad and risky rows say so`() {
        show(sdkInt = 33)
        compose.onNodeWithTag(COVER_ADS_TAG).assertIsNotEnabled()
        assertEquals("the ad switch and both risky-moment rows", 3, count("Needs Android 14 or newer."))
        text("Sponsored posts").assertIsNotEnabled()
    }

    // Decision 0011 fallback: a build that may not cover ads (AD_COVER_ALLOWED false).

    @Test
    fun `without ad covering the ad rows and the sponsored row are gone`() {
        show(adCoverAllowed = false)
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).assertIsOn()
        compose.onNodeWithTag(COVER_ADS_TAG).assertDoesNotExist()
        for (row in listOf("Full-screen ads", "When an ad has nobody to hide", "Hole over the ad's X", "Corner peek after 5 s")) {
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
                "This copy of Ghadd does not cover ads, so without Hide people the shield does nothing. " +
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
        text("Blurs in normal use. Covers first at risky moments, such as the start of Reels and Shorts.").assertIsDisplayed()
        compose.onNodeWithText("Blurs in normal use. Covers first at risky moments, such as full-screen ads.").assertDoesNotExist()
    }
}
