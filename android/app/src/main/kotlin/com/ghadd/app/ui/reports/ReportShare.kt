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
 * Sends report [id]'s zip at [zip] with any app the user picks. Email apps get the support address
 * and a subject filled in; the user still chooses to send. The receiving app may read this one file only.
 */
internal fun reportShareIntent(
    context: Context,
    zip: Uri,
    id: String,
): Intent =
    Intent(Intent.ACTION_SEND)
        .setType("application/zip")
        .putExtra(Intent.EXTRA_STREAM, zip)
        .putExtra(Intent.EXTRA_EMAIL, arrayOf(context.getString(R.string.support_email)))
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.reports_share_subject, id))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .apply { clipData = ClipData.newRawUri(zip.lastPathSegment, zip) }

/** Opens the share sheet for report [id]'s zip [file]. */
internal fun Context.shareReport(
    file: File,
    id: String,
) {
    val uri = FileProvider.getUriForFile(this, "$packageName.reports", file)
    try {
        startActivity(Intent.createChooser(reportShareIntent(this, uri, id), getString(R.string.reports_share_title)))
    } catch (_: ActivityNotFoundException) {
        // No app can receive a file; the report stays on the phone.
    }
}
