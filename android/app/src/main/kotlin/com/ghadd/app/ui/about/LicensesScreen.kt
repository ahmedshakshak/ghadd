package com.ghadd.app.ui.about

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.data.LicenseDoc
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.LtrText
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.ScreenTitle
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.isolate

const val LICENSE_TEXT_TAG = "license_text"

/** Open-source licenses: full texts and the generated library list (decision 0040). */
@Composable
fun LicensesScreen(
    viewModel: LicensesViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.state.collectAsState()
    val open = state.open
    if (open != null) {
        LicenseText(open, state.openLines, onClose = viewModel::close)
        return
    }
    ScreenScaffold(stringResource(R.string.licenses_title), stringResource(R.string.navigate_up), onBack) {
        SectionTitle(stringResource(R.string.licenses_texts_title))
        state.docs.forEach { doc ->
            OutlinedButton(onClick = { viewModel.open(doc) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(doc.label())) }
        }
        if (state.loaded && LicenseDoc.MODEL_NOTICE !in state.docs) Hint(stringResource(R.string.licenses_no_model_notice))
        SectionTitle(stringResource(R.string.licenses_libraries_title))
        Hint(stringResource(R.string.licenses_libraries_body))
        state.libraries.forEach { group ->
            LtrText(group.group)
            Hint(stringResource(R.string.licenses_library_modules, isolate(group.modules.joinToString(", ")), isolate(group.license)))
        }
    }
}

/** One full text, line by line: the LiteRT notices alone are about 36,000 lines. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LicenseText(
    doc: LicenseDoc,
    lines: List<String>,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)
    Scaffold(
        topBar = {
            TopAppBar(
                title = { ScreenTitle(stringResource(doc.label())) },
                navigationIcon = { TextButton(onClick = onClose) { Text(stringResource(R.string.navigate_up)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).testTag(LICENSE_TEXT_TAG),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            items(lines) { line ->
                Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@StringRes
private fun LicenseDoc.label(): Int =
    when (this) {
        LicenseDoc.MODEL_NOTICE -> R.string.licenses_doc_model_notice
        LicenseDoc.APACHE_2 -> R.string.licenses_doc_apache
        LicenseDoc.LITERT_LICENSE -> R.string.licenses_doc_litert_license
        LicenseDoc.LITERT_NOTICES -> R.string.licenses_doc_litert_notices
    }
