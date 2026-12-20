package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.ui.settings.COVER_LOOK_PREVIEW_TAG
import com.ghadd.app.ui.settings.COVER_LOOK_STRENGTH_TAG
import com.ghadd.app.ui.settings.PreviewLook
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.ShieldModeScreen
import com.ghadd.app.ui.settings.previewLook
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.FrostAvailability
import com.ghadd.core.model.FrostStrength
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0061: "How covers look" on the How the shield hides screen. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class CoverLookTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private fun show(
        settings: FilterSettings,
        availability: FrostAvailability = FrostAvailability.AVAILABLE,
    ): FakeSettingsStore {
        val store = FakeSettingsStore(settings)
        val vm = SettingsViewModel(store)
        compose.setContent { GhaddTheme { ShieldModeScreen(vm, frostAvailability = { availability }) {} } }
        return store
    }

    @Test
    fun `the cover-first modes offer solid, picked by default, and no slider`() {
        show(FilterSettings(GenderTarget.WOMEN))
        compose.onNodeWithText("How covers look").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Solid").assertIsSelected()
        compose.onNodeWithText("A calm solid colour. Nothing shows through.").assertIsDisplayed()
        compose.onNodeWithText("Frosted").assertIsDisplayed()
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(COVER_LOOK_PREVIEW_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `blur after it shows offers the coarse blur instead of solid`() {
        show(FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR))
        compose.onNodeWithText("Coarse blur").performScrollTo().assertIsSelected()
        compose.onNodeWithText("People get a coarse blur. Other covers are solid.").assertIsDisplayed()
        compose.onNodeWithText("Solid").assertDoesNotExist()
    }

    @Test
    fun `picking frosted stores it and shows the strength slider`() {
        val store = show(FilterSettings(GenderTarget.WOMEN))
        compose.onNodeWithText("Frosted").performScrollTo().performClick()
        assertEquals(CoverLook.FROSTED, store.state.value!!.coverLook)
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Even the lightest stop hides faces and body shapes.").assertIsDisplayed()
        compose.onNodeWithText("Solid").performScrollTo().performClick()
        assertEquals(CoverLook.STANDARD, store.state.value!!.coverLook)
    }

    @Test
    fun `without blur the slider is dimmed and the preview says why`() {
        show(FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.FROSTED), FrostAvailability.OFF_ON_PHONE)
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).performScrollTo().assertIsNotEnabled()
        compose
            .onNodeWithText("Frosted is not available on this phone now. Until it is, covers look as with Solid.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `android 11 and battery saver say so`() {
        show(FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR, coverLook = CoverLook.FROSTED), FrostAvailability.OLD_ANDROID)
        compose
            .onNodeWithText("Frosted is not available on this phone. It needs Android 12 or newer. Covers look as with Coarse blur.")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `the preview draws the look the shield shows now`() {
        val off = FrostAvailability.BATTERY_SAVER
        val on = FrostAvailability.AVAILABLE
        assertEquals(PreviewLook.FROSTED, previewLook(CoverLook.FROSTED, ShieldMode.SMART_STRICT, on))
        assertEquals(PreviewLook.FROSTED, previewLook(CoverLook.FROSTED, ShieldMode.BLUR, on))
        assertEquals(PreviewLook.SOLID, previewLook(CoverLook.FROSTED, ShieldMode.SMART_STRICT, off))
        assertEquals(PreviewLook.COARSE, previewLook(CoverLook.FROSTED, ShieldMode.BLUR, off))
        assertEquals(PreviewLook.SOLID, previewLook(CoverLook.STANDARD, ShieldMode.STRICT_EVERYWHERE, on))
        assertEquals(PreviewLook.COARSE, previewLook(CoverLook.STANDARD, ShieldMode.BLUR, on))
    }

    @Test
    fun `the strength is stored inside its range`() {
        val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.FROSTED))
        val vm = SettingsViewModel(store)
        vm.setFrostStrength(80)
        assertEquals(80, store.state.value!!.frostStrength)
        vm.setFrostStrength(250)
        assertEquals(FrostStrength.MAX, store.state.value!!.frostStrength)
        vm.setFrostStrength(-3)
        assertEquals(FrostStrength.MIN, store.state.value!!.frostStrength)
        vm.resetShield(clearLists = false)
        assertEquals(CoverLook.STANDARD, store.state.value!!.coverLook)
        assertEquals(FrostStrength.DEFAULT, store.state.value!!.frostStrength)
    }
}
