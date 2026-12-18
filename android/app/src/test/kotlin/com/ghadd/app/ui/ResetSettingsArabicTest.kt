package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.settings.RESET_FILTER_TAG
import com.ghadd.app.ui.settings.RESET_SHIELD_TAG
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

/** Decision 0054: the reset rows and dialogs in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class ResetSettingsArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    @Test
    fun `the reset rows and dialogs read in Arabic`() {
        val vm = SettingsViewModel(FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)), shield = FakeShieldStatus(true))
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        compose.onNodeWithTag(RESET_SHIELD_TAG).performScrollTo()
        compose.onNodeWithText("إعادة ضبط إعدادات ستر الشاشة").assertIsDisplayed().performClick()
        compose.onNodeWithText("إعادة ضبط إعدادات ستر الشاشة؟").assertIsDisplayed()
        compose.onNodeWithText("مسح قوائمي أيضًا").assertIsDisplayed()
        compose.onNodeWithText("تُفرَّغ «التطبيقات المستثناة من ستر الشاشة».").assertIsDisplayed()
        compose.onNodeWithText("إعادة الضبط").assertIsDisplayed()
        compose.onNodeWithText("إلغاء").performClick()
        compose.onNodeWithTag(RESET_FILTER_TAG).performScrollTo()
        compose.onNodeWithText("إعادة ضبط إعدادات حجب المواقع").assertIsDisplayed().performClick()
        compose.onNodeWithText("إعادة ضبط إعدادات حجب المواقع؟").assertIsDisplayed()
        compose.onNodeWithText("إلغاء").performClick()
    }
}
