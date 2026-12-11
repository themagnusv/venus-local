package dev.magnusv.venuslocal.core.designsystem.theme

import androidx.compose.ui.graphics.Color

internal object Palette {
    val Night = Color(0xFF07090C)
    val Surface = Color(0xFF14171C)
    val SurfaceHigh = Color(0xFF1C2027)
    val SurfaceHighest = Color(0xFF262B33)
    val Outline = Color(0xFF2E343D)
    val TextPrimary = Color(0xFFF2F4F7)
    val TextSecondary = Color(0xFF9AA3AE)
    val TextTertiary = Color(0xFF626B76)

    val Cyan = Color(0xFF3DD6D0)
    val CyanDim = Color(0xFF1F6F6C)
    val Amber = Color(0xFFFFB547)
    val Green = Color(0xFF4CD787)
    val Red = Color(0xFFFF6B6B)
    val Violet = Color(0xFFA78BFA)
    val Slate = Color(0xFF7FA3C6)
}

/** Meaning-based colours used across screens, so a "charging" accent is the same everywhere. */
object EnergyColors {
    val Charging = Palette.Green
    val Discharging = Palette.Amber
    /** Mains: a calm blue, apart from the cyan the app uses for its own controls. */
    val Grid = Palette.Slate
    val Backup = Palette.Violet
    val Solar = Color(0xFFFFD84D)
    val Warning = Palette.Amber
    val Danger = Palette.Red
    /** The charge while nothing moves: the cyan of the battery's own light ring. */
    val Idle = Palette.Cyan
}
