package com.ghadd.app.ui.reports

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.ghadd.app.R
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.uiLocale
import java.io.File

const val REPORT_MISS_TAG = "reports_report_miss"

/**
 * Saved debug reports (decision 0046). Reached from Settings, Diagnostics and the "Report a miss"
 * notifications. Nothing leaves the phone until the user taps Share and picks an app.
 */
@Composable
fun ReportsScreen(
    viewModel: ReportsViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    var note by rememberSaveable { mutableStateOf("") }
    ScreenScaffold(stringResource(R.string.reports_title), stringResource(R.string.navigate_up), onBack) {
        Hint(stringResource(R.string.reports_intro))
        if (!state.enabled) {
            Body(stringResource(R.string.reports_off))
        } else {
            OutlinedTextField(
                value = note,
                onValueChange = { note = it.take(NOTE_MAX) },
                label = { Text(stringResource(R.string.reports_note_label)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = {
                    viewModel.reportMiss(note)
                    note = ""
                },
                modifier = Modifier.testTag(REPORT_MISS_TAG),
            ) { Text(stringResource(R.string.reports_report_miss)) }
        }
        SectionTitle(stringResource(R.string.reports_saved))
        if (state.reports.isEmpty()) {
            Body(stringResource(R.string.reports_none))
        } else {
            GroupCard {
                state.reports.forEachIndexed { index, item ->
                    if (index > 0) RowDivider()
                    ReportRow(
                        item,
                        onNote = { viewModel.setNote(item.report.id, it) },
                        onShare = { viewModel.share(item.report.id) { file -> context.shareReport(file) } },
                        onDelete = { viewModel.delete(item.report.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReportRow(
    item: ReportItem,
    onNote: (String) -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    val report = item.report
    var note by rememberSaveable(report.id) { mutableStateOf(report.note) }
    val time = formatClockTime(report.createdMillis, uiLocale())
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    ) {
        Text(
            if (item.appLabel != null) stringResource(R.string.reports_item_title, time, isolate(item.appLabel)) else time,
            style = MaterialTheme.typography.titleSmall,
        )
        Hint(pluralStringResource(R.plurals.reports_item_captures, report.captures, report.captures))
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(NOTE_MAX) },
            label = { Text(stringResource(R.string.reports_note_label)) },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (note != report.note) TextButton(onClick = { onNote(note) }) { Text(stringResource(R.string.reports_save_note)) }
            OutlinedButton(onClick = {
                if (note != report.note) onNote(note)
                onShare()
            }) { Text(stringResource(R.string.reports_share)) }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.reports_delete)) }
        }
    }
}

/** Opens the share sheet for a report zip. The receiving app gets read access to this one file only. */
private fun Context.shareReport(file: File) {
    val uri = FileProvider.getUriForFile(this, "$packageName.reports", file)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("application/zip")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(file.name, uri)
    try {
        startActivity(Intent.createChooser(send, getString(R.string.reports_share_title)))
    } catch (_: ActivityNotFoundException) {
        // No app can receive a file; the report stays on the phone.
    }
}

private const val NOTE_MAX = 2_000
