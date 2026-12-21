package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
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
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.ShieldModeScreen
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.BlurStrength
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private fun show(settings: FilterSettings): FakeSettingsStore {
        val store = FakeSettingsStore(settings)
        val vm = SettingsViewModel(store)
        compose.setContent { GhaddTheme { ShieldModeScreen(vm) {} } }
        return store
    }

    @Test
    fun `the cover-first modes pick solid by default, with no slider`() {
        show(FilterSettings(GenderTarget.WOMEN))
        compose.onNodeWithText("How covers look").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Solid").assertIsSelected()
        compose.onNodeWithText("A calm solid colour. Nothing shows through.").assertIsDisplayed()
        compose.onNodeWithText("Blurred").assertIsDisplayed()
        compose.onNodeWithText("What is behind a cover shows heavily blurred. It updates a few times a second.").assertIsDisplayed()
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).assertDoesNotExist()
        compose.onNodeWithTag(COVER_LOOK_PREVIEW_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `blur after it shows picks blurred by default, with the slider`() {
        show(FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.BLUR))
        compose.onNodeWithText("Blurred").performScrollTo().assertIsSelected()
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Even the lightest stop hides faces and body shapes.").assertIsDisplayed()
        compose.onNodeWithTag(COVER_LOOK_PREVIEW_TAG).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `picking a look stores it and shows or hides the slider`() {
        val store = show(FilterSettings(GenderTarget.WOMEN))
        compose.onNodeWithText("Blurred").performScrollTo().performClick()
        assertEquals(CoverLook.BLURRED, store.state.value!!.coverLook)
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Solid").performScrollTo().performClick()
        assertEquals(CoverLook.SOLID, store.state.value!!.coverLook)
        compose.onNodeWithTag(COVER_LOOK_STRENGTH_TAG).assertDoesNotExist()
    }

    @Test
    fun `the strength is stored inside its range, and reset brings back the defaults`() {
        val store = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.BLURRED))
        val vm = SettingsViewModel(store)
        vm.setBlurStrength(80)
        assertEquals(80, store.state.value!!.blurStrength)
        vm.setBlurStrength(250)
        assertEquals(BlurStrength.MAX, store.state.value!!.blurStrength)
        vm.setBlurStrength(-3)
        assertEquals(BlurStrength.MIN, store.state.value!!.blurStrength)
        vm.resetShield(clearLists = false)
        assertNull(store.state.value!!.coverLook)
        assertEquals(BlurStrength.DEFAULT, store.state.value!!.blurStrength)
    }
}
