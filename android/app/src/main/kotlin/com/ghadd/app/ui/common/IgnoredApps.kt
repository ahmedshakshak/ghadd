package com.ghadd.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ghadd.app.R
import com.ghadd.app.data.AppEntry
import kotlinx.coroutines.delay

const val UNIGNORED_BAR_TAG = "unignored_bar"

/** An "Apps the … ignores" list: ignored apps on top, the rest below with a search (item 5, decision 0045). */
data class IgnoreListUiState(
    val loading: Boolean = true,
    val query: String = "",
    /** Ignored now, A to Z. The search does not hide them. */
    val ignored: List<AppEntry> = emptyList(),
    /** Every other app that matches the search. */
    val others: List<AppEntry> = emptyList(),
) {
    companion object {
        /** Splits [apps] into ignored and others. Ignored apps that are no longer installed are left out. */
        fun of(
            apps: List<AppEntry>?,
            ignored: Set<String>,
            query: String,
        ): IgnoreListUiState {
            val needle = query.trim()
            val all = apps.orEmpty()
            return IgnoreListUiState(
                loading = apps == null,
                query = query,
                ignored = all.filter { it.packageName in ignored },
                others =
                    all
                        .filter { it.packageName !in ignored }
                        .filter { needle.isEmpty() || it.label.contains(needle, true) || it.packageName.contains(needle, true) },
            )
        }
    }
}

/**
 * The shared screen of "Apps the shield ignores" and "Apps the filter ignores": same words, same
 * layout (item 8). "Stop ignoring" moves the app down and shows Undo for a few seconds.
 */
@Composable
fun IgnoredAppsContent(
    title: String,
    body: String,
    state: IgnoreListUiState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onSetIgnored: (AppEntry, Boolean) -> Unit,
    note: String? = null,
) {
    var undo by remember { mutableStateOf<AppEntry?>(null) }
    ScreenScaffold(
        title,
        stringResource(R.string.navigate_up),
        onBack,
        bottomBar = {
            undo?.let { app ->
                LaunchedEffect(app) {
                    delay(UNDO_MILLIS)
                    undo = null
                }
                Surface(
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    shape = RoundedCornerShape(12.dp),
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(12.dp)
                            .testTag(UNIGNORED_BAR_TAG),
                ) {
                    Row(
                        Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.unignored_bar, isolate(app.label)),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        TextButton(onClick = {
                            onSetIgnored(app, true)
                            undo = null
                        }) { Text(stringResource(R.string.action_undo), color = MaterialTheme.colorScheme.inversePrimary) }
                    }
                }
            }
        },
    ) {
        Body(body)
        if (note != null) Hint(note)
        if (state.ignored.isNotEmpty()) {
            GroupLabel(stringResource(R.string.ignored_now, state.ignored.size))
            GroupCard {
                state.ignored.forEachIndexed { index, app ->
                    if (index > 0) RowDivider()
                    AppRow(app) {
                        val desc = stringResource(R.string.stop_ignoring_desc, app.label)
                        OutlinedButton(
                            onClick = {
                                onSetIgnored(app, false)
                                undo = app
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                            contentPadding = ButtonDefaults.TextButtonContentPadding,
                            modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = desc },
                        ) { Text(stringResource(R.string.action_stop_ignoring), color = MaterialTheme.colorScheme.primary) }
                    }
                }
            }
        }
        GroupLabel(stringResource(R.string.other_apps))
        OutlinedTextField(
            value = state.query,
            onValueChange = onQuery,
            placeholder = { Text(stringResource(R.string.allowlist_search)) },
            leadingIcon = { Icon(GhaddIcons.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            state.loading -> Body(stringResource(R.string.allowlist_loading))
            state.others.isEmpty() -> Body(stringResource(R.string.allowlist_empty))
            else ->
                GroupCard {
                    state.others.forEachIndexed { index, app ->
                        if (index > 0) RowDivider()
                        AppRow(app) {
                            val desc = stringResource(R.string.ignore_desc, app.label)
                            TextButton(
                                onClick = { onSetIgnored(app, true) },
                                modifier = Modifier.semantics { contentDescription = desc },
                            ) { Text(stringResource(R.string.action_ignore), fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
        }
    }
}

@Composable
private fun AppRow(
    app: AppEntry,
    action: @Composable () -> Unit,
) {
    Row(Modifier.fillMaxWidth().heightIn(min = MinTouchTarget).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        LetterTile(app)
        Spacer(Modifier.width(12.dp))
        Text(app.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        action()
    }
}

/**
 * A coloured tile with the app's first letter, the app's icon in Ghadd. Letters, not app icons: no
 * pictures of people (decisions 0026, 0045). Home's last-app card uses it too. Decorative for TalkBack.
 */
@Composable
fun LetterTile(
    app: AppEntry,
    modifier: Modifier = Modifier,
    size: Dp = 34.dp,
) {
    val color = TILE_COLORS[(app.packageName.hashCode() and Int.MAX_VALUE) % TILE_COLORS.size]
    // The letter keeps its share of the tile at every size and font scale.
    val letterSize = with(LocalDensity.current) { (size * LETTER_SHARE).toSp() }
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * CORNER_SHARE))
            .background(color)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            app.label.take(1).uppercase(),
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = letterSize,
            lineHeight = letterSize,
        )
    }
}

private const val LETTER_SHARE = 0.47f
private const val CORNER_SHARE = 0.3f

private val TILE_COLORS =
    listOf(
        Color(0xFF5B63B7),
        Color(0xFF3C8D5A),
        Color(0xFF4C7FB8),
        Color(0xFF7A7F86),
        Color(0xFFC2793A),
        Color(0xFF3E6F8E),
        Color(0xFF8E5A9E),
    )

/** How long "Undo" stays after "Stop ignoring". */
const val UNDO_MILLIS = 6_000L
