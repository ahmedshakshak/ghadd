package com.ghadd.app.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.R
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.ui.settings.PAUSE_BUTTON_TAG
import com.ghadd.app.ui.settings.RESET_SHIELD_TAG
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.data.LatinDigits
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.ghadd.feature.shield.R as ShieldR

/** Decision 0058: the floating pause button's switch and words in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class PauseButtonArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the switch and the reset dialog read in Arabic`() {
        val vm = SettingsViewModel(FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)), shield = FakeShieldStatus(true))
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        compose.onNodeWithTag(PAUSE_BUTTON_TAG).performScrollTo().assertIsOn()
        compose.onNodeWithText("زر عائم للإيقاف المؤقت").assertIsDisplayed()
        compose
            .onNodeWithText("زر صغير يظهر فوق التطبيقات الأخرى. الضغط عليه يوقف ستر الشاشة مؤقتًا 15 دقيقة، والضغط مرة أخرى يستأنفه.")
            .assertIsDisplayed()
        compose.onNodeWithText("سحبه إلى علامة × يُخفيه حتى فتح تطبيق غضّ من جديد.").assertIsDisplayed()
        compose.onNodeWithTag(RESET_SHIELD_TAG).performScrollTo().performClick()
        compose.onNodeWithText("«زر عائم للإيقاف المؤقت»", substring = true).assertIsDisplayed()
        compose.onNodeWithText("إلغاء").performClick()
    }

    @Test
    fun `the button's words for a screen reader and the hidden message read in Arabic`() {
        assertEquals("غضّ: ستر الشاشة يعمل", app.getString(ShieldR.string.pause_button_on))
        assertEquals("غضّ: ستر الشاشة متوقف مؤقتًا", app.getString(ShieldR.string.pause_button_paused))
        assertEquals("غضّ: ستر الشاشة لا يستطيع اكتشاف الأشخاص", app.getString(ShieldR.string.pause_button_not_working))
        assertEquals("إيقافه مؤقتًا 15 دقيقة", app.getString(ShieldR.string.pause_button_action_pause))
        assertEquals("استئنافه", app.getString(ShieldR.string.pause_button_action_resume))
        // No models: a double-tap opens Ghadd.
        assertEquals("فتح تطبيق غضّ لإصلاحه", app.getString(ShieldR.string.pause_button_action_open))
        assertEquals("أُخفي زر الإيقاف المؤقت. يكفي فتح تطبيق غضّ ليظهر من جديد.", app.getString(ShieldR.string.pause_button_hidden))
    }

    /** Numbers typed into the Arabic strings are Latin digits, also on a phone set to Egyptian Arabic. */
    @Test
    fun `the 15 minutes keep Latin digits`() {
        val egypt = app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags("ar-EG")) })
        val res = LatinDigits.wrap(egypt).resources
        val texts =
            listOf(
                res.getString(R.string.pause_button_switch_desc),
                res.getString(R.string.pause_button_switch_x),
                res.getString(R.string.pause_button_switch),
                res.getString(ShieldR.string.pause_button_action_pause),
                res.getString(ShieldR.string.pause_button_hidden),
                res.getString(ShieldR.string.pause_button_on),
                res.getString(ShieldR.string.pause_button_paused),
                res.getString(ShieldR.string.pause_button_not_working),
                res.getString(ShieldR.string.pause_button_action_open),
            )
        assertEquals("إيقافه مؤقتًا 15 دقيقة", texts[3])
        for (text in texts) assertFalse(text, text.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' })
    }
}
