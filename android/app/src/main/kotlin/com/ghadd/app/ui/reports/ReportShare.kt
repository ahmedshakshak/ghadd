package com.ghadd.app.ui.reports

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.ghadd.app.R
import java.io.File

/**
 * Sends report [id]'s zip at [zip] with any app the user picks. Email apps get the support address, a
 * subject and the user's [note] filled in; the user still chooses to send. The receiving app may read
 * this one file only.
 */
internal fun reportShareIntent(
    context: Context,
    zip: Uri,
    id: String,
    note: String,
): Intent =
    Intent(Intent.ACTION_SEND)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, zip)
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(context.getString(R.string.support_email)))
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.reports_share_subject, id))
        .apply { if (note.isNotBlank()) putExtra(Intent.EXTRA_TEXT, note.trim()) }
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(zip.lastPathSegment, zip) }

/**
 * [reportShareIntent] for email apps only: the selector finds them by the `mailto:` they open. The
 * phone's only email app, or the one the user made the default, opens at once. No file type here: Android
 * would look for an app that opens `mailto:` with that type, and there is none (seen on Android 16).
 */
internal fun reportEmailIntent(
    context: Context,
    zip: Uri,
    id: String,
    note: String,
): Intent =
    reportShareIntent(context, zip, id, note).apply {
        type = null
        selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
    }

/** Opens the email app with report [id]'s zip [file] attached. Without an email app, the share sheet. */
internal fun Context.emailReport(
    file: File,
    id: String,
    note: String,
) {
    try {
        startActivity(reportEmailIntent(this, reportUri(file), id, note))
    } catch (_: ActivityNotFoundException) {
        shareReport(file, id, note)
    }
}

/** Opens the share sheet for report [id]'s zip [file]. */
internal fun Context.shareReport(
    file: File,
    id: String,
    note: String,
) {
    try {
        startActivity(Intent.createChooser(reportShareIntent(this, reportUri(file), id, note), getString(R.string.reports_share_title)))
    } catch (_: ActivityNotFoundException) {
        // No app can receive a file; the report stays on the phone.
    }
}

private fun Context.reportUri(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.reports", file)
