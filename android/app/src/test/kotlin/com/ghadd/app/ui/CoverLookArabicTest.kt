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
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.settings.ShieldModeScreen
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.data.LatinDigits
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.FrostAvailability
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0061: "How covers look" in Arabic (decision 0050). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class CoverLookArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val app: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the choice, the slider and the note read in Arabic`() {
        val vm = SettingsViewModel(FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.FROSTED)))
        compose.setContent { GhaddTheme { ShieldModeScreen(vm, frostAvailability = { FrostAvailability.BATTERY_SAVER }) {} } }
        compose.onNodeWithText("شكل الأغطية").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("مُصمت").assertIsDisplayed()
        compose.onNodeWithText("زجاج ضبابي").assertIsDisplayed()
        compose.onNodeWithText("قوة التمويه").performScrollTo().assertIsDisplayed()
        compose
            .onNodeWithText("أوقف «توفير شحن البطارية» التمويه. وإلى أن يتوقف تبدو الأغطية كما في «مُصمت».")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `the words follow the voice rules`() {
        assertEquals("تمويه خشن", app.getString(R.string.cover_look_coarse))
        assertEquals("يُموَّه الأشخاص تمويهًا خشنًا، وتبقى الأغطية الأخرى مُصمتة.", app.getString(R.string.cover_look_coarse_desc))
        assertEquals("حتى أخف درجة تُخفي الوجوه وأشكال الأجسام.", app.getString(R.string.cover_look_strength_hint))
        assertEquals("متاحة الآن.", app.getString(R.string.diag_frost_available))
    }

    /** Numbers typed into the Arabic strings are Latin digits, also on a phone set to Egyptian Arabic. */
    @Test
    fun `android 12 and the radius keep Latin digits`() {
        val egypt = app.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags("ar-EG")) })
        val res = LatinDigits.wrap(egypt).resources
        val old = res.getString(R.string.cover_look_unavailable_old, res.getString(R.string.cover_look_solid))
        val choice = res.getString(R.string.diag_frost_choice, res.getString(R.string.cover_look_frosted), 48)
        assertEquals("الزجاج الضبابي غير متاح على هذا الهاتف، فهو يحتاج إلى أندرويد 12 أو أحدث. تبدو الأغطية كما في «مُصمت».", old)
        assertEquals("الشكل المختار: زجاج ضبابي. نصف قطر التمويه: 48 dp.", choice)
        val texts =
            listOf(
                old,
                choice,
                res.getString(R.string.cover_look_frosted_desc),
                res.getString(R.string.cover_look_unavailable_phone, "x"),
                res.getString(R.string.cover_look_unavailable_battery, "x"),
                res.getString(R.string.diag_frost_old),
                res.getString(R.string.diag_frost_phone),
            )
        for (text in texts) assertFalse(text, text.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' })
    }
}
