package com.ghadd.app.ui.filter

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.ghadd.app.R
import com.ghadd.app.ui.common.listNameRes
import com.ghadd.core.dns.UserAllow

/** Display name of the list, rule or protection behind an activity row. Unknown ids show as they are. */
@Composable
fun activityListName(id: String): String =
    when {
        id == UserAllow.LIST_ID -> stringResource(R.string.activity_by_you)
        id == "never-block" -> stringResource(R.string.list_never_block)
        id == "marriage-apps-allow" -> stringResource(R.string.list_marriage_apps_allow)
        id.startsWith(ActivityViewModel.BUILT_IN_PREFIX) -> stringResource(R.string.activity_builtin)
        else -> listNameRes(id)?.let { stringResource(it) } ?: id
    }
