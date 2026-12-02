package app.mangaweave.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

val Ink = Color(0xFF0E0D13)
val InkSurface = Color(0xFF16151D)
val Iris = Color(0xFF9C8CFF)
val Coral = Color(0xFFFF9A7B)

private val DarkColors = darkColorScheme(
    primary = Iris,
    onPrimary = Color(0xFF1C1442),
    primaryContainer = Color(0xFF312A5C),
    onPrimaryContainer = Color(0xFFE6E0FF),
    secondary = Coral,
    onSecondary = Color(0xFF3B1509),
    secondaryContainer = Color(0xFF4B2318),
    onSecondaryContainer = Color(0xFFFFDBD0),
    tertiary = Color(0xFF7CE0C3),
    onTertiary = Color(0xFF00382B),
    background = Ink,
    onBackground = Color(0xFFEAE8F1),
    surface = InkSurface,
    onSurface = Color(0xFFEAE8F1),
    surfaceVariant = Color(0xFF23212A),
    onSurfaceVariant = Color(0xFFB6B1C2),
    surfaceContainer = Color(0xFF1B1A22),
    surfaceContainerHigh = Color(0xFF232129),
    outline = Color(0xFF3B3846),
    outlineVariant = Color(0xFF2A2733),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3A0A0A),
    errorContainer = Color(0xFF4A1515),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF5B4BE0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E1FF),
    onPrimaryContainer = Color(0xFF1C1442),
    secondary = Color(0xFFE0562D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDBD0),
    onSecondaryContainer = Color(0xFF3B1509),
    tertiary = Color(0xFF0E8A6C),
    onTertiary = Color.White,
    background = Color(0xFFF7F6FB),
    onBackground = Color(0xFF1B1922),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1922),
    surfaceVariant = Color(0xFFEFECF6),
    onSurfaceVariant = Color(0xFF5A5666),
    surfaceContainer = Color(0xFFF2F0F8),
    surfaceContainerHigh = Color(0xFFEAE7F2),
    outline = Color(0xFFD5D0E0),
    outlineVariant = Color(0xFFE8E4F0),
    error = Color(0xFFC62828),
)

private val AppTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.5).sp,
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.Medium, fontSize = 14.sp, letterSpacing = 0.1.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.4.sp),
)

@Composable
fun MangaWeaveTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    MaterialTheme(
        colorScheme = colors,
        typography = AppTypography,
        content = content,
    )
}
