package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.filter.ActivityContent
import com.ghadd.app.ui.filter.ActivityRow
import com.ghadd.app.ui.filter.ActivityStatus
import com.ghadd.app.ui.filter.ActivityUiState
import com.ghadd.app.ui.filter.BypassItem
import com.ghadd.app.ui.filter.BypassUiState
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
        val state = BypassUiState(loading = false, items = listOf(BypassItem(AppEntry("com.example.bank", "Bank"), bypassed = true)))
        compose.setContent { GhaddTheme(dynamicColor = false) { FilterBypassContent(state, {}, {}, { _, _ -> }) } }
        compose.onNodeWithText("تطبيقات يتجاوزها المرشّح").assertIsDisplayed()
        compose.onNodeWithText("Bank").assertIsDisplayed()
    }

    @Test
    fun `activity screen is in Arabic and keeps domain names readable`() {
        val row = ActivityRow("www.bad.example", ActivityStatus.BLOCKED, "hagezi-nsfw", null, 0, canAllow = true)
        compose.setContent {
            GhaddTheme(dynamicColor = false) { ActivityContent(ActivityUiState(rows = listOf(row)), {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText("محجوب").assertIsDisplayed()
        compose.onNodeWithText("www.bad.example").assertIsDisplayed()
        compose.onNodeWithText("اسمح بهذا الموقع دائمًا").assertIsDisplayed()
    }
}
