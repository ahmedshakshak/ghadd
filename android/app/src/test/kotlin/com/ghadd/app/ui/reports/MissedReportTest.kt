package com.ghadd.app.ui.reports

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.MainDispatcherRule
import com.ghadd.app.REPORTS_SHARE_DIR
import com.ghadd.app.fakes.FakeAppPrefs
import com.ghadd.app.fakes.FakeInstalledApps
import com.ghadd.app.fakes.FakeSettingsStore
import com.ghadd.app.fakes.FakeShieldStatus
import com.ghadd.app.fakes.FakeSystemEnvironment
import com.ghadd.app.integration.InMemoryProtectionController
import com.ghadd.app.integration.VpnState
import com.ghadd.app.shield.DebugReports
import com.ghadd.app.ui.home.HomeNavigation
import com.ghadd.app.ui.home.HomeScreen
import com.ghadd.app.ui.home.HomeViewModel
import com.ghadd.app.ui.home.MISSED_SHEET_TAG
import com.ghadd.app.ui.theme.GhaddTheme
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.report.CaptureFiles
import com.ghadd.feature.shield.report.DebugReportStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** "Send a report" in "Someone was missed?", and what the Reports screen says (decision 0046, amended 2026-12-23). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34], qualifiers = "w411dp-h2000dp")
class MissedReportTest {
    private val main = MainDispatcherRule()
    private val compose = createComposeRule()

    @get:Rule val chain: RuleChain = RuleChain.outerRule(main).around(compose)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = FakeSettingsStore(FilterSettings(GenderTarget.WOMEN))
    private val store = DebugReportStore(File(context.filesDir, "debug"), File(context.cacheDir, REPORTS_SHARE_DIR))
    private val reports = DebugReports(store, settings.settings, testBuild = false, meta = emptyMap(), io = UnconfinedTestDispatcher())
    private var opened = 0

    private fun capture() =
        CaptureFiles(System.currentTimeMillis(), "com.android.chrome", "{}", ByteArray(10), ByteArray(10), null)

    private fun openMissed() {
        val vm =
            HomeViewModel(
                settings,
                InMemoryProtectionController(VpnState.RUNNING),
                FakeShieldStatus(true),
                FakeSystemEnvironment(),
                FakeInstalledApps(),
                FakeAppPrefs(),
                reports = reports,
            )
        compose.setContent { GhaddTheme { HomeScreen(vm, HomeNavigation(openReports = { opened++ }), {}, {}) } }
        compose.onNodeWithText("Someone was missed?").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun `send a report saves the last minute, closes the sheet and opens Reports`() {
        store.setEnabled(true)
        store.add(capture())
        openMissed()
        compose.onNodeWithText("Send a report").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(
            1,
            reports.reports.value
                .single()
                .captures,
        )
        assertEquals(1, opened)
        compose.onNodeWithTag(MISSED_SHEET_TAG).assertDoesNotExist()
    }

    @Test
    fun `no send a report while reports are off`() {
        openMissed()
        compose.onNodeWithTag(MISSED_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("Send a report").assertDoesNotExist()
    }

    @Test
    fun `no send a report when the last minute holds nothing`() {
        store.setEnabled(true)
        openMissed()
        compose.onNodeWithTag(MISSED_SHEET_TAG).assertIsDisplayed()
        compose.onNodeWithText("Send a report").assertDoesNotExist()
    }

    @Test
    fun `Reports says what a report holds, and flags an empty one`() {
        store.setEnabled(true)
        store.freeze("empty")
        store.add(capture())
        store.freeze("full")
        val vm = ReportsViewModel(reports)
        compose.setContent { GhaddTheme { ReportsScreen(vm) {} } }
        compose.onNodeWithText("with screenshots and screen text", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Nothing was recorded, so this report may not help.").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("1 screen check").performScrollTo().assertIsDisplayed()
    }
}
