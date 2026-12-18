package com.ghadd.app.ui.reports

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Change list 2026-12-18, item 3: a shared report reaches the developer by email, and any other app still works. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ReportShareTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val id = "20261218-101500"

    /** The FileProvider's own test is in `DebugReportsTest`. */
    private val zip = Uri.parse("content://com.ghadd.app.reports/reports/ghadd-report-$id.zip")

    @Test
    fun `email apps get the support address and a subject with the report id`() {
        val send = reportShareIntent(context, zip, id)

        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/zip", send.type)
        assertArrayEquals(arrayOf("ghadd.support@gmail.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals("Ghadd report $id", send.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test
    fun `the zip goes as a stream the chosen app may read`() {
        val send = reportShareIntent(context, zip, id)

        assertEquals(zip, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(zip, send.clipData!!.getItemAt(0).uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    @Config(qualifiers = "ar")
    fun `the subject is in Arabic too`() {
        val send = reportShareIntent(context, zip, id)

        assertEquals("تقرير من تطبيق غضّ $id", send.getStringExtra(Intent.EXTRA_SUBJECT))
        assertArrayEquals(arrayOf("ghadd.support@gmail.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL))
    }
}
