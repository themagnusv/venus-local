package dev.magnusv.venuslocal.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val colors = darkColorScheme(
    primary = Palette.Cyan,
    onPrimary = Palette.Night,
    primaryContainer = Palette.CyanDim,
    onPrimaryContainer = Palette.TextPrimary,
    secondary = Palette.Amber,
    // Selected chips and segmented buttons: a surface step, not Material's default violet.
    secondaryContainer = Palette.SurfaceHighest,
    onSecondaryContainer = Palette.TextPrimary,
    tertiary = Palette.TextSecondary,
    tertiaryContainer = Palette.SurfaceHighest,
    onTertiaryContainer = Palette.TextPrimary,
    background = Palette.Night,
    onBackground = Palette.TextPrimary,
    surface = Palette.Surface,
    onSurface = Palette.TextPrimary,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.TextSecondary,
    surfaceContainerLowest = Palette.Night,
    surfaceContainerLow = Palette.Surface,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Palette.SurfaceHighest,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline,
    error = Palette.Red,
)

/** Small figures keep their width, so live values in rows and tiles don't shift as they change. */
private val base = TextStyle(fontFeatureSettings = "tnum")

private val typography = Typography(
    displayLarge = TextStyle(fontSize = 44.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontSize = 36.sp, fontWeight = FontWeight.Normal),
    headlineSmall = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Medium),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Medium),
    titleMedium = base.copy(fontSize = 16.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
    bodyLarge = base.copy(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = base.copy(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = base.copy(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = base.copy(fontSize = 15.sp, fontWeight = FontWeight.Medium),
    labelMedium = base.copy(fontSize = 13.sp, fontWeight = FontWeight.Medium),
    labelSmall = base.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
)

private val shapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
)

@Composable
fun VenusTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes, content = content)
}

/** Text colours beyond Material's two levels. */
object VenusText {
    val Tertiary = Palette.TextTertiary
}
