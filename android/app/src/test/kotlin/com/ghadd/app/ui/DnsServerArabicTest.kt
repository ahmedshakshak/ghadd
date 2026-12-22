package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.integration.VpnDetails
import com.ghadd.app.ui.settings.DNS_ADDRESS_TAG
import com.ghadd.app.ui.settings.DNS_SAVE_TAG
import com.ghadd.app.ui.settings.DnsServerChecker
import com.ghadd.app.ui.settings.DnsServerScreen
import com.ghadd.app.ui.settings.DnsServerViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.vpn.DnsServerCheckFailure
import com.ghadd.feature.vpn.DnsServerCheckResult
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Decision 0048: the DNS server screen in Arabic, right to left, with the address left to right. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "ar-rSA-w411dp-h2400dp")
class DnsServerArabicTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private fun text(value: String) = compose.onNodeWithText(value, substring = true).performScrollTo()

    @Test
    fun `the dns server screen reads in Arabic`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        assertEquals(android.view.View.LAYOUT_DIRECTION_RTL, context.resources.configuration.layoutDirection)
        val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
        val checker = DnsServerChecker { DnsServerCheckResult.Failed(DnsServerCheckFailure.REFUSED) }
        val vm = DnsServerViewModel(settings, checker, flowOf(VpnDetails()), minCheckingMillis = 0)
        compose.setContent { GhaddTheme { DnsServerScreen(vm, onBack = {}) } }
        compose.onNodeWithText("خادم DNS").assertIsDisplayed()
        text("يستخدم غضّ الآن Cloudflare").assertIsDisplayed()
        text("الافتراضي").assertIsSelected()
        text("خادمك الخاص").performClick()
        text("يرى هذا الخادم كل طلب مسموح به").assertIsDisplayed()
        compose.onNodeWithTag(DNS_ADDRESS_TAG).performTextReplacement("https://dns.example.com/dns-query")
        compose.onNodeWithTag(DNS_SAVE_TAG).assertIsDisplayed().performClick()
        compose.waitForIdle()
        text("رفض الخادم طلب الاختبار.").assertIsDisplayed()
        text("لم يتغيّر إعدادك.").assertIsDisplayed()
    }

    @Test
    fun `a failing server reads calmly in Arabic`() {
        val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN, dnsServer = "https://dns.example.com/dns-query"))
        val vm = DnsServerViewModel(settings, { error("not used") }, flowOf(VpnDetails(dnsServerFailing = true)))
        compose.setContent { GhaddTheme { DnsServerScreen(vm, onBack = {}) } }
        text("خادمك لا يجيب").assertIsDisplayed()
        text("إلى أن يجيب من جديد").assertIsDisplayed()
    }
}
