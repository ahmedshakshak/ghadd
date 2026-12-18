package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.settings.AdvancedShieldScreen
import com.ghadd.app.ui.settings.HIDE_PEOPLE_TAG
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

/** Decision 0047: the Advanced screen and its dialog in Arabic. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class AdvancedShieldArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    @Test
    fun `the advanced screen and the both-off dialog read in Arabic`() {
        val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, coverAds = false))
        val vm = SettingsViewModel(settings, shield = FakeShieldStatus(true))
        compose.setContent { GhaddTheme { AdvancedShieldScreen(vm, onBack = {}) } }
        compose.onNodeWithText("إعدادات متقدّمة لستر الشاشة").assertIsDisplayed()
        compose.onNodeWithText("إخفاء الأشخاص").assertIsDisplayed()
        compose.onNodeWithText("تغطية إعلانات ملء الشاشة").assertIsDisplayed()
        // Decision 0053: Safety check first, on in the default mode.
        compose.onNodeWithText("الفحص قبل الإظهار").assertIsDisplayed()
        compose.onNodeWithText("يتبع «طريقة الإخفاء»: مفعّل في هذا الوضع.").assertIsDisplayed()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performClick()
        compose.onNodeWithText("لن يفعل ستر الشاشة شيئًا").assertIsDisplayed()
        compose.onNodeWithText("إيقاف مؤقت").assertIsDisplayed()
        compose.onNodeWithText("إبقاؤه يعمل").performClick()
    }
}
