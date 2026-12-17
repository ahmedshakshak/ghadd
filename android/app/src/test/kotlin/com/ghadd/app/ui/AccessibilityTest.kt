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
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.onboarding.OnboardingScreen
import com.ghadd.app.ui.onboarding.OnboardingViewModel
import com.ghadd.app.ui.settings.AdvancedShieldScreen
import com.ghadd.app.ui.settings.HIDE_PEOPLE_TAG
import com.ghadd.app.ui.settings.ListsScreen
import com.ghadd.app.ui.settings.ListsViewModel
import com.ghadd.app.ui.settings.SENSITIVITY_TAG
import com.ghadd.app.ui.settings.SettingsNavigation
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
    fun `home marks its headline and part names as headings, and names each pause`() {
        val vm =
            HomeViewModel(
                settings,
                InMemoryProtectionController(VpnState.RUNNING),
                FakeShieldStatus(true),
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(),
            )
        compose.setContent { GhaddTheme { HomeScreen(vm, HomeNavigation()) } }
        assertTrue(heading("Ghadd"))
        assertTrue(heading("You are protected"))
        assertTrue(heading("Site filter"))
        assertTrue(heading("Screen shield"))
        compose.onNodeWithContentDescription("Pause the site filter").assertHasClickAction().assertHeightIsAtLeast(40.dp)
        compose.onNodeWithContentDescription("Pause the screen shield").assertHasClickAction()
        compose.onNodeWithContentDescription("Settings").assertDoesNotExist()
        compose.onNodeWithText("Settings").assertHasClickAction()
    }

    @Test
    fun `settings headings, slider, radio and row sizes`() {
        val vm = SettingsViewModel(settings)
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation()) } }
        assertTrue(heading("Settings"))
        assertTrue(heading("SCREEN SHIELD"))
        assertTrue(heading("Who to hide"))
        assertTrue(heading("Sensitivity"))
        compose.onNodeWithContentDescription("Back").assertHasClickAction()
        compose.onNodeWithText("Women").assertHeightIsAtLeast(48.dp)
        val slider = compose.onNodeWithTag(SENSITIVITY_TAG).fetchSemanticsNode().config
        assertEquals("Hides more", slider[SemanticsProperties.StateDescription])
        assertEquals(listOf("Sensitivity. Slide toward the end to hide more."), slider[SemanticsProperties.ContentDescription])
        val listsRow = compose.onNodeWithText("Block lists and apps").performScrollTo()
        listsRow.assertHasClickAction().assertHeightIsAtLeast(48.dp)
        val role = listsRow.fetchSemanticsNode().config[SemanticsProperties.Role]
        assertEquals(androidx.compose.ui.semantics.Role.Button, role)
        compose
            .onNodeWithText("Advanced")
            .performScrollTo()
            .assertHasClickAction()
            .assertHeightIsAtLeast(48.dp)
    }

    /** Decision 0047: the Advanced screen has headings, switches TalkBack names as switches, and big targets. */
    @Test
    fun `advanced shield settings headings, switches and sizes`() {
        val vm = SettingsViewModel(settings)
        compose.setContent { GhaddTheme { AdvancedShieldScreen(vm, onBack = {}) } }
        assertTrue(heading("Advanced shield settings"))
        assertTrue(heading("FULL-SCREEN ADS"))
        assertTrue(heading("When an ad has nobody to hide"))
        assertTrue(heading("COVER FIRST AT RISKY MOMENTS"))
        val hidePeople = compose.onNodeWithTag(HIDE_PEOPLE_TAG)
        hidePeople.assertHeightIsAtLeast(48.dp)
        assertEquals(androidx.compose.ui.semantics.Role.Switch, hidePeople.fetchSemanticsNode().config[SemanticsProperties.Role])
        compose.onNodeWithText("10 s").performScrollTo().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Sponsored posts").performScrollTo().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun `a list row announces on or off`() {
        val vm =
            ListsViewModel(
                FakeSettingsStore(FilterSettings(GenderTarget.BOTH)),
                FakeListCatalog(SampleData.manifest()),
                Distribution.APK,
                true,
            )
        compose.setContent { GhaddTheme { ListsScreen(vm, onBack = {}) } }
        val roles =
            compose
                .onAllNodesWithText("Adult content")
                .fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.Role] }
        assertEquals(listOf(androidx.compose.ui.semantics.Role.Switch), roles)
        compose.onNodeWithText("Adult content").assertIsOn()
        compose.onNodeWithText("TikTok").performScrollTo().assertIsOff()
        assertTrue(heading("Block lists and apps"))
        assertTrue(heading("BLOCK SINGLE APPS"))
    }

    @Test
    fun `first run titles are headings and the page dots are hidden`() {
        val vm = OnboardingViewModel(FakeSettingsStore(), FakeAppPrefs(), InMemoryProtectionController(), FakeShieldStatus())
        compose.setContent {
            GhaddTheme {
                OnboardingScreen(vm, requestVpnPermission = {}, openAccessibilitySettings = {}, onFinished = {})
            }
        }
        assertTrue(heading("Lower your gaze, with help"))
        assertTrue(heading("Who should Ghadd hide?"))
        compose.onNodeWithContentDescription("Language").assertExists()
        compose.onNodeWithText("Women").assertHeightIsAtLeast(48.dp)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)).assertCountEquals(0)
    }

    @Test
    fun `the custom pause wheels are sliders for TalkBack`() {
        compose.setContent {
            GhaddTheme {
                com.ghadd.app.ui.home.PauseSheet(
                    com.ghadd.app.ui.home.Feature.SHIELD,
                    onPause = {},
                    onDismiss = {},
                    onBankingHelp = {},
                )
            }
        }
        compose.onNodeWithText("Custom…").performClick()
        val hours = compose.onNodeWithContentDescription("Hours").fetchSemanticsNode().config
        assertEquals("1", hours[SemanticsProperties.StateDescription])
        assertTrue(SemanticsProperties.ProgressBarRangeInfo in hours)
        assertTrue(androidx.compose.ui.semantics.SemanticsActions.SetProgress in hours)
        val minutes = compose.onNodeWithContentDescription("Minutes").fetchSemanticsNode().config
        assertEquals("30", minutes[SemanticsProperties.StateDescription])
    }

    @Test
    fun `activity buttons name the site they act on`() {
        val state =
            ActivityUiState(
                rows = listOf(ActivityRow("www.bad.example", ActivityStatus.BLOCKED, "hagezi-nsfw", null, 0, canAllow = true)),
                allowedDomains = listOf("mine.example"),
            )
        compose.setContent {
            GhaddTheme {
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
