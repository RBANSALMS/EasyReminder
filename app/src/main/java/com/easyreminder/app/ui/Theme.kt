package com.easyreminder.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1565C0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E5FF),
    onPrimaryContainer = Color(0xFF0D2B5B),
    secondary = Color(0xFF2E7D32),
    onSecondary = Color.White,
    error = Color(0xFFC62828),
    background = Color(0xFFF7F9FC),
    onBackground = Color(0xFF1A1C1E),
    surface = Color.White,
    onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFE8EDF5),
    onSurfaceVariant = Color(0xFF44474E)
)

@Composable
fun EasyReminderTheme(textScale: Float = 1f, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors) {
        TextScale(textScale, content)
    }
}

/** Scales every sp size on top of the phone's own font-size setting. */
@Composable
fun TextScale(scale: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * scale),
        content = content
    )
}
