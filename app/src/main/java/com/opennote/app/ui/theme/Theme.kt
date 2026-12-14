package com.opennote.app.ui.theme

import androidx.compose.ui.graphics.Color
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF91C5FF), onPrimary = Color(0xFF00315D),
    primaryContainer = Color(0xFF183E65), onPrimaryContainer = Color(0xFFD8EAFF),
    background = Color(0xFF181A1E), surface = Color(0xFF202328),
    surfaceVariant = Color(0xFF2B3038), outlineVariant = Color(0xFF41464F)
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF186BC4), onPrimary = Color.White,
    primaryContainer = Color(0xFFE3F0FF), onPrimaryContainer = Color(0xFF124E89),
    secondaryContainer = Color(0xFFE3F0FF), onSecondaryContainer = Color(0xFF124E89),
    secondary = Color(0xFF546579), background = Color(0xFFF5F6F8),
    surface = Color.White, surfaceVariant = Color(0xFFEEF1F5),
    onSurface = Color(0xFF222833), onSurfaceVariant = Color(0xFF626C7B),
    outlineVariant = Color(0xFFE0E4EB)
)

@Composable
fun OpenNoteTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}