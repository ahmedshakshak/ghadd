package com.ghadd.app.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.SampleData
import com.ghadd.app.shield.DiagnosticsSource
import com.ghadd.app.shield.InMemoryWrongCoverLog
import com.ghadd.app.ui.diagnostics.DiagnosticsScreen
import com.ghadd.app.ui.diagnostics.DiagnosticsViewModel
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.vpn.DnsSpeedSummary
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Phone review item 26: Diagnostics shows the site filter's speed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class FilterSpeedDiagnosticsTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private fun text(value: String) = compose.onNodeWithText(value).performScrollTo()

    @Test
    fun `diagnostics show where DNS answers came from and the resolver times`() {
        var speed =
            DnsSpeedSummary(
                queries = 120,
                local = 10,
                cacheHits = 70,
                staleHits = 15,
                upstream = 25,
                refreshes = 9,
                upstreamSamples = 24,
                upstreamP50Millis = 38,
                upstreamP95Millis = 210,
                primaryWins = 21,
                secondaryWins = 3,
                hedged = 6,
                timeouts = 1,
                upstreamFailures = 1,
                servfails = 2,
                tcpResets = 4,
                portUnreachable = 5,
                inFlightPeak = 7,
                userServerAnswers = 40,
                userServerFallbacks = 2,
            )
        val vm =
            DiagnosticsViewModel(
                DiagnosticsSource { emptyList() },
                InMemoryWrongCoverLog(),
                FakeInstalledApps(SampleData.apps),
                FakeSettingsStore(FilterSettings(GenderTarget.WOMEN)),
                dnsSpeed = { speed },
            )
        compose.setContent { GhaddTheme { DiagnosticsScreen(vm, onBack = {}) } }
        text("Site filter speed").assertIsDisplayed()
        text("Filter at once: 10. Cache: 70. Old cache, refreshed in the background: 15. Resolver: 25. All lookups: 120.")
            .assertIsDisplayed()
        text("p50: 38 ms. p95: 210 ms. Answers: 24.").assertIsDisplayed()
        text("Cloudflare: 21. Quad9: 3. Both asked: 6.").assertIsDisplayed()
        text("Your DNS server").assertIsDisplayed()
        text("Answered: 40. Cloudflare or Quad9 answered instead: 2.").assertIsDisplayed()
        text("Timeouts: 1. No resolver answered: 1. SERVFAIL sent: 2. Too many at once: 0.").assertIsDisplayed()
        text("TCP resets: 4. ICMP unreachable: 5. Held back by the limit: 0.").assertIsDisplayed()
        text("Most lookups at once: 7. Background refreshes: 9.").assertIsDisplayed()

        speed = speed.copy(queries = 121, local = 11)
        text("Refresh").performClick()
        text("Filter at once: 11. Cache: 70. Old cache, refreshed in the background: 15. Resolver: 25. All lookups: 121.")
            .assertIsDisplayed()
    }
}
