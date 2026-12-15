package com.ghadd.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF0F6B64),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFBCEEE6),
        onPrimaryContainer = Color(0xFF00201D),
        secondary = Color(0xFF4A6360),
        secondaryContainer = Color(0xFFCCE8E3),
        onSecondaryContainer = Color(0xFF05201D),
        tertiary = Color(0xFF7A5A00),
        tertiaryContainer = Color(0xFFFFDF9E),
        onTertiaryContainer = Color(0xFF261A00),
        background = Color(0xFFF6FBF9),
        surface = Color(0xFFF6FBF9),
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
        surface = Color(0xFF0E1514),
        errorContainer = Color(0xFF93000A),
        onErrorContainer = Color(0xFFFFDAD6),
    )

/** Calm teal theme. Dynamic color on Android 12 and later; a fixed palette otherwise. */
@Composable
fun GhaddTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            darkTheme -> DarkColors
            else -> LightColors
        }
    MaterialTheme(colorScheme = colors, content = content)
}
