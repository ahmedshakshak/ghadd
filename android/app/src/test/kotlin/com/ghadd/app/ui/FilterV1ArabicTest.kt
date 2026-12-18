package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.common.IgnoreListUiState
import com.ghadd.app.ui.filter.ActivityContent
import com.ghadd.app.ui.filter.ActivityEmpty
import com.ghadd.app.ui.filter.ActivityRow
import com.ghadd.app.ui.filter.ActivityStatus
import com.ghadd.app.ui.filter.ActivityUiState
import com.ghadd.app.ui.filter.FilterBypassContent
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2000dp")
class FilterV1ArabicTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `bypass screen is in Arabic`() {
        val state = IgnoreListUiState(loading = false, ignored = listOf(AppEntry("com.example.bank", "Bank")))
        compose.setContent { GhaddTheme { FilterBypassContent(state, {}, {}, { _, _ -> }) } }
        compose.onNodeWithText("التطبيقات المستثناة من الحجب").assertIsDisplayed()
        compose.onNodeWithText("Bank").assertIsDisplayed()
        compose.onNodeWithText("إلغاء الاستثناء").assertIsDisplayed()
    }

    @Test
    fun `activity screen is in Arabic and keeps domain names readable`() {
        val row = ActivityRow("www.bad.example", ActivityStatus.BLOCKED, "hagezi-nsfw", null, 0, canAllow = true)
        compose.setContent {
            GhaddTheme { ActivityContent(ActivityUiState(rows = listOf(row)), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("محجوب").assertIsDisplayed()
        compose.onNodeWithText("www.bad.example").assertIsDisplayed()
        compose.onNodeWithText("السماح بهذا الموقع دائمًا").assertIsDisplayed()
    }

    @Test
    fun `recording off is in Arabic`() {
        compose.setContent {
            GhaddTheme { ActivityContent(ActivityUiState(recording = false, empty = ActivityEmpty.RECORDING_OFF), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("تسجيل النشاط الأخير").assertIsDisplayed()
        compose.onNodeWithText("التسجيل متوقف، لذا تبقى القائمة فارغة. وحجب المواقع يعمل كالمعتاد.").assertIsDisplayed()
    }
}
