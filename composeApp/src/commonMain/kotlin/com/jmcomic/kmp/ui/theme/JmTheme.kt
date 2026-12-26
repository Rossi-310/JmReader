package com.jmcomic.kmp.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val JmAccentOrange = Color(0xFFFF7A2F)
private val JmAccentRose = Color(0xFFE94B6E)

private val DarkColors = darkColorScheme(
    primary = JmAccentOrange,
    onPrimary = Color(0xFF1F0C00),
    primaryContainer = Color(0xFF532400),
    onPrimaryContainer = Color(0xFFFFDCC7),
    secondary = JmAccentRose,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF4F1828),
    onSecondaryContainer = Color(0xFFFFD9E1),
    background = Color(0xFF111318),
    onBackground = Color(0xFFE5E7EB),
    surface = Color(0xFF171A21),
    onSurface = Color(0xFFE5E7EB),
    surfaceVariant = Color(0xFF232833),
    onSurfaceVariant = Color(0xFFA7B0C0),
    outline = Color(0xFF394150),
    error = Color(0xFFFF6B6B),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFFD95B16),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE4D3),
    onPrimaryContainer = Color(0xFF4A1B00),
    secondary = Color(0xFFC8375A),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFD9E2),
    onSecondaryContainer = Color(0xFF4A0A1E),
    background = Color(0xFFF6F7FA),
    onBackground = Color(0xFF181C24),
    surface = Color.White,
    onSurface = Color(0xFF181C24),
    surfaceVariant = Color(0xFFE9EDF3),
    onSurfaceVariant = Color(0xFF515B6C),
    outline = Color(0xFFCBD2DF),
)

private val JmTypography = Typography(
    headlineSmall = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, lineHeight = 28.sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, lineHeight = 24.sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp),
    titleSmall = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium, lineHeight = 18.sp),
    bodyMedium = TextStyle(fontSize = 13.5.sp, lineHeight = 19.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelMedium = TextStyle(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 10.5.sp, fontWeight = FontWeight.Medium),
)

@Composable
fun JmComicTheme(
    darkTheme: Boolean,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = JmTypography,
        content = content,
    )
}
