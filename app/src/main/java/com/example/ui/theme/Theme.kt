package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

private val GliderDarkColorScheme = darkColorScheme(
    primary = ElectricSky,
    onPrimary = Color(0xFF041E2E),
    primaryContainer = SkyContainerDark,
    onPrimaryContainer = OnSkyContainerDark,
    secondary = GlacialCyan,
    onSecondary = Color(0xFF042228),
    secondaryContainer = Color(0xFF0C3640),
    onSecondaryContainer = Color(0xFFA5F3FC),
    tertiary = VerifiedEmerald,
    onTertiary = Color(0xFF032318),
    tertiaryContainer = VerifiedContainerDark,
    onTertiaryContainer = Color(0xFFA7F3D0),
    background = MidnightNavy,
    onBackground = TextPrimaryDark,
    surface = ElevatedNavy,
    onSurface = TextPrimaryDark,
    surfaceVariant = SurfaceCardDark,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = MidnightNavy,
    surfaceContainerLow = DeepSlate,
    surfaceContainer = ElevatedNavy,
    surfaceContainerHigh = SurfaceCardDark,
    surfaceContainerHighest = SurfaceCardHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineSubtleDark,
    error = ErrorCoral,
    onError = Color(0xFF3A0A0D),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFECACA),
)

private val GliderLightColorScheme = lightColorScheme(
    primary = SkyDeep,
    onPrimary = Color.White,
    primaryContainer = SkyContainerLight,
    onPrimaryContainer = OnSkyContainerLight,
    secondary = Color(0xFF0891B2),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFFAFE),
    onSecondaryContainer = Color(0xFF155E75),
    tertiary = Color(0xFF059669),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD1FAE5),
    onTertiaryContainer = Color(0xFF065F46),
    background = GlacialBackgroundLight,
    onBackground = TextPrimaryLight,
    surface = SurfaceLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = SurfaceCardLight,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = SurfaceLight,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = SurfaceLight,
    surfaceContainerHigh = SurfaceCardLight,
    surfaceContainerHighest = Color(0xFFE2E8F0),
    outline = OutlineLight,
    outlineVariant = OutlineSubtleLight,
    error = ErrorLight,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = Color(0xFF991B1B),
)

val GliderShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun GliderStoreTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) GliderDarkColorScheme else GliderLightColorScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = !darkTheme
                insetsController.isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = GliderShapes,
        content = content
    )
}
