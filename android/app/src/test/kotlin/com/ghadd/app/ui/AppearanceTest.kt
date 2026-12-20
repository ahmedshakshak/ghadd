package com.ghadd.app.ui

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.SharedPreferencesAppPrefs
import com.ghadd.app.data.darkAppearance
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.ui.settings.AppearanceScreen
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.app.ui.theme.ThemeChoice
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Appearance setting: phone's setting, light or dark (decision 0045, amended). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class AppearanceTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val prefs = FakeAppPrefs()
    private val applied = mutableListOf<Int>()
    private val vm =
        SettingsViewModel(FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)), appPrefs = prefs, applyNightMode = {
            applied +=
                it
        })

    private fun text(value: String) = compose.onNodeWithText(value)

    @Test
    fun `the default is the phone's setting and a change is stored and applied`() {
        assertEquals(ThemeChoice.SYSTEM, vm.state.value.theme)
        vm.setTheme(ThemeChoice.DARK)
        assertEquals(ThemeChoice.DARK, vm.state.value.theme)
        assertEquals(ThemeChoice.DARK, prefs.state.value.themeChoice)
        assertEquals(listOf(AppCompatDelegate.MODE_NIGHT_YES), applied)
    }

    /** Decision 0058: the floating pause button follows the Appearance choice, at once. */
    @Test
    fun `the choice maps to dark, light or the phone for Ghadd's floating views`() =
        runTest {
            assertEquals(null, ThemeChoice.SYSTEM.dark)
            assertEquals(false, ThemeChoice.LIGHT.dark)
            assertEquals(true, ThemeChoice.DARK.dark)
            // Old installs follow the phone.
            assertEquals(null, ThemeChoice.fromStored(null).dark)
            val seen = mutableListOf<Boolean?>()
            val job = launch(UnconfinedTestDispatcher(testScheduler)) { prefs.darkAppearance().toList(seen) }
            vm.setTheme(ThemeChoice.DARK)
            vm.setTheme(ThemeChoice.LIGHT)
            // The same choice again says nothing new.
            vm.setTheme(ThemeChoice.LIGHT)
            vm.setTheme(ThemeChoice.SYSTEM)
            assertEquals(listOf(null, true, false, null), seen)
            job.cancel()
        }

    @Test
    fun `the stored choice survives a new preferences object`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(ThemeChoice.SYSTEM, SharedPreferencesAppPrefs(context).state.value.themeChoice)
        SharedPreferencesAppPrefs(context).update { it.copy(themeChoice = ThemeChoice.LIGHT) }
        assertEquals(ThemeChoice.LIGHT, SharedPreferencesAppPrefs(context).state.value.themeChoice)
    }

    @Test
    fun `each choice maps to its night mode`() {
        assertEquals(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, ThemeChoice.SYSTEM.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_NO, ThemeChoice.LIGHT.nightMode)
        assertEquals(AppCompatDelegate.MODE_NIGHT_YES, ThemeChoice.DARK.nightMode)
    }

    @Test
    fun `a missing or unknown stored name reads as the phone's setting`() {
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromStored(null))
        assertEquals(ThemeChoice.SYSTEM, ThemeChoice.fromStored("SEPIA"))
        assertEquals(ThemeChoice.DARK, ThemeChoice.fromStored("DARK"))
    }

    @Test
    fun `the row shows the current choice and opens the choices`() {
        var opened = false
        prefs.update { it.copy(themeChoice = ThemeChoice.LIGHT) }
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation(appearance = { opened = true })) } }
        text("Appearance").assertIsDisplayed()
        text("Light").assertIsDisplayed()
        text("Appearance").performClick()
        assertEquals(true, opened)
    }

    @Test
    fun `the choices select and apply in English`() {
        compose.setContent { GhaddTheme { AppearanceScreen(vm, onBack = {}) } }
        text("Phone's setting").assertIsSelected()
        text("Dark").performClick()
        text("Dark").assertIsSelected()
        text("Light").performClick()
        text("Light").assertIsSelected()
        assertEquals(listOf(AppCompatDelegate.MODE_NIGHT_YES, AppCompatDelegate.MODE_NIGHT_NO), applied)
    }

    @Test
    @Config(qualifiers = "ar-rSA-w411dp-h2400dp")
    fun `the row and choices read in Arabic`() {
        compose.setContent { GhaddTheme { AppearanceScreen(vm, onBack = {}) } }
        text("المظهر").assertIsDisplayed()
        text("حسب إعداد الهاتف").assertIsSelected()
        text("فاتح").assertIsDisplayed()
        text("داكن").performClick()
        text("داكن").assertIsSelected()
        assertEquals(ThemeChoice.DARK, prefs.state.value.themeChoice)
    }

    @Test
    @Config(qualifiers = "ar-rSA-w411dp-h2400dp")
    fun `the settings row shows the Arabic title and choice`() {
        prefs.update { it.copy(themeChoice = ThemeChoice.DARK) }
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        text("المظهر").assertIsDisplayed()
        text("داكن").assertIsDisplayed()
    }
}
