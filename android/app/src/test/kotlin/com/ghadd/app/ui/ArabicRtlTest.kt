package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.R
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h891dp")
class ArabicRtlTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `app name and onboarding use Arabic and a right-to-left layout`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals("غضّ: حارس البصر", context.getString(R.string.app_name))
        assertEquals(android.view.View.LAYOUT_DIRECTION_RTL, context.resources.configuration.layoutDirection)
        val vm = OnboardingViewModel(FakeSettingsStore(), FakeAppPrefs(), InMemoryProtectionController(), FakeShieldStatus())
        compose.setContent {
            GhaddTheme { OnboardingScreen(vm, requestVpnPermission = {}, openAccessibilitySettings = {}, onFinished = {}) }
        }
        compose.onNodeWithText("العربية").assertIsSelected()
        compose.onNodeWithText("النساء").performClick()
        compose.onNodeWithText("متابعة").assertIsDisplayed().performClick()
        compose.onNodeWithText("احجب المواقع الضارة").assertIsDisplayed()
        compose.onNodeWithText("أوافق، شغّله").assertIsDisplayed()
    }
}
