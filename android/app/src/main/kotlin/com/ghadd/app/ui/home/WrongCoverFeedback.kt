package com.ghadd.app.ui.home

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.data.AppEntry
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.isolate

/**
 * "This was wrong" for the last app (decision 0036). Counts it on the phone, then points to "Let
 * the shield ignore …" just below. Hidden once the shield already ignores the app.
 */
@Composable
fun WrongCoverFeedback(
    app: AppEntry,
    allowed: Boolean,
    onReport: () -> Unit,
) {
    if (allowed) return
    var noted by rememberSaveable(app.packageName) { mutableStateOf(false) }
    if (noted) {
        Hint(stringResource(R.string.wrong_cover_noted, isolate(app.label)))
    } else {
        TextButton(onClick = {
            onReport()
            noted = true
        }) { Text(stringResource(R.string.wrong_cover_action, isolate(app.label))) }
    }
}
