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
import com.ghadd.app.ui.settings.AdvancedShieldScreen
import com.ghadd.app.ui.settings.HIDE_PEOPLE_TAG
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.GpuDownloadPhase
import com.ghadd.core.model.GpuDownloadStatus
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
        // Decision 0059: no special case left, so the switch cannot go off.
        val settings =
            FakeSettingsStore(
                FilterSettings(GenderTarget.WOMEN, coverAds = false, coverFirstSponsored = false, coverFirstShortVideoStart = false),
            )
        val shield =
            FakeShieldStatus(true).apply {
                genderMillis.value = 1614L
                download.value = GpuDownloadStatus(GpuDownloadPhase.WAITING_FOR_WIFI, size = 78_000_000L)
            }
        val vm = SettingsViewModel(settings, shield = shield)
        compose.setContent { GhaddTheme { AdvancedShieldScreen(vm, onBack = {}) } }
        compose.onNodeWithText("إعدادات متقدّمة لستر الشاشة").assertIsDisplayed()
        compose.onNodeWithText("إخفاء الأشخاص أثناء الاستخدام العادي").assertIsDisplayed()
        compose
            .onNodeWithText(
                "عند الإيقاف لا يُخفي غضّ الأشخاص إلا في إعلانات ملء الشاشة ومقاطع Reels وShorts والمنشورات المموّلة، إذا " +
                    "كانت خياراتها مفعّلة.",
            ).assertIsDisplayed()
        compose.onNodeWithText("تغطية إعلانات ملء الشاشة").assertIsDisplayed()
        // Decision 0055: Light mode and Cover the rest.
        compose.onNodeWithText("الوضع الخفيف").performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText(
                "للهواتف البطيئة: يفحص الوجوه فقط، ويكتفي بالشخصين الأكبر مساحةً على الشاشة.",
            ).performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("تلقائي").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("مع «تلقائي» يعمل الوضع الخفيف إذا كان الهاتف بطيئًا.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("يعمل الآن لأن هاتفك بطيء.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("يُنزَّل نموذج أسرع (78 ميغابايت) عند الاتصال بشبكة Wi-Fi.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("تغطية باقي الأشخاص").performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText(
                "لا يفحص الوضع الخفيف إلا أكبر شخصين. عند التفعيل يُغطّى باقي الأشخاص، وعند الإيقاف يظهرون.",
            ).performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performScrollTo().performClick()
        compose.onNodeWithText("لن يُخفي ستر الشاشة أحدًا").assertIsDisplayed()
        compose
            .onNodeWithText(
                "هذا آخر جزء يعمل من ستر الشاشة. ويمكنك بدلًا من ذلك إيقاف ستر الشاشة مؤقتًا، حتى الضغط على «استئناف».",
            ).assertIsDisplayed()
        compose.onNodeWithText("إيقاف مؤقت").assertIsDisplayed()
        compose.onNodeWithText("إبقاء الخيار مفعّلًا").performClick()
    }
}
