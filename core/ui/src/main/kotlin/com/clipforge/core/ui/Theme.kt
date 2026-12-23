package com.clipforge.core.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFF5138D8),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE8E2FF),
    onPrimaryContainer = Color(0xFF1E0B63),
    secondary = Color(0xFFB84A16),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDCCF),
    onSecondaryContainer = Color(0xFF3A0F00),
    tertiary = Color(0xFF007C80),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFF9CF1F2),
    onTertiaryContainer = Color(0xFF002021),
    background = Color(0xFFFAF8FF),
    onBackground = Color(0xFF191822),
    surface = Color(0xFFFAF8FF),
    onSurface = Color(0xFF191822),
    surfaceVariant = Color(0xFFE6E2F0),
    onSurfaceVariant = Color(0xFF484650),
    surfaceContainer = Color(0xFFF1EEF8),
    surfaceContainerHigh = Color(0xFFEBE7F4),
    surfaceContainerHighest = Color(0xFFE5E0EF),
    outline = Color(0xFF797683),
    outlineVariant = Color(0xFFC9C5D5),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFC9BFFF),
    onPrimary = Color(0xFF2B118C),
    primaryContainer = Color(0xFF4330B8),
    onPrimaryContainer = Color(0xFFE8E2FF),
    secondary = Color(0xFFFFB695),
    onSecondary = Color(0xFF592000),
    secondaryContainer = Color(0xFF823216),
    onSecondaryContainer = Color(0xFFFFDCCF),
    tertiary = Color(0xFF4BD6DA),
    onTertiary = Color(0xFF003739),
    tertiaryContainer = Color(0xFF005052),
    onTertiaryContainer = Color(0xFF9CF1F2),
    background = Color(0xFF101118),
    onBackground = Color(0xFFE6E2EC),
    surface = Color(0xFF101118),
    onSurface = Color(0xFFE6E2EC),
    surfaceVariant = Color(0xFF484650),
    onSurfaceVariant = Color(0xFFCAC5D5),
    surfaceContainer = Color(0xFF191A23),
    surfaceContainerHigh = Color(0xFF23242F),
    surfaceContainerHighest = Color(0xFF2E303B),
    outline = Color(0xFF938E9C),
    outlineVariant = Color(0xFF484650),
    error = Color(0xFFFFB4AB),
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

private val base = Typography()
private val AppTypography = Typography(
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 14.sp),
)

@Composable
fun ClipForgeTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = AppShapes,
        typography = AppTypography,
        content = content,
    )
}
