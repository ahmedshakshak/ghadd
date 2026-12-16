package com.ghadd.app.ui

import androidx.compose.ui.test.assertCountEquals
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
import com.ghadd.app.ui.settings.ListSourcesScreen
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
        compose.setContent { GhaddTheme { ListsScreen(vm, onBack = {}) } }
    }

    @Test
    fun `ads category follows the flavor`() {
        show(BuildConfig.AD_LISTS_ALLOWED)
        compose.onNodeWithText("Adult content").assertIsDisplayed()
        if (BuildConfig.DISTRIBUTION == "play") {
            compose.onNodeWithText("Ads and trackers").assertDoesNotExist()
        } else {
            compose.onNodeWithText("Ads and trackers").assertExists()
            compose.onNodeWithText("Ad and tracking sites. Can break a few apps.").assertExists()
        }
    }

    @Test
    fun `play flavor never shows ads even if the manifest lists them`() {
        // Same manifest, ad lists switched off, as the play flavor does.
        show(adListsAllowed = false)
        compose.onNodeWithText("Ads and trackers").assertDoesNotExist()
    }

    @Test
    fun `one plain line under every list, no sources on the main screen`() {
        show(BuildConfig.AD_LISTS_ALLOWED)
        compose.onNodeWithText("Safe search is always on for Google, Bing, DuckDuckGo and YouTube.").assertIsDisplayed()
        compose.onNodeWithText("Pornography and other explicit sites.").assertExists()
        compose.onNodeWithText("Dating and hook-up sites. Some Muslim marriage apps stay open.").assertExists()
        compose.onNodeWithText("Betting, casinos and lotteries.").assertExists()
        compose.onAllNodesWithText("HaGeZi DNS Blocklists", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("License: GPL-3.0").assertCountEquals(0)
        compose.onNodeWithText("Sources and licenses").assertExists()
    }

    @Test
    fun `block single apps says what it does and to reopen the app`() {
        show(BuildConfig.AD_LISTS_ALLOWED)
        compose.onNodeWithText("BLOCK SINGLE APPS").assertExists()
        compose.onNodeWithText("Stops the app from going online. It still opens, but loads nothing.").assertExists()
        compose.onNodeWithText("After you switch one on, close that app and open it again.").assertExists()
        compose.onNodeWithText("TikTok").assertExists()
    }

    @Test
    fun `sources and licenses keep the attribution`() {
        val vm =
            ListsViewModel(
                FakeSettingsStore(FilterSettings(GenderTarget.BOTH)),
                FakeListCatalog(SampleData.manifest()),
                Distribution.PLAY,
                false,
            )
        compose.setContent { GhaddTheme { ListSourcesScreen(vm, onBack = {}) } }
        compose.onAllNodesWithText("HaGeZi DNS Blocklists", substring = true).onFirst().assertExists()
        compose.onAllNodesWithText("License: GPL-3.0").onFirst().assertExists()
        compose.onNodeWithText("Adult sites (HaGeZi NSFW)").assertExists()
    }
}
