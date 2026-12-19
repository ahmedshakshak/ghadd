package com.ghadd.app.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.showPauseButtonAgain
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.ShieldActionReceiver
import com.ghadd.app.ui.settings.PAUSE_BUTTON_TAG
import com.ghadd.app.ui.settings.RESET_CONFIRM_TAG
import com.ghadd.app.ui.settings.RESET_SHIELD_TAG
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.pause.QuickPause
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.minutes

/** Decision 0058: the floating pause button's switch in Settings, and what brings a hidden button back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class PauseButtonSettingsTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))

    private fun open(): SettingsViewModel {
        val vm = SettingsViewModel(settings, shield = FakeShieldStatus(true))
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        return vm
    }

    @Test
    fun `the switch sits in the Screen shield group, on by default, with its description`() {
        open()
        val row = compose.onNodeWithTag(PAUSE_BUTTON_TAG).performScrollTo()
        row.assertIsDisplayed().assertIsOn().assertHeightIsAtLeast(48.dp)
        assertEquals(Role.Switch, row.fetchSemanticsNode().config[SemanticsProperties.Role])
        compose.onNodeWithText("Floating pause button").assertIsDisplayed()
        compose
            .onNodeWithText("A small button over other apps. One tap pauses the shield for 15 minutes. The next tap turns it back on.")
            .assertIsDisplayed()
        compose.onNodeWithText("Drag it to the X to hide it until you open Ghadd again.").assertIsDisplayed()
    }

    @Test
    fun `the switch turns the button off and on, and stores it`() {
        open()
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.pauseButton)
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).assertIsOff().performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.pauseButton)
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).assertIsOn()
    }

    @Test
    fun `it also works with Hide people off, so the switch is never dimmed`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        open()
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(false, settings.state.value!!.pauseButton)
    }

    @Test
    fun `switching it on brings back a button that went to the X`() {
        val vm = SettingsViewModel(settings)
        settings.state.value = settings.state.value!!.withPauseButtonOnX()
        vm.setPauseButton(true)
        assertEquals(true, settings.state.value!!.pauseButtonShown)
        assertEquals(false, settings.state.value!!.pauseButtonHidden)
        vm.setPauseButton(false)
        assertEquals(false, settings.state.value!!.pauseButtonShown)
    }

    @Test
    fun `opening Ghadd brings back a button that went to the X, but never one that is switched off`() =
        runTest {
            val onX = FilterSettings(GenderTarget.WOMEN).withPauseButtonOnX()
            settings.state.value = onX
            settings.showPauseButtonAgain()
            assertEquals(true, settings.state.value!!.pauseButtonShown)
            // Switched off: opening Ghadd changes nothing.
            val off = onX.copy(pauseButton = false)
            settings.state.value = off
            settings.showPauseButtonAgain()
            assertEquals(false, settings.state.value!!.pauseButtonShown)
            assertEquals(false, settings.state.value!!.pauseButton)
            // Before first run there are no settings, and none are made.
            val empty = FakeSettingsStore(null)
            empty.showPauseButtonAgain()
            assertNull(empty.state.value)
        }

    @Test
    fun `reset screen shield settings switches the button back on`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, pauseButton = false, pauseButtonHidden = true)
        open()
        compose.onNodeWithTag(RESET_SHIELD_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(RESET_CONFIRM_TAG).performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value!!.pauseButton)
        assertEquals(true, settings.state.value!!.pauseButtonShown)
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).performScrollTo().assertIsOn()
    }

    @Test
    fun `the notification and the floating button pause for the same 15 minutes`() {
        assertEquals(15.minutes, QuickPause.DURATION)
        assertEquals(QuickPause.DURATION, ShieldActionReceiver.NOTIFICATION_PAUSE)
    }
}
