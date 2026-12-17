package com.ghadd.app.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.ui.about.AboutScreen
import com.ghadd.app.ui.about.AboutViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.Distribution
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class AboutPrivacyLinkTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show() {
        val vm = AboutViewModel(FakeListCatalog(SampleData.manifest()), Distribution.PLAY, false)
        compose.setContent { GhaddTheme { AboutScreen(vm, onBack = {}) } }
    }

    @Test
    fun `the privacy policy button opens the hosted policy in the browser`() {
        show()
        val button = compose.onNodeWithText("Privacy policy")
        button.performScrollTo()
        button.assertIsDisplayed()
        button.performClick()
        val intent = shadowOf(compose.activity).nextStartedActivity
        assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
        assertEquals("https://ahmedshakshak.github.io/ghadd/privacy/", intent.data.toString())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2000dp")
class AboutPrivacyLinkArabicTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the privacy policy button reads in Arabic`() {
        val vm = AboutViewModel(FakeListCatalog(SampleData.manifest()), Distribution.PLAY, false)
        compose.setContent { GhaddTheme { AboutScreen(vm, onBack = {}) } }
        compose.onNodeWithText("سياسة الخصوصية").performScrollTo().assertIsDisplayed()
    }
}
