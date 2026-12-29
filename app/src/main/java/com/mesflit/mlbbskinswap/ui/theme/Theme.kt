package com.mesflit.mlbbskinswap.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

data class SemanticColors(
    val success: Color,
    val error: Color,
    val subtleSurface: Color,
    val strongBorder: Color,
)

val LocalSemanticColors = staticCompositionLocalOf {
    SemanticColors(
        success = Color(0xFF4ADE80),
        error = Color(0xFFF87171),
        subtleSurface = Color(0xFF252830),
        strongBorder = Color(0xFF626875),
    )
}

private val DarkPalette = darkColorScheme(
    primary = Color(0xFFE59A38),
    onPrimary = Color(0xFF14120F),
    primaryContainer = Color(0xFF332614),
    onPrimaryContainer = Color(0xFFF2F1EE),
    secondary = Color(0xFFA6AAB4),
    onSecondary = Color(0xFF14120F),
    background = Color(0xFF121316),
    onBackground = Color(0xFFF2F1EE),
    surface = Color(0xFF1B1D22),
    onSurface = Color(0xFFF2F1EE),
    surfaceVariant = Color(0xFF252830),
    onSurfaceVariant = Color(0xFFA6AAB4),
    outline = Color(0xFF626875),
    outlineVariant = Color(0xFF3A3F4A),
    error = Color(0xFFF87171),
    onError = Color(0xFF14120F),
)

private val LightPalette = lightColorScheme(
    primary = Color(0xFF9E5908),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF7E5CE),
    onPrimaryContainer = Color(0xFF18191C),
    secondary = Color(0xFF525660),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFF6F5F1),
    onBackground = Color(0xFF18191C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF18191C),
    surfaceVariant = Color(0xFFECEAE4),
    onSurfaceVariant = Color(0xFF525660),
    outline = Color(0xFF878B94),
    outlineVariant = Color(0xFFD5D3CC),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF),
)

private val DarkSemantic = SemanticColors(
    success = Color(0xFF4ADE80),
    error = Color(0xFFF87171),
    subtleSurface = Color(0xFF252830),
    strongBorder = Color(0xFF626875),
)

private val LightSemantic = SemanticColors(
    success = Color(0xFF15803D),
    error = Color(0xFFB91C1C),
    subtleSurface = Color(0xFFECEAE4),
    strongBorder = Color(0xFF878B94),
)

private val AppTypography = Typography(
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun MlbbSkinSwapTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkPalette else LightPalette
    val semantic = if (darkTheme) DarkSemantic else LightSemantic

    CompositionLocalProvider(LocalSemanticColors provides semantic) {
        MaterialTheme(
            colorScheme = colors,
            typography = AppTypography,
            content = content,
        )
    }
}
