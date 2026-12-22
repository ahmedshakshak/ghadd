package com.ghadd.app.shield

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.ghadd.app.R
import com.ghadd.app.REPORTS_SHARE_DIR
import com.ghadd.app.ui.reports.ReportsViewModel
import com.ghadd.core.model.FilterSettings
import com.ghadd.core.model.GenderTarget
import com.ghadd.feature.shield.report.CaptureFiles
import com.ghadd.feature.shield.report.DebugReportStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipFile

/** Decision 0046: "Help improve detection" in the app. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DebugReportsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val root = File(context.filesDir, "debug")
    private val share = File(context.cacheDir, REPORTS_SHARE_DIR)
    private val settings = MutableStateFlow<FilterSettings?>(FilterSettings(GenderTarget.WOMEN))

    private fun reports(testBuild: Boolean) =
        DebugReports(
            DebugReportStore(root, share),
            settings,
            testBuild = testBuild,
            meta = mapOf("appVersion" to "1.0.0"),
            io = UnconfinedTestDispatcher(),
            shieldState = { s -> buildJsonObject { put("target", s?.genderTarget?.name) } },
        )

    private fun capture() = CaptureFiles(System.currentTimeMillis(), "com.android.chrome", "{}", ByteArray(10), ByteArray(10), "text")

    @Test
    fun `store builds keep nothing until the user switches it on`() =
        runTest(UnconfinedTestDispatcher()) {
            val reports = reports(testBuild = false)
            reports.start(backgroundScope)
            assertFalse(reports.enabled.value)
            settings.value = settings.value!!.copy(keepReports = true)
            assertTrue(reports.enabled.value)
        }

    @Test
    fun `test builds keep the last minute by default, and the user can switch it off`() =
        runTest(UnconfinedTestDispatcher()) {
            val reports = reports(testBuild = true)
            reports.start(backgroundScope)
            assertTrue(reports.enabled.value)
            settings.value = null
            assertTrue("before onboarding the build decides", reports.enabled.value)
            settings.value = FilterSettings(GenderTarget.WOMEN, keepReports = false)
            assertFalse(reports.enabled.value)
        }

    @Test
    fun `switching it off deletes the buffer, the reports and the shared zips`() =
        runTest(UnconfinedTestDispatcher()) {
            val reports = reports(testBuild = true)
            reports.start(backgroundScope)
            reports.store.add(capture())
            val report = reports.reportMiss("missed")!!
            assertEquals("missed", report.note)
            assertNotNull(reports.zip(report.id))
            assertTrue(root.exists() && share.exists())

            settings.value = settings.value!!.copy(keepReports = false)
            assertFalse(root.exists())
            assertFalse(share.exists())
            assertTrue(reports.reports.value.isEmpty())
        }

    @Test
    fun `a report records the shield's state with the current settings`() =
        runTest(UnconfinedTestDispatcher()) {
            val reports = reports(testBuild = true)
            reports.start(backgroundScope)
            settings.value = FilterSettings(GenderTarget.MEN)
            val report = reports.reportMiss()!!
            val info = Json.parseToJsonElement(File(root, "reports/${report.id}/report.json").readText()).jsonObject
            assertEquals(JsonPrimitive("MEN"), info["shield"]!!.jsonObject["target"])
            assertEquals(0, report.captures)
        }

    /** Ahmed, 2026-12-22: a note typed just before sending must be in the report. */
    @Test
    fun `sending a report saves the note on screen first`() =
        runTest(UnconfinedTestDispatcher()) {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            try {
                val reports = reports(testBuild = true)
                reports.start(backgroundScope)
                reports.store.add(capture())
                val id = reports.reportMiss("old")!!.id
                var sent: File? = null
                ReportsViewModel(reports).share(id, "covers flicker") { sent = it }
                val note =
                    ZipFile(sent!!).use { zip ->
                        val entry = zip.entries().asSequence().single { it.name.endsWith("/note.txt") }
                        zip.getInputStream(entry).reader().readText()
                    }
                assertEquals("covers flicker", note)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `a report zip is served by the app's file provider`() =
        runTest(UnconfinedTestDispatcher()) {
            val reports = reports(testBuild = true)
            reports.start(backgroundScope)
            reports.store.add(capture())
            val zip = reports.zip(reports.reportMiss(null)!!.id)!!
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.reports", zip)
            assertEquals("content", uri.scheme)
            assertEquals("/reports/${zip.name}", uri.path)
        }

    @Test
    fun `the notification offers Report a miss while it is on, and goes when it is off`() =
        runTest(UnconfinedTestDispatcher()) {
            shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val manager = context.getSystemService(NotificationManager::class.java)
            val enabled = MutableStateFlow(true)
            DebugReportNotifier(context).start(enabled, backgroundScope)
            val shown = shadowOf(manager).getNotification(DebugReportNotifier.ONGOING_ID)
            assertEquals(context.getString(R.string.reports_report_miss), shown.actions.single().title)
            enabled.value = false
            assertTrue(shadowOf(manager).allNotifications.isEmpty())
        }
}
