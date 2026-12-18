package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Change request 2 (2026-12-18): the Recent activity row says when recording is off. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class ActivityRecordingSettingsTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))

    @Test
    fun `the recent activity row says when recording is off`() {
        val vm = SettingsViewModel(settings)
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        compose.onNodeWithText("Sites the filter blocked. Allow one from here.").performScrollTo().assertIsDisplayed()
        settings.state.value = FilterSettings(GenderTarget.WOMEN, recordActivity = false)
        compose.onNodeWithText("Recording is off. The site filter still works.").performScrollTo().assertIsDisplayed()
    }
}
