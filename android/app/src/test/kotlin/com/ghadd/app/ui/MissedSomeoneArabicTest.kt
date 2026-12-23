package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.ui.common.HideChoice
import com.ghadd.app.ui.home.HomeContent
import com.ghadd.app.ui.home.HomeUiState
import com.ghadd.app.ui.home.ShieldRowStatus
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Someone was missed?" and first run's two lines, in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class MissedSomeoneArabicTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the link and the sheet read in Arabic`() {
        val state = HomeUiState(shield = ShieldRowStatus.ON, choice = HideChoice.WOMEN, sensitivityStop = 2)
        compose.setContent { GhaddTheme { HomeContent(state, canReport = true) } }
        compose.onNodeWithText("ظهر شخص كان يجب إخفاؤه؟").performScrollTo().performClick()
        compose.onNodeWithText("الفحص قبل الإظهار").assertIsDisplayed()
        compose.onNodeWithText("يبقى كل شخص جديد مغطّى حتى يُفحص.").assertIsDisplayed()
        compose.onNodeWithContentDescription("تشغيل «الفحص قبل الإظهار»").assertIsDisplayed()
        compose.onNodeWithText("الآن: متوازن").assertIsDisplayed()
        compose.onNodeWithText("زيادة الإخفاء").assertIsDisplayed()
        compose.onNodeWithText("إرسال تقرير").assertIsDisplayed()
        compose.onNodeWithText("إغلاق").assertIsDisplayed()
    }

    @Test
    fun `first run's two lines read in Arabic`() {
        val shield = FakeShieldStatus()
        val vm = OnboardingViewModel(FakeSettingsStore(), FakeAppPrefs(), InMemoryProtectionController(), shield)
        compose.setContent { GhaddTheme { OnboardingScreen(vm, {}, {}, onFinished = {}) } }
        vm.selectChoice(HideChoice.WOMEN)
        vm.next()
        compose.waitForIdle()
        vm.declineFilter()
        vm.declineShield()
        shield.setEnabled(true)
        compose.onNodeWithText("قد يظهر الشخص لحظةً قبل ظهور الغطاء.").performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText("الضغط على الزر العائم للإيقاف المؤقت يوقف ستر الشاشة مؤقتًا 15 دقيقة، ويمكن سحبه بعيدًا.")
            .performScrollTo()
            .assertIsDisplayed()
    }
}
