package com.ghadd.app.ui.guide

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2000dp")
class SettingsGuideArabicTest {
    @get:Rule val compose = createComposeRule()

    private fun show(
        topic: GuideTopic,
        phone: PhoneInfo,
    ) {
        compose.setContent {
            GhaddTheme {
                SettingsGuideHost(phone, open = {}) {
                    val open = rememberSettingsOpener(topic)
                    TextButton(onClick = open) { Text("Go") }
                }
            }
        }
        compose.onNodeWithText("Go").performClick()
    }

    @Test
    fun `the samsung shield guide reads in Arabic`() {
        show(GuideTopic.ACCESSIBILITY, PhoneInfo("samsung", "samsung", 34, "apk"))
        compose.onNodeWithText("تشغيل ستر الشاشة").assertIsDisplayed()
        compose.onNodeWithText("الضغط على قسم التطبيقات المثبّتة").assertIsDisplayed()
        compose.onNodeWithText("الضغط على «غضّ»").assertIsDisplayed()
        compose.onNodeWithText("هل المفتاح رمادي، ويقول أندرويد إن الإعداد محظور؟").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("فتح معلومات التطبيق").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("فتح الإعدادات").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("ليس الآن").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `the pixel battery guide reads in Arabic`() {
        show(GuideTopic.BATTERY, PhoneInfo("Google", "google", 34, "play"))
        compose.onNodeWithText("إزالة قيود البطارية").assertIsDisplayed()
        compose.onNodeWithText("اختيار «عدم تحسين»، ثم التأكيد").assertIsDisplayed()
    }
}
