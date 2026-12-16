package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

@Immutable
data class NaqdiPalette(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val cardAlt: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val primary: Color,
    val primarySoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val transfer: Color,
    val transferSoft: Color
)

private val LightPalette = NaqdiPalette(
    isDark = false,
    bg = LightBg,
    card = LightSurface,
    cardAlt = LightSurfaceAlt,
    border = LightBorder,
    text = LightText,
    muted = LightMuted,
    primary = EmeraldPrimary,
    primarySoft = EmeraldSoftLight,
    danger = DangerLight,
    dangerSoft = DangerSoftLight,
    warning = WarningLight,
    warningSoft = WarningSoftLight,
    transfer = BlueTransferLight,
    transferSoft = BlueSoftLight
)

private val DarkPalette = NaqdiPalette(
    isDark = true,
    bg = DarkBg,
    card = DarkSurface,
    cardAlt = DarkSurfaceAlt,
    border = DarkBorder,
    text = DarkText,
    muted = DarkMuted,
    primary = EmeraldPrimaryDark,
    primarySoft = EmeraldSoftDark,
    danger = DangerDark,
    dangerSoft = DangerSoftDark,
    warning = WarningDark,
    warningSoft = WarningSoftDark,
    transfer = BlueTransferDark,
    transferSoft = BlueSoftDark
)

val LocalNaqdiPalette = staticCompositionLocalOf { LightPalette }

private val MaterialLightScheme = lightColorScheme(
    primary = EmeraldPrimary,
    onPrimary = Color.White,
    primaryContainer = EmeraldSoftLight,
    onPrimaryContainer = LightText,
    secondary = EmeraldPrimary,
    background = LightBg,
    onBackground = LightText,
    surface = LightSurface,
    onSurface = LightText,
    surfaceVariant = LightSurfaceAlt,
    onSurfaceVariant = LightMuted,
    outline = LightBorder,
    error = DangerLight
)

private val MaterialDarkScheme = darkColorScheme(
    primary = EmeraldPrimaryDark,
    onPrimary = Color.White,
    primaryContainer = EmeraldSoftDark,
    onPrimaryContainer = DarkText,
    secondary = EmeraldPrimaryDark,
    background = DarkBg,
    onBackground = DarkText,
    surface = DarkSurface,
    onSurface = DarkText,
    surfaceVariant = DarkSurfaceAlt,
    onSurfaceVariant = DarkMuted,
    outline = DarkBorder,
    error = DangerDark
)

@Composable
fun NaqdiTheme(
    darkTheme: Boolean,
    lang: String,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    val colorScheme = if (darkTheme) MaterialDarkScheme else MaterialLightScheme
    val layoutDirection = if (lang == "en") LayoutDirection.Ltr else LayoutDirection.Rtl

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalNaqdiPalette provides palette
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NaqdiTypography,
            content = content
        )
    }
}
