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
        val shield = FakeShieldStatus(true).apply { genderMillis.value = 1614L }
        val vm = SettingsViewModel(settings, shield = shield)
        compose.setContent { GhaddTheme { AdvancedShieldScreen(vm, onBack = {}) } }
        compose.onNodeWithText("إعدادات متقدّمة لستر الشاشة").assertIsDisplayed()
        compose.onNodeWithText("إخفاء الأشخاص أثناء التمرير").assertIsDisplayed()
        compose
            .onNodeWithText(
                "عند الإيقاف يظل غضّ يُخفي الأشخاص في إعلانات ملء الشاشة ومقاطع Reels وShorts والمنشورات المموّلة، إن كانت مفعّلة.",
            ).assertIsDisplayed()
        compose.onNodeWithText("تغطية إعلانات ملء الشاشة").assertIsDisplayed()
        // Decision 0053, amended 2026-12-22: Safety check first, off in the default mode.
        compose.onNodeWithText("الفحص قبل الإظهار").assertIsDisplayed()
        compose.onNodeWithText("يتبع «طريقة الإخفاء»: متوقف في هذا الوضع.").assertIsDisplayed()
        // Decision 0055: Light mode and Cover the rest.
        compose.onNodeWithText("الوضع الخفيف").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("للهواتف الأبطأ: يفحص الوجوه فقط، ولا يفحص إلا أكبر شخصين على الشاشة.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("تلقائي").performScrollTo().assertIsDisplayed()
        // The digits depend on the locale wrapper (decision 0050), so match the words only. LatinDigitsTest checks the digits.
        compose.onNodeWithText("في «تلقائي» يعمل إذا تجاوز فحص الجنس الواحد", substring = true).performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText(
                "الوضع الخفيف مفعّل الآن. يستغرق فحص الجنس الواحد",
                substring = true,
            ).performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("تغطية باقي الأشخاص").performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText(
                "لا يفحص الوضع الخفيف إلا أكبر شخصين. عند التفعيل يُغطّى باقي الأشخاص، وعند الإيقاف يظهرون.",
            ).performScrollTo()
            .assertIsDisplayed()
        compose.onNodeWithText("يتبع «طريقة الإخفاء»: يُغطَّون في هذا الوضع.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(HIDE_PEOPLE_TAG).performScrollTo().performClick()
        compose.onNodeWithText("لن يفعل ستر الشاشة شيئًا").assertIsDisplayed()
        compose
            .onNodeWithText(
                "من دون «إخفاء الأشخاص أثناء التمرير» لا يفحص ستر الشاشة الأشخاص إلا في إعلانات ملء الشاشة ومقاطع Reels وShorts " +
                    "والمنشورات المموّلة. ولا يعمل أيٌّ منها الآن، فلن يفعل ستر الشاشة شيئًا. ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا.",
            ).assertIsDisplayed()
        compose.onNodeWithText("إيقاف مؤقت").assertIsDisplayed()
        compose.onNodeWithText("إبقاؤه يعمل").performClick()
    }
}
