package com.ghadd.app.ui

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.ui.settings.DNS_ADDRESS_TAG
import com.ghadd.app.ui.settings.DNS_SAVE_TAG
import com.ghadd.app.ui.settings.DnsServerChecker
import com.ghadd.app.ui.settings.DnsServerScreen
import com.ghadd.app.ui.settings.DnsServerViewModel
import com.ghadd.app.ui.settings.SettingsNavigation
import com.ghadd.app.ui.settings.SettingsScreen
import com.ghadd.app.ui.settings.SettingsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.DnsServerUrlProblem
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.vpn.DnsServerCheckFailure
import com.ghadd.feature.vpn.DnsServerCheckResult
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0048: Site filter settings, then DNS server. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2400dp")
class DnsServerScreenTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val details = MutableStateFlow(VpnDetails())
    private val checked = mutableListOf<String>()
    private var result: DnsServerCheckResult = DnsServerCheckResult.Ok(URL)

    private val checker =
        DnsServerChecker { input ->
            checked += input
            result
        }

    private fun show(): DnsServerViewModel {
        val vm = DnsServerViewModel(settings, checker, details)
        compose.setContent { GhaddTheme { DnsServerScreen(vm, onBack = {}) } }
        return vm
    }

    private fun text(value: String) = compose.onNodeWithText(value).performScrollTo()

    private fun type(address: String) {
        compose.onNodeWithTag(DNS_ADDRESS_TAG).performTextReplacement(address)
        compose.onNodeWithTag(DNS_SAVE_TAG).performClick()
        compose.waitForIdle()
    }

    @Test
    fun `the default servers are in use by default`() {
        show()
        text("Ghadd uses Cloudflare now, and Quad9 when Cloudflare is slow or down.").assertIsDisplayed()
        text("Default").assertIsSelected()
        compose.onNodeWithTag(DNS_ADDRESS_TAG).assertDoesNotExist()
    }

    @Test
    fun `your own server shows the field and the privacy sentence, and saves only after a good check`() {
        show()
        text("Your own server").performClick()
        text("That server sees every allowed lookup and your phone's IP address.").assertIsDisplayed()
        assertNull("nothing is saved before the check", settings.state.value!!.dnsServer)
        type(" HTTPS://DNS.example.com/dns-query ")
        assertEquals(listOf(" HTTPS://DNS.example.com/dns-query "), checked)
        assertEquals(URL, settings.state.value!!.dnsServer)
        text("Saved. Ghadd uses this server now.").assertIsDisplayed()
        text("Ghadd uses dns.example.com now.").assertIsDisplayed()
    }

    @Test
    fun `an address with no path is saved with the path the check added, and the field shows it`() {
        show()
        text("Your own server").performClick()
        type("https://dns.example.com")
        assertEquals(URL, settings.state.value!!.dnsServer)
        compose.onNodeWithTag(DNS_ADDRESS_TAG).assert(hasText(URL))
    }

    @Test
    fun `a failed check shows why and keeps the old setting`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, dnsServer = URL)
        show()
        text("Your own server").assertIsSelected()
        result = DnsServerCheckResult.Failed(DnsServerCheckFailure.NO_ANSWER)
        type("https://other.example/dns-query")
        text("The server did not answer within 4 seconds.").assertIsDisplayed()
        text("Your setting did not change.").assertIsDisplayed()
        assertEquals(URL, settings.state.value!!.dnsServer)

        result = DnsServerCheckResult.Failed(DnsServerCheckFailure.NOT_DNS)
        type("https://other.example/wrong")
        text("The server answered, but not with DNS. Check the path.").assertIsDisplayed()

        result = DnsServerCheckResult.BadAddress(DnsServerUrlProblem.NOT_HTTPS)
        type("http://other.example/dns-query")
        text("Use an address that starts with https://.").assertIsDisplayed()

        result = DnsServerCheckResult.BadAddress(DnsServerUrlProblem.NO_PATH)
        type("https://other.example")
        text("Add the path, for example /dns-query.").assertIsDisplayed()
        assertEquals(URL, settings.state.value!!.dnsServer)
    }

    @Test
    fun `default is saved at once`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, dnsServer = URL)
        show()
        text("Default").performClick()
        compose.waitForIdle()
        assertNull(settings.state.value!!.dnsServer)
        assertTrue("no check is needed", checked.isEmpty())
    }

    @Test
    fun `a server that keeps failing gets a calm note`() {
        settings.state.value = FilterSettings(GenderTarget.WOMEN, dnsServer = URL)
        details.value = VpnDetails(dnsServerFailing = true)
        show()
        text("Your server is not answering").assertIsDisplayed()
        text("dns.example.com did not answer. Ghadd uses Cloudflare and Quad9 until it answers again.").assertIsDisplayed()
        details.value = VpnDetails()
        text("Ghadd uses dns.example.com now.").assertIsDisplayed()
    }

    @Test
    fun `the settings row shows the server in use and opens the screen`() {
        var opened = false
        val vm = SettingsViewModel(settings, vpnDetails = details)
        compose.setContent { GhaddTheme { SettingsScreen(vm, SettingsNavigation(dnsServer = { opened = true })) } }
        text("Cloudflare (default)").assertIsDisplayed()
        settings.state.value = FilterSettings(GenderTarget.WOMEN, dnsServer = URL)
        text("dns.example.com").assertIsDisplayed()
        details.value = VpnDetails(dnsServerFailing = true)
        text("Cloudflare, until dns.example.com answers again").assertIsDisplayed()
        text("DNS server").performClick()
        assertTrue(opened)
    }

    private companion object {
        const val URL = "https://dns.example.com/dns-query"
    }
}
