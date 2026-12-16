package com.ghadd.app.ui.home

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghadd.app.R
import com.ghadd.app.ui.common.GhaddIcons
import com.ghadd.app.ui.common.GroupCard
import com.ghadd.app.ui.common.Hint
import com.ghadd.app.ui.common.MinTouchTarget
import com.ghadd.app.ui.common.RowDivider
import com.ghadd.app.ui.common.formatClockTime
import com.ghadd.app.ui.common.isolate
import com.ghadd.app.ui.common.uiLocale
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

const val PAUSE_SHEET_TAG = "pause_sheet"

/** Hours on the custom wheel: 0 to 23. */
val PAUSE_HOURS: List<Int> = (0..23).toList()

/** Minutes on the custom wheel, in steps of 5. */
val PAUSE_MINUTES: List<Int> = (0..55 step 5).toList()

/** The custom pause, or null at 0 h 0 min (Pause stays off then). */
fun customPause(
    hours: Int,
    minutes: Int,
): Duration? = (hours.hours + minutes.minutes).takeIf { it > Duration.ZERO }

/**
 * The pause sheet (decision 0045): For 15 minutes, For 1 hour, Until I turn it back on, or
 * Custom…, which shows hours and minutes. One tap on a time pauses [feature].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PauseSheet(
    feature: Feature,
    onPause: (Duration?) -> Unit,
    onDismiss: () -> Unit,
    onBankingHelp: () -> Unit,
    now: () -> Long = System::currentTimeMillis,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var custom by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 20.dp).testTag(PAUSE_SHEET_TAG),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (custom) {
                CustomPause(feature, now, onCancel = { custom = false }) { onPause(it) }
            } else {
                PauseChoices(feature, onPause, onCustom = { custom = true }, onBankingHelp, onDismiss)
            }
        }
    }
}

@Composable
private fun SheetTitle(
    @StringRes text: Int,
) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun PauseChoices(
    feature: Feature,
    onPause: (Duration?) -> Unit,
    onCustom: () -> Unit,
    onBankingHelp: () -> Unit,
    onCancel: () -> Unit,
) {
    SheetTitle(if (feature == Feature.SHIELD) R.string.pause_title_shield else R.string.pause_title_filter)
    Hint(stringResource(if (feature == Feature.SHIELD) R.string.pause_hint_shield else R.string.pause_hint_filter))
    GroupCard {
        SheetRow(GhaddIcons.Clock, R.string.pause_15) { onPause(15.minutes) }
        RowDivider()
        SheetRow(GhaddIcons.Clock, R.string.pause_60) { onPause(1.hours) }
        RowDivider()
        SheetRow(GhaddIcons.Pause, R.string.pause_manual) { onPause(null) }
        RowDivider()
        SheetRow(GhaddIcons.Dial, R.string.pause_custom, chevron = true, onClick = onCustom)
    }
    // Android does not let an app switch its own accessibility service off (decision 0031).
    if (feature == Feature.SHIELD) {
        TextButton(onClick = onBankingHelp) { Text(stringResource(R.string.pause_banking), fontWeight = FontWeight.SemiBold) }
    }
    TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_cancel)) }
}

@Composable
private fun SheetRow(
    icon: ImageVector,
    @StringRes text: Int,
    chevron: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (chevron) Icon(GhaddIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
private fun CustomPause(
    feature: Feature,
    now: () -> Long,
    onCancel: () -> Unit,
    onPause: (Duration) -> Unit,
) {
    var hours by rememberSaveable { mutableIntStateOf(1) }
    var minutes by rememberSaveable { mutableIntStateOf(30) }
    SheetTitle(if (feature == Feature.SHIELD) R.string.pause_custom_title_shield else R.string.pause_custom_title_filter)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally)) {
        Wheel(hours, PAUSE_HOURS, { hours = it }, R.string.pause_hours, R.string.pause_hours_label)
        Wheel(minutes, PAUSE_MINUTES, { minutes = it }, R.string.pause_minutes, R.string.pause_minutes_label)
    }
    val duration = customPause(hours, minutes)
    if (duration != null) {
        val time = isolate(formatClockTime(now() + duration.inWholeMilliseconds, uiLocale()))
        val line = stringResource(R.string.pause_ends, time)
        Text(
            buildAnnotatedString {
                append(line)
                val at = line.indexOf(time)
                if (at >= 0) addStyle(SpanStyle(fontWeight = FontWeight.Bold), at, at + time.length)
            },
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget)) {
            Text(stringResource(R.string.action_cancel))
        }
        Button(
            onClick = { duration?.let(onPause) },
            enabled = duration != null,
            modifier = Modifier.weight(1f).heightIn(min = MinTouchTarget),
        ) { Text(stringResource(R.string.action_pause)) }
    }
}

/**
 * One wheel: the chosen value large in the middle, two neighbours on each side. Drag up or down,
 * or tap a neighbour. TalkBack reads it as a slider, so a swipe up or down changes it.
 */
@Composable
private fun Wheel(
    value: Int,
    values: List<Int>,
    onChange: (Int) -> Unit,
    @StringRes unit: Int,
    @StringRes label: Int,
) {
    val index = values.indexOf(value).coerceAtLeast(0)

    fun at(offset: Int) = values[(index + offset).mod(values.size)]
    val stepPx = with(LocalDensity.current) { 36.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }
    // The index as the drag sees it: one gesture can move several steps before the next recomposition.
    val latest = remember { mutableIntStateOf(index) }
    SideEffect { latest.intValue = index }
    val drag =
        rememberDraggableState { delta ->
            dragged += delta
            while (dragged <= -stepPx) {
                dragged += stepPx
                latest.intValue = (latest.intValue + 1).mod(values.size)
                onChange(values[latest.intValue])
            }
            while (dragged >= stepPx) {
                dragged -= stepPx
                latest.intValue = (latest.intValue - 1).mod(values.size)
                onChange(values[latest.intValue])
            }
        }
    val name = stringResource(label)
    Column(
        Modifier
            .width(112.dp)
            .draggable(drag, Orientation.Vertical, onDragStopped = { dragged = 0f })
            .clearAndSetSemantics {
                contentDescription = name
                stateDescription = "$value"
                progressBarRangeInfo = ProgressBarRangeInfo(index.toFloat(), 0f..(values.size - 1).toFloat(), steps = values.size - 2)
                setProgress { target ->
                    val next = target.roundToInt().coerceIn(0, values.size - 1)
                    if (next != index) onChange(values[next])
                    true
                }
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        WheelValue(at(-2), far = true) { onChange(at(-2)) }
        WheelValue(at(-1), far = false) { onChange(at(-1)) }
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
        Text(
            "$value",
            fontSize = 30.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
        HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.primary)
        WheelValue(at(1), far = false) { onChange(at(1)) }
        WheelValue(at(2), far = true) { onChange(at(2)) }
        Text(
            stringResource(unit),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun WheelValue(
    value: Int,
    far: Boolean,
    onClick: () -> Unit,
) {
    Text(
        "$value",
        fontSize = if (far) 15.sp else 19.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (far) 0.45f else 0.7f),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 5.dp),
    )
}
