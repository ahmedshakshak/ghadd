package com.ghadd.app.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.data.AppPrefsState
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.integration.VpnState
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.home.IGNORED_BAR_TAG
import com.ghadd.app.ui.home.LAST_APP_TILE_TAG
import com.ghadd.app.ui.home.MISSED_SHEET_TAG
import com.ghadd.app.ui.home.PAUSE_SHEET_TAG
import com.ghadd.app.ui.home.SHIELD_ROW_TAG
import com.ghadd.app.ui.home.customPause
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.core.model.ShieldMode
import com.ghadd.feature.shield.ShieldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** Home (decision 0045): the headline, one row per part, the pause sheet and the custom time. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class HomeScreenTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val shield = FakeShieldStatus(true)
    private val protection = InMemoryProtectionController(VpnState.RUNNING)
    private var opened = mutableListOf<String>()

    private fun show(
        details: VpnDetails = VpnDetails(listsLoaded = 3, alwaysOn = true),
        adCoverAllowed: Boolean = true,
    ) {
        protection.emit(VpnState.RUNNING, details)
        val vm =
            HomeViewModel(
                settings,
                protection,
                shield,
                FakeSystemEnvironment(),
                FakeInstalledApps(SampleData.apps),
                FakeAppPrefs(
                    AppPrefsState(vpnDisclosureAccepted = true, shieldDisclosureAccepted = true, filterSetUp = true, shieldSetUp = true),
                ),
                adCoverAllowed = adCoverAllowed,
            )
        compose.setContent {
            GhaddTheme {
                HomeScreen(
                    vm,
                    HomeNavigation(
                        openSettings = { opened += "settings" },
                        openShieldIgnored = { opened += "shield-ignored" },
                        openFilterIgnored = { opened += "filter-ignored" },
                        openKeepRunning = { opened += "keep-running" },
                        openDnsServer = { opened += "dns-server" },
                    ),
                    askVpnPermission = { opened += "vpn" },
                    openAccessibilitySettings = { opened += "accessibility" },
                )
            }
        }
    }

    private fun click(text: String) = compose.onNodeWithText(text).performClick()

    private fun inSheet(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(PAUSE_SHEET_TAG)) and hasClickAction())

    @Test
    fun `all on shows the headline and one pause per part`() {
        show()
        compose.onNodeWithText("You are protected").assertIsDisplayed()
        compose.onNodeWithText("On. Blocks harmful sites.").assertIsDisplayed()
        compose.onNodeWithText("On, hiding women.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause the site filter").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause the screen shield").assertIsDisplayed()
    }

    /** Decision 0048: the user's own DNS server keeps failing. A calm line in the teal row, not amber. */
    @Test
    fun `a failing dns server gets a calm line and a link, and the filter stays on`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, dnsServer = "https://dns.example.com/dns-query")
        show(VpnDetails(listsLoaded = 3, dnsServerFailing = true))
        compose.onNodeWithText("You are protected").assertIsDisplayed()
        compose.onNodeWithText("On. Blocks harmful sites.").assertIsDisplayed()
        compose.onNodeWithText("Your DNS server is not answering. Cloudflare answers for now.").assertIsDisplayed()
        click("DNS server")
        assertEquals(listOf("dns-server"), opened)
    }

    @Test
    fun `without a failing dns server there is no line`() {
        show()
        compose.onNodeWithText("Your DNS server is not answering. Cloudflare answers for now.").assertDoesNotExist()
        compose.onNodeWithText("DNS server").assertDoesNotExist()
    }

    /** Decision 0059: with Hide people while scrolling off the row says whom it hides, and only at risky moments. */
    @Test
    fun `with the switch off the shield row says it hides people at risky moments only`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show()
        compose.onNodeWithText("On, hiding women at risky moments only.").assertIsDisplayed()
        compose.onNodeWithText("On, hiding women.").assertDoesNotExist()
        compose.onNodeWithText("You are protected").assertIsDisplayed()
    }

    @Test
    fun `with the switch off the row names whom it hides, for each choice`() {
        settings.state.value = FilterSettings(GenderTarget.MEN, hidePeople = false, coverAds = false, coverFirstSponsored = false)
        show()
        compose.onNodeWithText("On, hiding men at risky moments only.").assertIsDisplayed()
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = true, hidePeople = false)
        compose.waitForIdle()
        compose.onNodeWithText("On, hiding all people at risky moments only.").assertIsDisplayed()
    }

    /** Settings stored before decision 0059 may have the switch off with no special case left: it reads as on. */
    @Test
    fun `stored switch-off settings with no special case say whom the shield hides`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false, shieldMode = ShieldMode.BLUR)
        show()
        compose.onNodeWithText("On, hiding women.").assertIsDisplayed()
    }

    /** Decision 0011 fallback: a build that may not cover ads keeps the switch on, also for stored switch-off settings. */
    @Test
    fun `without ad covering the shield row says whom it hides, as with the switch on`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, hidePeople = false)
        show(adCoverAllowed = false)
        compose.onNodeWithText("On, hiding women.").assertIsDisplayed()
        compose.onNodeWithText("On, hiding women at risky moments only.").assertDoesNotExist()
    }

    @Test
    fun `pause the shield for an hour, then turn it back on`() {
        show()
        compose.onNodeWithContentDescription("Pause the screen shield").performClick()
        compose.onNodeWithText("Pause the screen shield").assertIsDisplayed()
        compose.onNodeWithText("People on screen will not be hidden.").assertIsDisplayed()
        click("For 1 hour")
        compose.waitForIdle()
        assertEquals(ShieldState.PausedByUser(FakeShieldStatus.PAUSE_START + 3_600_000L), shield.current.value)
        compose.onNodeWithText("Protection is paused").assertIsDisplayed()
        compose.onNodeWithText("The screen shield is paused. The site filter is still on.").assertIsDisplayed()
        compose.onNodeWithText("Paused until", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Turn the screen shield back on").performClick()
        assertEquals(FakeShieldStatus.RUNNING, shield.current.value)
        compose.onNodeWithText("You are protected").assertIsDisplayed()
    }

    @Test
    fun `pause the filter until it is turned back on`() {
        show()
        compose.onNodeWithContentDescription("Pause the site filter").performClick()
        compose.onNodeWithText("Sites will not be filtered.").assertIsDisplayed()
        compose.onNodeWithText("A banking app will not open?").assertDoesNotExist()
        click("Until I turn it back on")
        compose.waitForIdle()
        assertEquals(VpnState.PAUSED, protection.current)
        compose.onNodeWithText("Paused until you turn it back on").assertIsDisplayed()
        compose.onNodeWithContentDescription("Turn the site filter back on").performClick()
        assertEquals(VpnState.RUNNING, protection.current)
    }

    @Test
    fun `custom picks hours and minutes, and pause stays off at zero`() {
        show()
        compose.onNodeWithContentDescription("Pause the screen shield").performClick()
        click("Custom…")
        compose.onNodeWithText("Pause the screen shield for…").assertIsDisplayed()
        compose.onNodeWithText("It turns back on at", substring = true).assertIsDisplayed()
        val hours = compose.onNode(hasContentDescription("Hours"))
        val minutes = compose.onNode(hasContentDescription("Minutes"))
        hours.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        minutes.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        inSheet("Pause").assertIsNotEnabled()
        compose.onNodeWithText("It turns back on at", substring = true).assertDoesNotExist()
        hours.performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        minutes.performSemanticsAction(SemanticsActions.SetProgress) { it(9f) }
        inSheet("Pause").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(
            ShieldState.PausedByUser(FakeShieldStatus.PAUSE_START + (2.hours + 45.minutes).inWholeMilliseconds),
            shield.current.value,
        )
    }

    @Test
    fun `custom duration is hours plus minutes`() {
        assertNull(customPause(0, 0))
        assertEquals(5.minutes, customPause(0, 5))
        assertEquals(23.hours + 55.minutes, customPause(23, 55))
    }

    @Test
    fun `a shield switched off in Android settings turns the row amber with one fix`() {
        shield.setEnabled(false)
        show()
        compose.onNodeWithText("Something needs attention").assertIsDisplayed()
        compose.onNodeWithText("People on screen are not hidden right now.").assertIsDisplayed()
        compose.onNode(hasText("Turn it back on") and hasAnyAncestor(hasTestTag(SHIELD_ROW_TAG))).performClick()
        compose.waitForIdle()
        assertEquals(listOf("accessibility"), opened)
        click("Why did this happen?")
        assertEquals("keep-running", opened.last())
    }

    @Test
    fun `ignore the last app, then undo or manage from the bar`() {
        shield.last.value = "com.example.bank"
        show()
        compose.onNodeWithText("Last app the shield saw: Bank").assertIsDisplayed()
        click("Let the shield ignore Bank")
        compose.onNodeWithTag(IGNORED_BAR_TAG).assertIsDisplayed()
        compose.onNodeWithText("The shield now ignores Bank.").assertIsDisplayed()
        assertEquals(setOf("com.example.bank"), settings.state.value?.shieldAllowlist)
        click("Undo")
        assertEquals(emptySet<String>(), settings.state.value?.shieldAllowlist)
        click("Let the shield ignore Bank")
        compose.onNode(hasText("Manage") and hasAnyAncestor(hasTestTag(IGNORED_BAR_TAG))).performClick()
        assertEquals("shield-ignored", opened.last())
    }

    @Test
    fun `the last app shows its tile next to its name and in the ignore button`() {
        shield.last.value = "com.example.bank"
        show()
        compose.onAllNodesWithTag(LAST_APP_TILE_TAG, useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText("Let the shield ignore Bank").assertIsDisplayed()
        click("Let the shield ignore Bank")
        compose.onNodeWithText("The shield ignores Bank.").assertIsDisplayed()
        compose.onAllNodesWithTag(LAST_APP_TILE_TAG, useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun `apps it ignores opens each part's list`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldAllowlist = setOf("a", "b"))
        show()
        compose.onNodeWithText("Apps it ignores (2)").assertIsDisplayed()
        compose.onNodeWithContentDescription("Apps the shield ignores").performClick()
        compose.onNodeWithContentDescription("Apps the filter ignores").performClick()
        assertEquals(listOf("shield-ignored", "filter-ignored"), opened)
    }

    @Test
    fun `missing models are amber with a way to get the latest version`() {
        shield.current.value = ShieldState.ModelsMissing
        show()
        compose.onNodeWithText("This copy cannot find people").assertIsDisplayed()
        compose.onNodeWithText("Get the latest version").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pause the screen shield").assertDoesNotExist()
    }

    private fun inMissed(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(MISSED_SHEET_TAG)))

    @Test
    fun `someone was missed turns on the safety check and hides more, one stop a tap`() {
        shield.last.value = "com.example.bank"
        show()
        compose.onNodeWithText("Wrong cover?").assertIsDisplayed()
        click("Someone was missed?")
        inMissed("Each new person stays covered until checked.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Turn on Safety check first").performClick()
        compose.waitForIdle()
        assertEquals(true, settings.state.value?.safetyCheckFirst)
        inMissed("It is on.").assertIsDisplayed()
        inMissed("Now: Hides more").assertIsDisplayed()
        inMissed("Increase hiding").performClick()
        compose.waitForIdle()
        assertEquals(FilterSettings.MIN_HIDE_SENSITIVITY, settings.state.value!!.hideSensitivity, 0.001f)
        assertEquals(true, settings.state.value?.hideSensitivityChosen)
        inMissed("Now: Hides the most").assertIsDisplayed()
        inMissed("Already at the strongest setting.").assertIsDisplayed()
        inMissed("Increase hiding").assertDoesNotExist()
    }

    @Test
    fun `someone was missed shows the safety check as on where the mode has it on`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, shieldMode = ShieldMode.STRICT_EVERYWHERE)
        show()
        click("Someone was missed?")
        inMissed("It is on.").assertIsDisplayed()
        compose.onNodeWithContentDescription("Turn on Safety check first").assertDoesNotExist()
    }

    @Test
    fun `someone was missed stays with no last app, and goes while the shield is paused or off`() {
        show()
        compose.onNodeWithText("Someone was missed?").assertIsDisplayed()
        shield.last.value = "com.example.bank"
        shield.pause(1.hours)
        compose.waitForIdle()
        compose.onNodeWithText("Wrong cover?").assertDoesNotExist()
        compose.onNodeWithText("Someone was missed?").assertDoesNotExist()
        shield.resume()
        compose.waitForIdle()
        compose.onNodeWithText("Someone was missed?").assertIsDisplayed()
        shield.setEnabled(false)
        compose.waitForIdle()
        compose.onNodeWithText("Off in Android settings").assertIsDisplayed()
        compose.onNodeWithText("Someone was missed?").assertDoesNotExist()
    }

    @Test
    fun `no someone was missed link when all people are hidden`() {
        settings.state.value = FilterSettings(GenderTarget.BOTH, hideAllPeople = true)
        shield.last.value = "com.example.bank"
        show()
        compose.onNodeWithText("Wrong cover?").assertIsDisplayed()
        compose.onNodeWithText("Someone was missed?").assertDoesNotExist()
    }
}
