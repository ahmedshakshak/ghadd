package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.shield.OemBrand
import com.ghadd.app.ui.keeprunning.KeepRunningScreen
import com.ghadd.app.ui.keeprunning.KeepRunningViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2000dp")
class ShieldV1ArabicTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `keep running reads in Arabic`() {
        val vm = KeepRunningViewModel({ false }, OemBrand.XIAOMI, FakeAppPrefs())
        compose.setContent { GhaddTheme { KeepRunningScreen(vm, onBack = {}) } }
        compose.onNodeWithText("إبقاء غضّ يعمل").assertIsDisplayed()
        compose.onNodeWithText("حجب المواقع: شبكة VPN قيد التشغيل دائمًا").assertIsDisplayed()
        compose.onNodeWithText("خطوات لهواتف شاومي وريدمي وبوكو").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("تفعيل «التشغيل التلقائي».").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("فتح «تحسين البطارية»").performScrollTo().assertIsDisplayed()
    }
}
