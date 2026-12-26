package com.kastaem.stock.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Kastaem's colours, the same as the personal app's theme (kastaem-android
 * `ui/theme/SpreangTheme.kt`): navy main colour, burgundy second, gold accent. Change them
 * in both places.
 *
 * Unlike the personal app this one follows the system's dark mode: storerooms are dim and
 * a scanner is used for hours. Scan results paint their own green and red over this.
 */
private object KastaemColors {
    val Navy = Color(0xFF292E6F)
    val NavyLight = Color(0xFFDEE0FF)
    val NavyDark = Color(0xFF12164A)
    val Burgundy = Color(0xFF941C3B)
    val BurgundyLight = Color(0xFFFFD9DE)
    val BurgundyDark = Color(0xFF3F0013)
    val Gold = Color(0xFF9C8A10)
    val GoldLight = Color(0xFFF6E37A)
    val GoldDark = Color(0xFF211B00)
}

private val LightColors = lightColorScheme(
    primary = KastaemColors.Navy,
    onPrimary = Color.White,
    primaryContainer = KastaemColors.NavyLight,
    onPrimaryContainer = KastaemColors.NavyDark,
    secondary = KastaemColors.Burgundy,
    onSecondary = Color.White,
    secondaryContainer = KastaemColors.BurgundyLight,
    onSecondaryContainer = KastaemColors.BurgundyDark,
    tertiary = KastaemColors.Gold,
    onTertiary = KastaemColors.GoldDark,
    tertiaryContainer = KastaemColors.GoldLight,
    onTertiaryContainer = KastaemColors.GoldDark,
    background = Color(0xFFFBF8FF),
    onBackground = Color(0xFF1B1B21),
    surface = Color(0xFFFBF8FF),
    onSurface = Color(0xFF1B1B21),
    surfaceVariant = Color(0xFFE3E1EC),
    onSurfaceVariant = Color(0xFF46464F),
    outline = Color(0xFF77767F),
    outlineVariant = Color(0xFFC7C5D0),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFBCC2FF),
    onPrimary = Color(0xFF1D2161),
    primaryContainer = KastaemColors.Navy,
    onPrimaryContainer = KastaemColors.NavyLight,
    secondary = Color(0xFFFFB1BF),
    onSecondary = Color(0xFF5F0021),
    secondaryContainer = KastaemColors.Burgundy,
    onSecondaryContainer = KastaemColors.BurgundyLight,
    tertiary = Color(0xFFDEC74E),
    onTertiary = Color(0xFF3A3000),
    tertiaryContainer = KastaemColors.Gold,
    onTertiaryContainer = KastaemColors.GoldDark,
    background = Color(0xFF121318),
    onBackground = Color(0xFFE4E1E9),
    surface = Color(0xFF121318),
    onSurface = Color(0xFFE4E1E9),
    surfaceVariant = Color(0xFF46464F),
    onSurfaceVariant = Color(0xFFC7C5D0),
    outline = Color(0xFF91909A),
    outlineVariant = Color(0xFF46464F),
    error = Color(0xFFFFB4AB),
)

@Composable
fun StockTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
