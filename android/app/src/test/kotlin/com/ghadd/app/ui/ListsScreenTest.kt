package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import com.ghadd.app.BuildConfig
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.ui.settings.ListsScreen
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Runs in both flavors. The expectation follows `BuildConfig.AD_LISTS_ALLOWED` (decision 0007). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class ListsScreenTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private fun show(adListsAllowed: Boolean) {
        val distribution = Distribution.fromId(BuildConfig.DISTRIBUTION)
        val vm =
            ListsViewModel(
                FakeSettingsStore(FilterSettings(GenderTarget.BOTH)),
                FakeListCatalog(SampleData.manifest()),
                distribution,
                adListsAllowed,
            )
        compose.setContent { GhaddTheme(dynamicColor = false) { ListsScreen(vm, onBack = {}) } }
    }

    @Test
    fun `ads category follows the flavor`() {
        show(BuildConfig.AD_LISTS_ALLOWED)
        compose.onNodeWithText("Adult content").assertIsDisplayed()
        if (BuildConfig.DISTRIBUTION == "play") {
            compose.onNodeWithText("Ads and trackers").assertDoesNotExist()
            compose.onNodeWithText("Ads and trackers, normal (HaGeZi)").assertDoesNotExist()
        } else {
            compose.onNodeWithText("Ads and trackers").assertExists()
            compose.onNodeWithText("Ads and trackers, normal (HaGeZi)").assertExists()
        }
    }

    @Test
    fun `play flavor never shows ads even if the manifest lists them`() {
        // Same manifest, ad lists switched off, as the play flavor does.
        show(adListsAllowed = false)
        compose.onNodeWithText("Ads and trackers").assertDoesNotExist()
    }

    @Test
    fun `shows attribution and the per-app section`() {
        show(BuildConfig.AD_LISTS_ALLOWED)
        compose.onAllNodesWithText("HaGeZi DNS Blocklists", substring = true).onFirst().assertExists()
        compose.onAllNodesWithText("License: GPL-3.0").onFirst().assertExists()
        compose.onNodeWithText("Block single apps").assertExists()
        compose.onNodeWithText("TikTok").assertExists()
    }
}
