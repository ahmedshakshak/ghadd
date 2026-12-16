package com.ghadd.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF0F6B64),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBCEEE6),
        onPrimaryContainer = Color(0xFF00332E),
        secondary = Color(0xFF4A6360),
        secondaryContainer = Color(0xFFCCE8E3),
        onSecondaryContainer = Color(0xFF05201D),
        tertiary = Color(0xFF8A6100),
        tertiaryContainer = Color(0xFFFFE6B0),
        onTertiaryContainer = Color(0xFF3D2B00),
        background = Color(0xFFF6FBF9),
        onBackground = Color(0xFF172120),
        surface = Color(0xFFF6FBF9),
        onSurface = Color(0xFF172120),
        onSurfaceVariant = Color(0xFF52615F),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFFFFFFF),
        surfaceContainerHigh = Color(0xFFFFFFFF),
        surfaceContainerHighest = Color(0xFFE1E6E5),
        inverseSurface = Color(0xFF2B3231),
        inverseOnSurface = Color(0xFFECF2F0),
        inversePrimary = Color(0xFF68D9CC),
        outline = Color(0xFF74807E),
        outlineVariant = Color(0xFFD5E2DF),
        errorContainer = Color(0xFFFFDAD6),
        onErrorContainer = Color(0xFF410002),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFF68D9CC),
        onPrimary = Color(0xFF003732),
        primaryContainer = Color(0xFF00504A),
        onPrimaryContainer = Color(0xFFBCEEE6),
        secondary = Color(0xFFB1CCC7),
        secondaryContainer = Color(0xFF334B47),
        onSecondaryContainer = Color(0xFFCCE8E3),
        tertiary = Color(0xFFEBC248),
        tertiaryContainer = Color(0xFF5B4300),
        onTertiaryContainer = Color(0xFFFFDF9E),
        background = Color(0xFF0E1514),
        onBackground = Color(0xFFDDE4E2),
        surface = Color(0xFF0E1514),
        onSurface = Color(0xFFDDE4E2),
        onSurfaceVariant = Color(0xFFBEC9C6),
        surfaceContainerLowest = Color(0xFF172120),
        surfaceContainerLow = Color(0xFF172120),
        surfaceContainer = Color(0xFF1B2524),
        surfaceContainerHigh = Color(0xFF222C2B),
        surfaceContainerHighest = Color(0xFF2B3534),
        inverseSurface = Color(0xFFDDE4E2),
        inverseOnSurface = Color(0xFF2B3231),
        inversePrimary = Color(0xFF0F6B64),
        outline = Color(0xFF889391),
        outlineVariant = Color(0xFF3B4644),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
    )

/**
 * The three status colours of Home (decision 0045): teal means on, grey means paused by you, amber
 * means something needs attention. Fixed, so they mean the same on every phone.
 */
@Immutable
data class StatusColors(
    /** Soft teal behind feature icons and the selected option. */
    val soft: Color,
    val amber: Color,
    val onAmber: Color,
    val amberContainer: Color,
    val amberSoft: Color,
    val amberInk: Color,
    val amberLine: Color,
    val off: Color,
    val offContainer: Color,
    val offSoft: Color,
)

private val LightStatus =
    StatusColors(
        soft = Color(0xFFE3F3F0),
        amber = Color(0xFF8A6100),
        onAmber = Color(0xFFFFFFFF),
        amberContainer = Color(0xFFFFE6B0),
        amberSoft = Color(0xFFFFF4D9),
        amberInk = Color(0xFF3D2B00),
        amberLine = Color(0xFFEBCB7D),
        off = Color(0xFF5E6A68),
        offContainer = Color(0xFFE4E9E8),
        offSoft = Color(0xFFF0F3F2),
    )

private val DarkStatus =
    StatusColors(
        soft = Color(0xFF1F3532),
        amber = Color(0xFFEBC248),
        onAmber = Color(0xFF3D2B00),
        amberContainer = Color(0xFF5B4300),
        amberSoft = Color(0xFF2B2310),
        amberInk = Color(0xFFFFDF9E),
        amberLine = Color(0xFF6B5420),
        off = Color(0xFFB4BFBD),
        offContainer = Color(0xFF333D3B),
        offSoft = Color(0xFF1C2322),
    )

val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** Shortcut to the status colours of the current theme. */
val statusColors: StatusColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStatusColors.current

/**
 * Calm teal theme with a fixed palette (decision 0045): no dynamic colour, so teal, grey and amber
 * mean the same on every phone. Dark theme follows the phone.
 */
@Composable
fun GhaddTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalStatusColors provides if (darkTheme) DarkStatus else LightStatus) {
        MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
    }
}
