package com.ghadd.app.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeListCatalog
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.filter.ActivityContent
import com.ghadd.app.ui.filter.ActivityRow
import com.ghadd.app.ui.filter.ActivityStatus
import com.ghadd.app.ui.filter.ActivityUiState
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.settings.ListsScreen
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.Distribution
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** TalkBack basics on the main screens: headings, content descriptions, switch state, touch size. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class AccessibilityTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))

    private fun heading(text: String) =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().any { SemanticsProperties.Heading in it.config }

    @Test
    fun `home marks its card title and section titles as headings`() {
        val vm =
            HomeViewModel(
                settings,
                InMemoryProtectionController(VpnState.RUNNING),
                FakeShieldStatus(true),
                FakeListCatalog(SampleData.manifest()),
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(),
            )
        compose.setContent { GhaddTheme(dynamicColor = false) { HomeScreen(vm, onOpenSettings = {}) } }
        assertTrue(heading("Ghadd"))
        assertTrue(heading("Protection"))
        assertTrue(heading("Block lists"))
        // The shield heading and the status line share a name; one of them is the heading.
        assertTrue(heading("Screen shield"))
    }

    @Test
    fun `settings headings, switch state and row sizes`() {
        val vm = SettingsViewModel(settings)
        compose.setContent { GhaddTheme(dynamicColor = false) { SettingsScreen(vm, {}, {}, {}, {}) } }
        assertTrue(heading("Settings"))
        assertTrue(heading("Whom to hide"))
        assertTrue(heading("Shield mode"))
        compose.onNodeWithText("Cover protected screens").performScrollTo()
        compose.onNodeWithText("Cover protected screens").assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Women").assertHeightIsAtLeast(48.dp)
        val moreRow = compose.onNodeWithText("Block lists and apps").performScrollTo()
        moreRow.assertHasClickAction().assertHeightIsAtLeast(48.dp)
        val role = moreRow.fetchSemanticsNode().config[SemanticsProperties.Role]
        assertEquals(androidx.compose.ui.semantics.Role.Button, role)
    }

    @Test
    fun `a switch row announces on or off`() {
        val vm =
            ListsViewModel(
                FakeSettingsStore(FilterSettings(GenderTarget.BOTH)),
                FakeListCatalog(SampleData.manifest()),
                Distribution.APK,
                true,
            )
        compose.setContent { GhaddTheme(dynamicColor = false) { ListsScreen(vm, onBack = {}) } }
        val switches =
            compose
                .onAllNodesWithText("Adult sites (HaGeZi NSFW)")
                .fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.Role] }
        assertEquals(listOf(androidx.compose.ui.semantics.Role.Switch), switches)
        compose.onNodeWithText("Adult sites (HaGeZi NSFW)").assertIsOn()
        compose.onNodeWithText("TikTok").performScrollTo().assertIsOff()
        assertTrue(heading("Block lists"))
    }

    @Test
    fun `onboarding titles are headings and the progress bar is hidden`() {
        val vm = OnboardingViewModel(FakeSettingsStore(), FakeAppPrefs(), InMemoryProtectionController(), FakeShieldStatus())
        compose.setContent {
            GhaddTheme(dynamicColor = false) {
                OnboardingScreen(vm, requestVpnPermission = {}, openAccessibilitySettings = {}, onFinished = {})
            }
        }
        assertTrue(heading("Lower your gaze, with help"))
        val progress = compose.onAllNodesWithText("Step 1 of 7")
        assertEquals(1, progress.fetchSemanticsNodes().size)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun `activity buttons name the site they act on`() {
        val state =
            ActivityUiState(
                rows = listOf(ActivityRow("www.bad.example", ActivityStatus.BLOCKED, "hagezi-nsfw", null, 0, canAllow = true)),
                allowedDomains = listOf("mine.example"),
            )
        compose.setContent {
            GhaddTheme(dynamicColor = false) {
                ActivityContent(state, onBack = {}, onBlockedOnly = {}, onClear = {}, onAllow = {}, onRemoveAllowed = {})
            }
        }
        assertTrue(heading("Recent activity"))
        compose.onNodeWithContentDescription("Always allow www.bad.example").assertHasClickAction()
        compose.onNodeWithContentDescription("Remove mine.example from the sites you always allow").assertHasClickAction()
        compose.onAllNodes(hasContentDescription("Always allow www.bad.example")).assertCountEquals(1)
    }
}

/** Domains and app names inside Arabic sentences keep their own direction (see `isolate`). */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h891dp")
class BidiIsolationTest {
    @Test
    fun `a domain inside Arabic text is wrapped in a left-to-right embedding`() {
        val wrapped =
            com.ghadd.app.ui.common
                .isolate("www.example.com")
        assertTrue(wrapped.contains("\u202Awww.example.com\u202C"))
    }

    @Test
    fun `the sentence keeps the domain apart from the Arabic words`() {
        val context =
            androidx.test.core.app.ApplicationProvider
                .getApplicationContext<android.content.Context>()
        val text =
            context.getString(
                com.ghadd.app.R.string.activity_always_allow_for,
                com.ghadd.app.ui.common
                    .isolate("a-b.example"),
            )
        assertTrue(text.contains("\u202Aa-b.example\u202C"))
    }
}
