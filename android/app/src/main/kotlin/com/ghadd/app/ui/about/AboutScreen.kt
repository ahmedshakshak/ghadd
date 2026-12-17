package com.ghadd.app.ui.about

import androidx.annotation.StringRes
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.ghadd.app.BuildConfig
import com.ghadd.app.R
import com.ghadd.app.data.ModelRole
import com.ghadd.app.ui.common.Body
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.LtrText
import com.ghadd.app.ui.common.ScreenScaffold
import com.ghadd.app.ui.common.SectionTitle
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.openUrl

@StringRes
private fun ModelRole.label(): Int =
    when (this) {
        ModelRole.PERSON_DETECTOR -> R.string.about_models_detector
        ModelRole.FACE_DETECTOR -> R.string.about_models_face_detector
        ModelRole.GENDER_ENCODER -> R.string.about_models_classifier
        ModelRole.FACE_ENCODER -> R.string.about_models_face_classifier
    }

@Composable
fun AboutScreen(
    viewModel: AboutViewModel,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit = {},
    onOpenLicenses: () -> Unit = {},
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val sourceUrl = stringResource(R.string.about_source_url)
    val privacyUrl = stringResource(R.string.about_privacy_url)
    ScreenScaffold(stringResource(R.string.about_title), stringResource(R.string.navigate_up), onBack) {
        Hint(
            stringResource(R.string.about_version, isolate(BuildConfig.VERSION_NAME)),
            // Hidden entry to Diagnostics (decision 0035).
            Modifier.pointerInput(Unit) { detectTapGestures(onLongPress = { onOpenDiagnostics() }) },
        )
        SectionTitle(stringResource(R.string.about_license_title))
        Body(stringResource(R.string.about_license_body))
        SectionTitle(stringResource(R.string.about_models_title))
        state.models.forEach { m ->
            Body(stringResource(m.role.label(), isolate(m.name), isolate(m.license)))
            if (m.source.isNotBlank()) LtrText(m.source)
        }
        Hint(stringResource(R.string.about_models_data))
        OutlinedButton(onClick = onOpenLicenses) { Text(stringResource(R.string.about_open_licenses)) }
        SectionTitle(stringResource(R.string.about_source_title))
        LtrText(sourceUrl)
        OutlinedButton(onClick = { context.openUrl(sourceUrl) }) { Text(stringResource(R.string.action_open_source)) }
        SectionTitle(stringResource(R.string.about_privacy_title))
        Body(stringResource(R.string.about_privacy_body))
        OutlinedButton(onClick = { context.openUrl(privacyUrl) }) { Text(stringResource(R.string.about_privacy_policy)) }
        SectionTitle(stringResource(R.string.about_lists_title))
        Hint(stringResource(R.string.about_lists_body))
        if (state.loaded && state.attributions.isEmpty()) Body(stringResource(R.string.about_lists_none))
        state.attributions.forEach { a ->
            Body(isolate(a.text))
            Hint(stringResource(R.string.lists_license, isolate(a.license)))
        }
    }
}
