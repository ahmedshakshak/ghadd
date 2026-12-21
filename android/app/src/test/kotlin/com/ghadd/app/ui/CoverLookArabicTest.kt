package com.ghadd.app.ui

import android.content.Context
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
import com.ghadd.core.model.CoverLook
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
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
    fun `the choice and the slider read in Arabic`() {
        val vm = SettingsViewModel(FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, coverLook = CoverLook.BLURRED)))
        compose.setContent { GhaddTheme { ShieldModeScreen(vm) {} } }
        compose.onNodeWithText("شكل الأغطية").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("مُصمت").assertIsDisplayed()
        compose.onNodeWithText("مموّه").assertIsDisplayed()
        compose.onNodeWithText("قوة التمويه").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the words follow the voice rules`() {
        assertEquals("مموّه", app.getString(R.string.cover_look_blurred))
        assertEquals("يظهر ما خلف الغطاء مموّهًا بشدة، ويتجدد بضع مرات في الثانية.", app.getString(R.string.cover_look_blurred_desc))
        assertEquals("قوة تمويه الأغطية", app.getString(R.string.cover_look_strength_slider))
        assertEquals("حتى أخف درجة تُخفي الوجوه وأشكال الأجسام.", app.getString(R.string.cover_look_strength_hint))
    }
}
