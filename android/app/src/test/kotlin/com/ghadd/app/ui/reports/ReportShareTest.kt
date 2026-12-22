package com.ghadd.app.ui.reports

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
        val send = reportShareIntent(context, zip, id, "")

        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("application/zip", send.type)
        assertArrayEquals(arrayOf("ghadd.support@gmail.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL))
        assertEquals("Ghadd report $id", send.getStringExtra(Intent.EXTRA_SUBJECT))
    }

    @Test
    fun `the zip goes as a stream the chosen app may read`() {
        val send = reportShareIntent(context, zip, id, "")

        assertEquals(zip, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(zip, send.clipData!!.getItemAt(0).uri)
        assertTrue(send.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }

    @Test
    fun `the user's note is the email's text`() {
        val send = reportShareIntent(context, zip, id, " covers flicker while scrolling ")

        assertEquals("covers flicker while scrolling", send.getStringExtra(Intent.EXTRA_TEXT))
        assertFalse(reportShareIntent(context, zip, id, " ").hasExtra(Intent.EXTRA_TEXT))
    }

    @Test
    fun `send by email reaches email apps only, with the same zip and note`() {
        val send = reportEmailIntent(context, zip, id, "a note")

        assertEquals(Intent.ACTION_SENDTO, send.selector!!.action)
        assertEquals("mailto", send.selector!!.data!!.scheme)
        assertNull("a file type matches no mailto: filter", send.type)
        assertEquals("a note", send.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(zip, IntentCompat.getParcelableExtra(send, Intent.EXTRA_STREAM, Uri::class.java))
        assertArrayEquals(arrayOf("ghadd.support@gmail.com"), send.getStringArrayExtra(Intent.EXTRA_EMAIL))
    }

    /** The support inbox keeps mail with this subject out of Spam. */
    @Test
    @Config(qualifiers = "ar")
    fun `the subject is the same in Arabic`() {
        assertEquals("Ghadd report $id", reportShareIntent(context, zip, id, "").getStringExtra(Intent.EXTRA_SUBJECT))
    }
}
