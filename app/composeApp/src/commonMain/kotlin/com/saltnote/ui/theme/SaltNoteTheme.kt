package com.saltnote.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Salt Halo semantic accents
val SaltHaloAmber = Color(0xFFF5C242)   // 琥珀黄 · 概念扩充
val SaltHaloGlacier = Color(0xFF4EA8DE) // 冰川蓝 · 提炼闪卡
val SaltHaloMineral = Color(0xFF8D99AE) // 矿石灰 · OCR 笔迹清洗

val SaltPrivacyAmber = Color(0xFFB45309)

@Immutable
data class SaltExtendedColors(
    val isDark: Boolean,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val haloAmber: Color,
    val haloAmberSoft: Color,
    val haloGlacier: Color,
    val haloGlacierSoft: Color,
    val haloMineral: Color,
    val haloMineralSoft: Color,
    val haloEmerald: Color,
    val haloEmeraldSoft: Color,
    val floatingChromeBg: Color,
    val floatingChromeBorder: Color,
    val hairlineDivider: Color,
    val paperSalt: Color,
    val paperIvory: Color,
    val paperKraft: Color,
    val ratingAgainBg: Color,
    val ratingAgainFg: Color,
    val ratingHardBg: Color,
    val ratingHardFg: Color,
    val ratingGoodBg: Color,
    val ratingGoodFg: Color,
    val ratingEasyBg: Color,
    val ratingEasyFg: Color,
)

private val SaltLightExtendedColors = SaltExtendedColors(
    isDark = false,
    success = Color(0xFF237A4B),
    successContainer = Color(0xFFDDF3E6),
    onSuccessContainer = Color(0xFF0E3D23),
    warning = Color(0xFFC26D10),
    warningContainer = Color(0xFFFEF0DC),
    onWarningContainer = Color(0xFF5A3104),
    haloAmber = SaltHaloAmber,
    haloAmberSoft = Color(0x28F5C242),
    haloGlacier = SaltHaloGlacier,
    haloGlacierSoft = Color(0x264EA8DE),
    haloMineral = SaltHaloMineral,
    haloMineralSoft = Color(0x288D99AE),
    haloEmerald = Color(0xFF2A9D8F),
    haloEmeraldSoft = Color(0x262A9D8F),
    floatingChromeBg = Color(0xFFFFFFFF),
    floatingChromeBorder = Color(0xFFD5D7D9),
    hairlineDivider = Color(0xFFE3E4E6),
    paperSalt = Color(0xFFFFFFFF),
    paperIvory = Color(0xFFFCF8EE),
    paperKraft = Color(0xFFF3EBDD),
    ratingAgainBg = Color(0xFFFDE8E6),
    ratingAgainFg = Color(0xFFA61D1D),
    ratingHardBg = Color(0xFFFEF1DB),
    ratingHardFg = Color(0xFF9A5006),
    ratingGoodBg = Color(0xFF176177),
    ratingGoodFg = Color(0xFFFFFFFF),
    ratingEasyBg = Color(0xFFE1F2FA),
    ratingEasyFg = Color(0xFF11547A),
)

private val SaltDarkExtendedColors = SaltExtendedColors(
    isDark = true,
    success = Color(0xFF66C992),
    successContainer = Color(0xFF193C2A),
    onSuccessContainer = Color(0xFFB7F0CE),
    warning = Color(0xFFF0AA5B),
    warningContainer = Color(0xFF422C13),
    onWarningContainer = Color(0xFFFFDFBA),
    haloAmber = SaltHaloAmber,
    haloAmberSoft = Color(0x33F5C242),
    haloGlacier = SaltHaloGlacier,
    haloGlacierSoft = Color(0x334EA8DE),
    haloMineral = SaltHaloMineral,
    haloMineralSoft = Color(0x338D99AE),
    haloEmerald = Color(0xFF4ECDC4),
    haloEmeraldSoft = Color(0x334ECDC4),
    floatingChromeBg = Color(0xFF1B2024),
    floatingChromeBorder = Color(0xFF313940),
    hairlineDivider = Color(0xFF282F35),
    paperSalt = Color(0xFF13171A),
    paperIvory = Color(0xFF1B1914),
    paperKraft = Color(0xFF211C16),
    ratingAgainBg = Color(0xFF4E2020),
    ratingAgainFg = Color(0xFFFFB4AB),
    ratingHardBg = Color(0xFF463218),
    ratingHardFg = Color(0xFFF7C986),
    ratingGoodBg = Color(0xFF83CCE2),
    ratingGoodFg = Color(0xFF003544),
    ratingEasyBg = Color(0xFF1C3A4D),
    ratingEasyFg = Color(0xFFBAE2F7),
)

val LocalSaltColors = staticCompositionLocalOf { SaltLightExtendedColors }

object SaltTheme {
    val colors: SaltExtendedColors
        @Composable
        get() = LocalSaltColors.current
}

// Direction A: Salt Paper & Editorial Light Palette
private val SaltLightColorScheme = lightColorScheme(
    primary = Color(0xFF176177),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD0ECF5),
    onPrimaryContainer = Color(0xFF062530),
    secondary = Color(0xFF4B5E66),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDCE9EE),
    onSecondaryContainer = Color(0xFF102229),
    tertiary = Color(0xFF6A5778),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF1E0FA),
    onTertiaryContainer = Color(0xFF261733),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFFAF9F5),
    onBackground = Color(0xFF181C1E),
    surface = Color(0xFFFAF9F5),
    onSurface = Color(0xFF181C1E),
    surfaceVariant = Color(0xFFE3E6E8),
    onSurfaceVariant = Color(0xFF535A5F),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F3EE),
    surfaceContainer = Color(0xFFEFEEE9),
    surfaceContainerHigh = Color(0xFFE9E8E2),
    surfaceContainerHighest = Color(0xFFE2E1DA),
    outline = Color(0xFF7B8287),
    outlineVariant = Color(0xFFD5D7D9),
)

// Direction A: Mineral Slate Dark Palette
private val SaltDarkColorScheme = darkColorScheme(
    primary = Color(0xFF83CCE2),
    onPrimary = Color(0xFF003544),
    primaryContainer = Color(0xFF0E4A5C),
    onPrimaryContainer = Color(0xFFCAEBF6),
    secondary = Color(0xFFB3C8D1),
    onSecondary = Color(0xFF1D3139),
    secondaryContainer = Color(0xFF2B3E46),
    onSecondaryContainer = Color(0xFFD6E8EF),
    tertiary = Color(0xFFD5BDE3),
    onTertiary = Color(0xFF392846),
    tertiaryContainer = Color(0xFF4D3B5B),
    onTertiaryContainer = Color(0xFFF1E0FA),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF101315),
    onBackground = Color(0xFFE3E6E8),
    surface = Color(0xFF101315),
    onSurface = Color(0xFFE3E6E8),
    surfaceVariant = Color(0xFF313940),
    onSurfaceVariant = Color(0xFFA9B1B8),
    surfaceContainerLowest = Color(0xFF13171A),
    surfaceContainerLow = Color(0xFF161A1D),
    surfaceContainer = Color(0xFF1B2024),
    surfaceContainerHigh = Color(0xFF23292E),
    surfaceContainerHighest = Color(0xFF313940),
    outline = Color(0xFF858E94),
    outlineVariant = Color(0xFF2F373D),
)

private val SaltTypography = Typography(
    displaySmall = TextStyle(
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.5).sp,
        fontWeight = FontWeight.SemiBold,
    ),
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.3).sp,
        fontWeight = FontWeight.SemiBold,
    ),
    headlineSmall = TextStyle(
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp,
        fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
    titleSmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 21.sp, fontWeight = FontWeight.Normal),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
)

private val SaltShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

@Composable
fun SaltNoteTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val extendedColors = if (darkTheme) SaltDarkExtendedColors else SaltLightExtendedColors
    CompositionLocalProvider(LocalSaltColors provides extendedColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) SaltDarkColorScheme else SaltLightColorScheme,
            typography = SaltTypography,
            shapes = SaltShapes,
            content = content,
        )
    }
}
