package app.litepdf.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.litepdf.data.ThemeMode

val Indigo = Color(0xFF5B4BDB)
val Coral = Color(0xFFFF7A59)
val Mint = Color(0xFF2BB673)
val Amber = Color(0xFFF2A516)

private val Light = lightColorScheme(
    primary = Indigo, onPrimary = Color.White,
    primaryContainer = Color(0xFFE4DFFF), onPrimaryContainer = Color(0xFF1A0E6B),
    secondary = Coral, onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDD3), onSecondaryContainer = Color(0xFF3A0B00),
    tertiary = Mint, tertiaryContainer = Color(0xFFCFF5E1), onTertiaryContainer = Color(0xFF00391C),
    background = Color(0xFFF7F4FF), onBackground = Color(0xFF1B1A22),
    surface = Color(0xFFFDFBFF), onSurface = Color(0xFF1B1A22),
    surfaceVariant = Color(0xFFE7E3F3), onSurfaceVariant = Color(0xFF48455A),
    surfaceContainer = Color(0xFFF1EDFB), surfaceContainerHigh = Color(0xFFEBE7F6), surfaceContainerLow = Color(0xFFF8F5FF),
    outline = Color(0xFF79768C), outlineVariant = Color(0xFFCAC5DC),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFC6BFFF), onPrimary = Color(0xFF2B1BA0),
    primaryContainer = Color(0xFF4335B8), onPrimaryContainer = Color(0xFFE4DFFF),
    secondary = Color(0xFFFFB59F), onSecondary = Color(0xFF5E1700),
    secondaryContainer = Color(0xFF7E2C12), onSecondaryContainer = Color(0xFFFFDBD0),
    tertiary = Color(0xFF7FDBA8), tertiaryContainer = Color(0xFF005230), onTertiaryContainer = Color(0xFFCFF5E1),
    background = Color(0xFF15131C), onBackground = Color(0xFFE6E1EC),
    surface = Color(0xFF15131C), onSurface = Color(0xFFE6E1EC),
    surfaceVariant = Color(0xFF48455A), onSurfaceVariant = Color(0xFFCAC5DC),
    surfaceContainer = Color(0xFF211F29), surfaceContainerHigh = Color(0xFF2B2934), surfaceContainerLow = Color(0xFF1C1A23),
    outline = Color(0xFF938FA6), outlineVariant = Color(0xFF48455A),
)

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme(); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true
}

@Composable
fun LitePdfTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isDark(mode)) Dark else Light,
        shapes = Shapes(
            small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(24.dp),
        ),
        content = content,
    )
}
