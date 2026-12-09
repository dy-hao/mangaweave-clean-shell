package app.mangaweave.ui.theme

import android.app.Activity
import androidx.annotation.StyleRes
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import app.mangaweave.R
import app.mangaweave.data.ThemePalette

val Ink = Color(0xFF0E0D13)
val InkSurface = Color(0xFF16151D)
val Iris = Color(0xFF9C8CFF)
val Coral = Color(0xFFFF9A7B)

/** 一套品牌色；中性色（背景/表面）保持固定，只替换主色与配套容器色。 */
private data class BrandSpec(
    val primary: Long,
    val onPrimary: Long,
    val primaryContainer: Long,
    val onPrimaryContainer: Long,
    val secondary: Long,
    val onSecondary: Long,
    val secondaryContainer: Long,
    val onSecondaryContainer: Long,
    val tertiary: Long,
    val onTertiary: Long,
    val tertiaryContainer: Long,
    val onTertiaryContainer: Long,
)

private val LightIris = BrandSpec(
    primary = 0xFF5B4BE0,
    onPrimary = 0xFFFFFFFF,
    primaryContainer = 0xFFE6E1FF,
    onPrimaryContainer = 0xFF1C1442,
    secondary = 0xFFE0562D,
    onSecondary = 0xFFFFFFFF,
    secondaryContainer = 0xFFFFDBD0,
    onSecondaryContainer = 0xFF3B1509,
    tertiary = 0xFF0E8A6C,
    onTertiary = 0xFFFFFFFF,
    // 保持默认配色升级前的 Material 基线 tertiaryContainer，避免老用户界面突变。
    tertiaryContainer = 0xFFFFD8E4,
    onTertiaryContainer = 0xFF31111D,
)

private val DarkIris = BrandSpec(
    primary = 0xFF9C8CFF,
    onPrimary = 0xFF1C1442,
    primaryContainer = 0xFF312A5C,
    onPrimaryContainer = 0xFFE6E0FF,
    secondary = 0xFFFF9A7B,
    onSecondary = 0xFF3B1509,
    secondaryContainer = 0xFF4B2318,
    onSecondaryContainer = 0xFFFFDBD0,
    tertiary = 0xFF7CE0C3,
    onTertiary = 0xFF00382B,
    // 同上：默认配色沿用 Material 基线深色 tertiaryContainer。
    tertiaryContainer = 0xFF4F378B,
    onTertiaryContainer = 0xFFEADDFF,
)

private val LightSunset = BrandSpec(
    primary = 0xFFE0562D,
    onPrimary = 0xFFFFFFFF,
    primaryContainer = 0xFFFFDBD0,
    onPrimaryContainer = 0xFF3B1509,
    secondary = 0xFF7C5CFF,
    onSecondary = 0xFFFFFFFF,
    secondaryContainer = 0xFFE9E2FF,
    onSecondaryContainer = 0xFF241263,
    tertiary = 0xFF0E8A6C,
    onTertiary = 0xFFFFFFFF,
    tertiaryContainer = 0xFFC9F5E7,
    onTertiaryContainer = 0xFF00382B,
)

private val DarkSunset = BrandSpec(
    primary = 0xFFFFB59B,
    onPrimary = 0xFF561F0E,
    primaryContainer = 0xFF7A2E18,
    onPrimaryContainer = 0xFFFFDBD0,
    secondary = 0xFFC9B4FF,
    onSecondary = 0xFF241263,
    secondaryContainer = 0xFF3E2B7A,
    onSecondaryContainer = 0xFFE9E2FF,
    tertiary = 0xFF7CE0C3,
    onTertiary = 0xFF00382B,
    tertiaryContainer = 0xFF0B5340,
    onTertiaryContainer = 0xFFC9F5E7,
)

private val LightTeal = BrandSpec(
    primary = 0xFF0E8A6C,
    onPrimary = 0xFFFFFFFF,
    primaryContainer = 0xFFC9F5E7,
    onPrimaryContainer = 0xFF00382B,
    secondary = 0xFF2563EB,
    onSecondary = 0xFFFFFFFF,
    secondaryContainer = 0xFFDBE6FF,
    onSecondaryContainer = 0xFF0B2B66,
    tertiary = 0xFFD97706,
    onTertiary = 0xFFFFFFFF,
    tertiaryContainer = 0xFFFFE6C2,
    onTertiaryContainer = 0xFF4A2A00,
)

private val DarkTeal = BrandSpec(
    primary = 0xFF6FE3C2,
    onPrimary = 0xFF00382B,
    primaryContainer = 0xFF0B5340,
    onPrimaryContainer = 0xFFC9F5E7,
    secondary = 0xFFA8C7FF,
    onSecondary = 0xFF0B2B66,
    secondaryContainer = 0xFF1E3A72,
    onSecondaryContainer = 0xFFDBE6FF,
    tertiary = 0xFFFFC466,
    onTertiary = 0xFF4A2A00,
    tertiaryContainer = 0xFF5C3A00,
    onTertiaryContainer = 0xFFFFE6C2,
)

private val LightRose = BrandSpec(
    primary = 0xFFD6336C,
    onPrimary = 0xFFFFFFFF,
    primaryContainer = 0xFFFFDDE6,
    onPrimaryContainer = 0xFF4A0A22,
    secondary = 0xFF7C5CFF,
    onSecondary = 0xFFFFFFFF,
    secondaryContainer = 0xFFE9E2FF,
    onSecondaryContainer = 0xFF241263,
    tertiary = 0xFF0E8A6C,
    onTertiary = 0xFFFFFFFF,
    tertiaryContainer = 0xFFC9F5E7,
    onTertiaryContainer = 0xFF00382B,
)

private val DarkRose = BrandSpec(
    primary = 0xFFFF9EB9,
    onPrimary = 0xFF5A1231,
    primaryContainer = 0xFF7A2443,
    onPrimaryContainer = 0xFFFFDDE6,
    secondary = 0xFFC9B4FF,
    onSecondary = 0xFF241263,
    secondaryContainer = 0xFF3E2B7A,
    onSecondaryContainer = 0xFFE9E2FF,
    tertiary = 0xFF7CE0C3,
    onTertiary = 0xFF00382B,
    tertiaryContainer = 0xFF0B5340,
    onTertiaryContainer = 0xFFC9F5E7,
)

private fun lightScheme(brand: BrandSpec, inversePrimary: Long): ColorScheme = lightColorScheme(
    primary = Color(brand.primary),
    onPrimary = Color(brand.onPrimary),
    primaryContainer = Color(brand.primaryContainer),
    onPrimaryContainer = Color(brand.onPrimaryContainer),
    inversePrimary = Color(inversePrimary),
    secondary = Color(brand.secondary),
    onSecondary = Color(brand.onSecondary),
    secondaryContainer = Color(brand.secondaryContainer),
    onSecondaryContainer = Color(brand.onSecondaryContainer),
    tertiary = Color(brand.tertiary),
    onTertiary = Color(brand.onTertiary),
    tertiaryContainer = Color(brand.tertiaryContainer),
    onTertiaryContainer = Color(brand.onTertiaryContainer),
    background = Color(0xFFF7F6FB),
    onBackground = Color(0xFF1B1922),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B1922),
    surfaceVariant = Color(0xFFEFECF6),
    onSurfaceVariant = Color(0xFF5A5666),
    surfaceContainer = Color(0xFFF2F0F8),
    surfaceContainerHigh = Color(0xFFEAE7F2),
    surfaceTint = Color(brand.primary),
    outline = Color(0xFFD5D0E0),
    outlineVariant = Color(0xFFE8E4F0),
    error = Color(0xFFC62828),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private fun darkScheme(brand: BrandSpec, inversePrimary: Long): ColorScheme = darkColorScheme(
    primary = Color(brand.primary),
    onPrimary = Color(brand.onPrimary),
    primaryContainer = Color(brand.primaryContainer),
    onPrimaryContainer = Color(brand.onPrimaryContainer),
    inversePrimary = Color(inversePrimary),
    secondary = Color(brand.secondary),
    onSecondary = Color(brand.onSecondary),
    secondaryContainer = Color(brand.secondaryContainer),
    onSecondaryContainer = Color(brand.onSecondaryContainer),
    tertiary = Color(brand.tertiary),
    onTertiary = Color(brand.onTertiary),
    tertiaryContainer = Color(brand.tertiaryContainer),
    onTertiaryContainer = Color(brand.onTertiaryContainer),
    background = Ink,
    onBackground = Color(0xFFEAE8F1),
    surface = InkSurface,
    onSurface = Color(0xFFEAE8F1),
    surfaceVariant = Color(0xFF23212A),
    onSurfaceVariant = Color(0xFFB6B1C2),
    surfaceContainer = Color(0xFF1B1A22),
    surfaceContainerHigh = Color(0xFF232129),
    surfaceTint = Color(brand.primary),
    outline = Color(0xFF3B3846),
    outlineVariant = Color(0xFF2A2733),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF3A0A0A),
    errorContainer = Color(0xFF4A1515),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** 当前配色对应的 Material 色板；深色模式使用同一品牌色的深色变体。 */
fun ThemePalette.colorScheme(darkTheme: Boolean): ColorScheme = when (this) {
    // 默认配色沿用升级前 Material 基线的 inversePrimary，保证老用户视觉不变。
    ThemePalette.IRIS -> if (darkTheme) {
        darkScheme(DarkIris, 0xFF6750A4)
    } else {
        lightScheme(LightIris, 0xFFD0BCFF)
    }
    ThemePalette.SUNSET -> if (darkTheme) darkScheme(DarkSunset, LightSunset.primary) else lightScheme(LightSunset, DarkSunset.primary)
    ThemePalette.TEAL -> if (darkTheme) darkScheme(DarkTeal, LightTeal.primary) else lightScheme(LightTeal, DarkTeal.primary)
    ThemePalette.ROSE -> if (darkTheme) darkScheme(DarkRose, LightRose.primary) else lightScheme(LightRose, DarkRose.primary)
}

/**
 * 启动页配色覆盖层：只设置启动动画中圆底/圆环/猫标点缀三个颜色。
 * 在 setTheme 之后、installSplashScreen 之前调用，Android 12 以下的原生启动页会按当前配色播放。
 */
@StyleRes
fun ThemePalette.splashOverlayStyle(darkTheme: Boolean): Int = when (this) {
    ThemePalette.IRIS ->
        if (darkTheme) R.style.ThemeOverlay_MangaWeave_Splash_Iris_Dark
        else R.style.ThemeOverlay_MangaWeave_Splash_Iris_Light
    ThemePalette.SUNSET ->
        if (darkTheme) R.style.ThemeOverlay_MangaWeave_Splash_Sunset_Dark
        else R.style.ThemeOverlay_MangaWeave_Splash_Sunset_Light
    ThemePalette.TEAL ->
        if (darkTheme) R.style.ThemeOverlay_MangaWeave_Splash_Teal_Dark
        else R.style.ThemeOverlay_MangaWeave_Splash_Teal_Light
    ThemePalette.ROSE ->
        if (darkTheme) R.style.ThemeOverlay_MangaWeave_Splash_Rose_Dark
        else R.style.ThemeOverlay_MangaWeave_Splash_Rose_Light
}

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
    palette: ThemePalette = ThemePalette.IRIS,
    content: @Composable () -> Unit,
) {
    val colors = palette.colorScheme(darkTheme)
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
