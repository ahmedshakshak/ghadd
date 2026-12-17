package com.ghadd.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ghadd.app.ui.theme.statusColors

/**
 * Scrolling screen with a top bar. [onBack] null hides the back arrow; [backLabel] is what
 * TalkBack says for it. [bottomBar] stays below the scrolling part, for an undo bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenScaffold(
    title: String,
    backLabel: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit = {},
    navigationIcon: (@Composable () -> Unit)? = null,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { ScreenTitle(title) },
                navigationIcon = {
                    when {
                        navigationIcon != null -> navigationIcon()
                        onBack != null -> BackButton(backLabel, onBack)
                    }
                },
                actions = { actions() },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        bottomBar = bottomBar,
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** The back arrow of a top bar. It points the other way in right-to-left. */
@Composable
fun BackButton(
    label: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) { Icon(GhaddIcons.Back, contentDescription = label) }
}

/** The title in a top bar. TalkBack announces it as a heading. */
@Composable
fun ScreenTitle(text: String) {
    Text(text, modifier = Modifier.semantics { heading() })
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

/** A small label above a [GroupCard], with an optional icon. A heading for TalkBack. */
@Composable
fun GroupLabel(
    text: String,
    icon: ImageVector? = null,
) {
    Row(
        Modifier.padding(start = 2.dp, top = 8.dp).semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        // Upper case as in the design. Arabic has no case, so it stays as it is.
        Text(
            text.uppercase(LocalConfiguration.current.locales[0]),
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A white card with a thin border that holds rows, as in the design's settings groups. */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
            .padding(horizontal = 14.dp, vertical = 2.dp),
        content = content,
    )
}

/** The line between rows of a [GroupCard]. */
@Composable
fun RowDivider() {
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

/** Smallest size for anything the user can tap (Android guideline: 48 dp). */
val MinTouchTarget = 48.dp

/**
 * Wraps text that may run the other way (a domain, an app name, a version) so it keeps its own
 * direction inside a sentence in the other direction.
 */
fun isolate(text: String): String =
    android.text.BidiFormatter
        .getInstance()
        .unicodeWrap(text)

/** Text that always reads left to right, such as a web address. */
@Composable
fun LtrText(
    text: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
) {
    Text(text, style = style.copy(textDirection = TextDirection.Ltr), modifier = modifier)
}

@Composable
fun Body(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(text, style = MaterialTheme.typography.bodyLarge, modifier = modifier)
}

@Composable
fun Hint(
    text: String,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
    enabled: Boolean = true,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.dimmedUnless(enabled),
        textAlign = textAlign,
        modifier = modifier,
    )
}

/** Material's look for a control that cannot be used now: the same colour at 38%. */
fun Color.dimmedUnless(enabled: Boolean): Color = if (enabled) this else copy(alpha = DISABLED_ALPHA)

private const val DISABLED_ALPHA = 0.38f

@Composable
fun BulletList(items: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { item ->
            Row {
                Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.clearAndSetSemantics {})
                Spacer(Modifier.width(8.dp))
                Text(item, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** One radio option with a title and an optional description. [enabled] false shows it dimmed and inert. */
@Composable
fun RadioRow(
    selected: Boolean,
    onSelect: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .selectable(selected = selected, enabled = enabled, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = LocalContentColor.current.dimmedUnless(enabled))
            if (description != null) Hint(description, enabled = enabled)
        }
    }
}

/**
 * One switch with a title and optional lines below it. [enabled] false shows it dimmed and inert;
 * [note] then says why, at full strength.
 */
@Composable
fun SwitchRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    details: List<String> = emptyList(),
    enabled: Boolean = true,
    note: String? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .toggleable(value = checked, enabled = enabled, onValueChange = onChange, role = Role.Switch)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = LocalContentColor.current.dimmedUnless(enabled))
            details.forEach { Hint(it, enabled = enabled) }
            if (note != null) Hint(note)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

/**
 * A row that opens another screen: title, the current value below it, and a chevron. TalkBack
 * reads it as one button. [icon] is drawn before the title.
 */
@Composable
fun NavRow(
    title: String,
    value: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary.dimmedUnless(enabled))
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = LocalContentColor.current.dimmedUnless(enabled))
            if (value != null) Hint(value)
        }
        Icon(GhaddIcons.Chevron, contentDescription = null, tint = MaterialTheme.colorScheme.outline.dimmedUnless(enabled))
    }
}

/** A choice drawn as a card: the first-run choice of whom to hide. */
@Composable
fun OptionCard(
    selected: Boolean,
    onSelect: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = MinTouchTarget)
            .clip(shape)
            .background(if (selected) statusColors.soft else MaterialTheme.colorScheme.surfaceContainerLowest)
            .border(
                if (selected) {
                    BorderStroke(
                        2.dp,
                        MaterialTheme.colorScheme.primary,
                    )
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                },
                shape,
            ).selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            if (description != null) Hint(description)
        }
    }
}

/** A pill with two or three choices side by side. Each choice is a radio button for TalkBack. */
@Composable
fun <T> Segmented(
    options: List<T>,
    selected: T?,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    enabled: Boolean = true,
) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier
            .then(if (wide) Modifier.fillMaxWidth() else Modifier)
            .clip(shape)
            .border(1.dp, MaterialTheme.colorScheme.outline, shape)
            .selectableGroup(),
    ) {
        options.forEachIndexed { index, option ->
            val on = option == selected
            if (index > 0) Box(Modifier.width(1.dp).height(MinTouchTarget).background(MaterialTheme.colorScheme.outlineVariant))
            Box(
                Modifier
                    .then(if (wide) Modifier.weight(1f) else Modifier)
                    .heightIn(min = MinTouchTarget)
                    .background(if (on) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .selectable(selected = on, enabled = enabled, onClick = { onSelect(option) }, role = Role.RadioButton)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    color =
                        (if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface).dimmedUnless(
                            enabled,
                        ),
                )
            }
        }
    }
}

/** Where the user stands, as one picture: teal check, grey pause or amber "!". */
enum class EmblemTone { ON, PAUSED, ATTENTION }

/** The big round shield above the headline. Decorative: the headline says the same. */
@Composable
fun Emblem(
    tone: EmblemTone,
    modifier: Modifier = Modifier,
    size: Int = 100,
) {
    val (fill, ink, ring) =
        when (tone) {
            EmblemTone.ON -> Triple(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.primary, statusColors.soft)
            EmblemTone.PAUSED -> Triple(statusColors.offContainer, statusColors.off, statusColors.offSoft)
            EmblemTone.ATTENTION -> Triple(statusColors.amberContainer, statusColors.amber, statusColors.amberSoft)
        }
    val icon =
        when (tone) {
            EmblemTone.ON -> GhaddIcons.Shield
            EmblemTone.PAUSED -> GhaddIcons.ShieldPause
            EmblemTone.ATTENTION -> GhaddIcons.ShieldAlert
        }
    Box(
        modifier
            .size((size + 24).dp)
            .clip(CircleShape)
            .background(ring)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size((size / 2).dp))
        }
    }
}

/** Ghadd's round logo: the closed eye on teal. */
@Composable
fun Logo(modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary)
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Icon(GhaddIcons.Eye, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
    }
}

/** Page dots of first run. Hidden from TalkBack: the screen says which step it is. */
@Composable
fun PageDots(
    count: Int,
    current: Int,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 2.dp).clearAndSetSemantics {},
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        repeat(count) { i ->
            val on = i == current
            Box(
                Modifier
                    .height(7.dp)
                    .width(if (on) 18.dp else 7.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
            )
        }
    }
}

/** A soft teal box with one sentence, as on top of the block lists. */
@Composable
fun SummaryBox(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        modifier =
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(statusColors.soft)
                .padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

@Composable
fun InfoCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    container: Color = statusColors.amberSoft,
    content: Color = statusColors.amberInk,
    action: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Column(Modifier.padding(PaddingValues(16.dp)), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Text(body, style = MaterialTheme.typography.bodyMedium)
            action?.invoke()
        }
    }
}
