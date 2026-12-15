package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.ghadd.app.ui.filter.ActivityContent
import com.ghadd.app.ui.filter.ActivityEmpty
import com.ghadd.app.ui.filter.ActivityRow
import com.ghadd.app.ui.filter.ActivityStatus
import com.ghadd.app.ui.filter.ActivityUiState
import com.ghadd.app.ui.theme.GhaddTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class ActivityScreenTest {
    @get:Rule val compose = createComposeRule()

    private val state =
        ActivityUiState(
            rows =
                listOf(
                    ActivityRow("www.bad.example", ActivityStatus.BLOCKED, "hagezi-nsfw", "HaGeZi DNS Blocklists", 0, canAllow = true),
                    ActivityRow("time.android.com", ActivityStatus.ALLOWED, "never-block", null, 0, canAllow = false),
                ),
            allowedDomains = listOf("mine.example"),
        )

    @Test
    fun `an empty list says the filter is off`() {
        compose.setContent {
            GhaddTheme(dynamicColor = false) {
                ActivityContent(
                    ActivityUiState(empty = ActivityEmpty.FILTER_OFF),
                    onBack = {},
                    onBlockedOnly = {},
                    onClear = {},
                    onAllow = {},
                    onRemoveAllowed = {},
                )
            }
        }
        compose.onNodeWithText("The filter is off. Start it on Home to see its decisions here.").assertIsDisplayed()
    }

    @Test
    fun `a blocked row names its list and source and can be allowed`() {
        val allowed = mutableListOf<String>()
        val removed = mutableListOf<String>()
        compose.setContent {
            GhaddTheme(dynamicColor = false) {
                ActivityContent(state, onBack = {}, onBlockedOnly = {}, onClear = {}, onAllow = { allowed += it }, onRemoveAllowed = {
                    removed +=
                        it
                })
            }
        }
        compose.onNodeWithText("www.bad.example").assertIsDisplayed()
        compose.onNodeWithText("List: Adult sites (HaGeZi NSFW)").assertIsDisplayed()
        compose.onNodeWithText("Source: HaGeZi DNS Blocklists").assertIsDisplayed()
        compose.onNodeWithText("List: Never blocked: system and connectivity").assertIsDisplayed()
        compose.onNodeWithText("Always allow this site").performClick()
        assertEquals(listOf("www.bad.example"), allowed)
        compose.onNodeWithText("Remove").performClick()
        assertEquals(listOf("mine.example"), removed)
    }
}
