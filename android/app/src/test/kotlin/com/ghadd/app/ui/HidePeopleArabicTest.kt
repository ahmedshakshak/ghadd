package com.ghadd.app.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.R
import com.ghadd.app.data.AppPrefsState
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.data.LatinDigits
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0059: "Hide people while scrolling" in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class HidePeopleArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val app: Context = ApplicationProvider.getApplicationContext()
    private val switchOff = FilterSettings(GenderTarget.WOMEN, hidePeople = false)

    @Test
    fun `home says the shield hides people at risky moments only`() {
        val protection = InMemoryProtectionController(VpnState.RUNNING)
        protection.emit(VpnState.RUNNING, VpnDetails(listsLoaded = 3, alwaysOn = true))
        val vm =
            HomeViewModel(
                FakeSettingsStore(switchOff),
                protection,
                FakeShieldStatus(true),
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(
                    AppPrefsState(vpnDisclosureAccepted = true, shieldDisclosureAccepted = true, filterSetUp = true, shieldSetUp = true),
                ),
            )
        compose.setContent { GhaddTheme { HomeScreen(vm, HomeNavigation(), askVpnPermission = {}, openAccessibilitySettings = {}) } }
        compose.onNodeWithText("يعمل، ويُخفي النساء في اللحظات الخطرة فقط.").assertIsDisplayed()
    }

    @Test
    fun `the advanced row in settings says the same`() {
        val vm = SettingsViewModel(FakeSettingsStore(switchOff), shield = FakeShieldStatus(true))
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        compose.onNodeWithText("يُخفي الأشخاص في اللحظات الخطرة فقط").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the switch, its line, the dialogs and home read in Arabic`() {
        assertEquals("إخفاء الأشخاص أثناء التمرير", app.getString(R.string.advanced_hide_people))
        assertEquals("يعمل، ويُخفي الرجال في اللحظات الخطرة فقط.", app.getString(R.string.home_shield_on_risky_men))
        assertEquals("يعمل، ويُخفي الجميع في اللحظات الخطرة فقط.", app.getString(R.string.home_shield_on_risky_all))
        assertEquals(
            "لا لحظات خطرة في «تمويه بعد الظهور»، فمن دون «إخفاء الأشخاص أثناء التمرير» لن يفعل ستر الشاشة شيئًا. " +
                "ويمكن بدلًا من ذلك إيقافه مؤقتًا حتى استئنافه يدويًا.",
            app.getString(R.string.advanced_both_off_body_blur),
        )
        assertEquals(
            "هذه النسخة من غضّ لا تغطّي الإعلانات، فيبقى «إخفاء الأشخاص أثناء التمرير» مفعّلًا. " +
                "ويمكن بدلًا من ذلك إيقاف ستر الشاشة مؤقتًا حتى استئنافه يدويًا.",
            app.getString(R.string.advanced_both_off_body_no_ads),
        )
    }

    /** Decision 0050: numbers typed into the Arabic strings are Latin digits, also on a phone set to Egyptian Arabic. */
    @Test
    fun `android 13 keeps Latin digits`() {
        val egypt = app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags("ar-EG")) })
        val res = LatinDigits.wrap(egypt).resources
        val texts =
            listOf(
                res.getString(R.string.advanced_hide_people),
                res.getString(R.string.advanced_hide_people_desc),
                res.getString(R.string.advanced_both_off_body),
                res.getString(R.string.advanced_both_off_body_old),
                res.getString(R.string.advanced_both_off_body_blur),
                res.getString(R.string.advanced_both_off_body_no_ads),
                res.getString(R.string.home_shield_on_risky_women),
                res.getString(R.string.settings_advanced_risky_only),
            )
        assertTrue(texts[3], texts[3].startsWith("في أندرويد 13 وما قبله"))
        for (text in texts) assertFalse(text, text.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' })
    }
}
