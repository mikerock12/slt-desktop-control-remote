package br.com.smellsliketech.desktopcontrolremote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object SltColors {
    val BgDeep = Color(0xFF0B0D10)
    val BgCard = Color(0xFF141923)
    val BgCardAlt = Color(0xFF1B2230)
    val Border = Color(0xFF283142)
    val AccentOrange = Color(0xFFFF6B2C)
    val AccentOrangeLight = Color(0xFFFF8F5C)
    val TextPrimary = Color(0xFFF3F6FA)
    val TextSecondary = Color(0xFF9AA7BC)
    val OkGreen = Color(0xFF22C55E)
    val OkGreenBg = Color(0xFF143322)
    val WarnAmber = Color(0xFFF59E0B)
    val DangerRed = Color(0xFFEF4444)
}

private val DarkScheme = darkColorScheme(
    primary = SltColors.AccentOrange,
    onPrimary = SltColors.BgDeep,
    secondary = SltColors.AccentOrangeLight,
    background = SltColors.BgDeep,
    surface = SltColors.BgCard,
    surfaceVariant = SltColors.BgCardAlt,
    onBackground = SltColors.TextPrimary,
    onSurface = SltColors.TextPrimary,
    onSurfaceVariant = SltColors.TextSecondary,
    error = SltColors.DangerRed
)

@Composable
fun SltTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkScheme,
        content = content
    )
}
