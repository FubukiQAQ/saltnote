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
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.saltnote.ui.platform.platformSaltFontFamilies

// Salt Halo semantic accents
val SaltHaloAmber = Color(0xFFE89B1C)   // 琥珀黄 · 概念扩充
val SaltHaloGlacier = Color(0xFF2573E8) // 冰川蓝 · 提炼闪卡
val SaltHaloMineral = Color(0xFF607085) // 矿石灰 · OCR 笔迹清洗
val SaltHaloEmerald = Color(0xFF129A68)

val SaltPrivacyAmber = Color(0xFFB45309)

@Immutable
data class SaltEnergyPair(
    val core: Color,
    val luminous: Color,
    val intersection: Color,
    val soft: Color,
    val onSoft: Color,
    val border: Color,
)

private val CobaltLight = SaltEnergyPair(
    core = Color(0xFF1F63D8),
    luminous = Color(0xFF84DEFF),
    intersection = Color(0xFF9B9BF6),
    soft = Color(0xFFE8EEFF),
    onSoft = Color(0xFF243F89),
    border = Color(0xFFC8D5FA),
)

private val CobaltDark = SaltEnergyPair(
    core = Color(0xFF73ADFF),
    luminous = Color(0xFFA8EBFF),
    intersection = Color(0xFFB7ACFF),
    soft = Color(0xFF222E50),
    onSoft = Color(0xFFD6DFFF),
    border = Color(0xFF384B77),
)

private val AmberLight = SaltEnergyPair(
    core = Color(0xFFA35A0B),
    luminous = Color(0xFFFFD2B9),
    intersection = Color(0xFFF9A88C),
    soft = Color(0xFFFFEEE1),
    onSoft = Color(0xFF83400D),
    border = Color(0xFFF1D4BF),
)

private val AmberDark = SaltEnergyPair(
    core = Color(0xFFFFC366),
    luminous = Color(0xFFFFDDCC),
    intersection = Color(0xFFFFAC9F),
    soft = Color(0xFF3C2A22),
    onSoft = Color(0xFFFFD3AC),
    border = Color(0xFF614334),
)

private val EmeraldLight = SaltEnergyPair(
    core = Color(0xFF097450),
    luminous = Color(0xFF85EFFF),
    intersection = Color(0xFF52D9BA),
    soft = Color(0xFFE1F6ED),
    onSoft = Color(0xFF0B563D),
    border = Color(0xFFB6E7D5),
)

private val EmeraldDark = SaltEnergyPair(
    core = Color(0xFF2FD195),
    luminous = Color(0xFFA0F3FF),
    intersection = Color(0xFF64F0D1),
    soft = Color(0xFF173831),
    onSoft = Color(0xFFA2F2D4),
    border = Color(0xFF2F5F51),
)

private val CoralLight = SaltEnergyPair(
    core = Color(0xFFBE3653),
    luminous = Color(0xFFFFB9CB),
    intersection = Color(0xFFF27D9F),
    soft = Color(0xFFFFE8EE),
    onSoft = Color(0xFF8E2042),
    border = Color(0xFFF5C7D4),
)

private val CoralDark = SaltEnergyPair(
    core = Color(0xFFFF8C9B),
    luminous = Color(0xFFFFC5D6),
    intersection = Color(0xFFFF91BD),
    soft = Color(0xFF452632),
    onSoft = Color(0xFFFFC0D0),
    border = Color(0xFF6A3C50),
)

private val MineralLight = SaltEnergyPair(
    core = SaltHaloMineral,
    luminous = Color(0xFFD1D9FF),
    intersection = Color(0xFFB8C4ED),
    soft = Color(0xFFECF0F8),
    onSoft = Color(0xFF41526F),
    border = Color(0xFFD7DFEE),
)

private val MineralDark = SaltEnergyPair(
    core = Color(0xFFA6B5CF),
    luminous = Color(0xFFDFE4FF),
    intersection = Color(0xFFC1CBF8),
    soft = Color(0xFF293140),
    onSoft = Color(0xFFD6DFF4),
    border = Color(0xFF414E64),
)

private val LightSpectrum = listOf(
    Color(0xFF4E8CFF), Color(0xFFA49BFA), Color(0xFFF892B2), Color(0xFFFFCC79), Color(0xFF68E4CC),
)

private val DarkSpectrum = listOf(
    Color(0xFF76AEFF), Color(0xFFB9ACFF), Color(0xFFFFABC7), Color(0xFFFFDA96), Color(0xFF8EF4DC),
)

private val LightSection = Color.White
private val LightSubtle = Color(0xFFF3F2EE)
private val LightHairline = Color(0xFFE8E8E4)
private val DarkSection = Color(0xFF17191D)
private val DarkSubtle = Color(0xFF1B1E23)
private val DarkHairline = Color(0xFF252A32)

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
    val energyCobalt: SaltEnergyPair = if (isDark) CobaltDark else CobaltLight,
    val energyAmber: SaltEnergyPair = if (isDark) AmberDark else AmberLight,
    val energyEmerald: SaltEnergyPair = if (isDark) EmeraldDark else EmeraldLight,
    val energyCoral: SaltEnergyPair = if (isDark) CoralDark else CoralLight,
    val energyMineral: SaltEnergyPair = if (isDark) MineralDark else MineralLight,
    val spectrum: List<Color> = if (isDark) DarkSpectrum else LightSpectrum,
    val surfaceSection: Color = if (isDark) DarkSection else LightSection,
    val surfaceSubtle: Color = if (isDark) DarkSubtle else LightSubtle,
    val cardBorderSubtle: Color = if (isDark) Color(0xFF23272E) else Color(0xFFEDECE7),
)

fun SaltExtendedColors.energyForHaloPreset(presetId: String): SaltEnergyPair = when (presetId) {
    "builtin.amber_expand" -> energyAmber
    "builtin.glacier_card" -> energyCobalt
    "builtin.mineral_ocr" -> energyMineral
    "builtin.emerald_tutor" -> energyEmerald
    else -> energyCobalt
}

private val SaltLightExtendedColors = SaltExtendedColors(
    isDark = false,
    success = EmeraldLight.core,
    successContainer = EmeraldLight.soft,
    onSuccessContainer = EmeraldLight.onSoft,
    warning = AmberLight.core,
    warningContainer = AmberLight.soft,
    onWarningContainer = AmberLight.onSoft,
    haloAmber = SaltHaloAmber,
    haloAmberSoft = AmberLight.soft,
    haloGlacier = SaltHaloGlacier,
    haloGlacierSoft = CobaltLight.soft,
    haloMineral = SaltHaloMineral,
    haloMineralSoft = MineralLight.soft,
    haloEmerald = SaltHaloEmerald,
    haloEmeraldSoft = EmeraldLight.soft,
    floatingChromeBg = LightSection,
    floatingChromeBorder = Color(0xFFE1DFDA),
    hairlineDivider = LightHairline,
    paperSalt = Color(0xFFFFFFFF),
    paperIvory = Color(0xFFFCF8EE),
    paperKraft = Color(0xFFF3EBDD),
    ratingAgainBg = CoralLight.soft,
    ratingAgainFg = CoralLight.onSoft,
    ratingHardBg = AmberLight.soft,
    ratingHardFg = AmberLight.onSoft,
    ratingGoodBg = EmeraldLight.core,
    ratingGoodFg = Color.White,
    ratingEasyBg = CobaltLight.soft,
    ratingEasyFg = CobaltLight.onSoft,
)

private val SaltDarkExtendedColors = SaltExtendedColors(
    isDark = true,
    success = EmeraldDark.core,
    successContainer = EmeraldDark.soft,
    onSuccessContainer = EmeraldDark.onSoft,
    warning = AmberDark.core,
    warningContainer = AmberDark.soft,
    onWarningContainer = AmberDark.onSoft,
    haloAmber = AmberDark.core,
    haloAmberSoft = AmberDark.soft,
    haloGlacier = CobaltDark.core,
    haloGlacierSoft = CobaltDark.soft,
    haloMineral = MineralDark.core,
    haloMineralSoft = MineralDark.soft,
    haloEmerald = EmeraldDark.core,
    haloEmeraldSoft = EmeraldDark.soft,
    floatingChromeBg = DarkSubtle,
    floatingChromeBorder = Color(0xFF343A44),
    hairlineDivider = DarkHairline,
    paperSalt = Color(0xFF13171A),
    paperIvory = Color(0xFF1B1914),
    paperKraft = Color(0xFF211C16),
    ratingAgainBg = CoralDark.soft,
    ratingAgainFg = CoralDark.onSoft,
    ratingHardBg = AmberDark.soft,
    ratingHardFg = AmberDark.onSoft,
    ratingGoodBg = EmeraldDark.core,
    ratingGoodFg = Color(0xFF042A1C),
    ratingEasyBg = CobaltDark.soft,
    ratingEasyFg = CobaltDark.onSoft,
)

val LocalSaltColors = staticCompositionLocalOf { SaltLightExtendedColors }

@Immutable
data class SaltFontFamilies(
    val ui: FontFamily = FontFamily.SansSerif,
    val mono: FontFamily = FontFamily.Monospace,
)

val LocalSaltFontFamilies = staticCompositionLocalOf { SaltFontFamilies() }

object SaltTheme {
    val colors: SaltExtendedColors
        @Composable
        get() = LocalSaltColors.current

    val fonts: SaltFontFamilies
        @Composable
        get() = LocalSaltFontFamilies.current
}

// Salt Paper Studio
private val SaltLightColorScheme = lightColorScheme(
    primary = CobaltLight.core,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD9E7FF),
    onPrimaryContainer = Color(0xFF0A2966),
    secondary = MineralLight.core,
    onSecondary = Color.White,
    secondaryContainer = MineralLight.soft,
    onSecondaryContainer = MineralLight.onSoft,
    tertiary = Color(0xFF665795),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEEE7FC),
    onTertiaryContainer = Color(0xFF30244F),
    error = CoralLight.core,
    onError = Color.White,
    errorContainer = CoralLight.soft,
    onErrorContainer = CoralLight.onSoft,
    background = Color(0xFFFAF9F6),
    onBackground = Color(0xFF16181C),
    surface = Color(0xFFFAF9F6),
    onSurface = Color(0xFF16181C),
    surfaceVariant = Color(0xFFECEBE6),
    onSurfaceVariant = Color(0xFF555C66),
    surfaceContainerLowest = LightSection,
    surfaceContainerLow = LightSubtle,
    surfaceContainer = Color(0xFFECEBE6),
    surfaceContainerHigh = Color(0xFFE4E3DD),
    surfaceContainerHighest = Color(0xFFDAD9D2),
    outline = Color(0xFF777E89),
    outlineVariant = LightHairline,
    inverseSurface = Color(0xFF2A2F37),
    inverseOnSurface = Color(0xFFF2F4F7),
    inversePrimary = CobaltDark.core,
)

// Obsidian Mineral Stage
private val SaltDarkColorScheme = darkColorScheme(
    primary = CobaltDark.core,
    onPrimary = Color(0xFF0B254E),
    primaryContainer = Color(0xFF16366B),
    onPrimaryContainer = Color(0xFFDCEAFF),
    secondary = MineralDark.core,
    onSecondary = Color(0xFF1E283A),
    secondaryContainer = MineralDark.soft,
    onSecondaryContainer = MineralDark.onSoft,
    tertiary = Color(0xFFCCBDF5),
    onTertiary = Color(0xFF342951),
    tertiaryContainer = Color(0xFF453968),
    onTertiaryContainer = Color(0xFFEEE7FC),
    error = CoralDark.core,
    onError = Color(0xFF490C22),
    errorContainer = CoralDark.soft,
    onErrorContainer = CoralDark.onSoft,
    background = Color(0xFF111214),
    onBackground = Color(0xFFF2F4F7),
    surface = Color(0xFF111214),
    onSurface = Color(0xFFF2F4F7),
    surfaceVariant = Color(0xFF343A44),
    onSurfaceVariant = Color(0xFF9DA5B1),
    surfaceContainerLowest = DarkSection,
    surfaceContainerLow = DarkSubtle,
    surfaceContainer = Color(0xFF21252B),
    surfaceContainerHigh = Color(0xFF2A2F37),
    surfaceContainerHighest = Color(0xFF343A44),
    outline = Color(0xFF818B99),
    outlineVariant = DarkHairline,
    inverseSurface = Color(0xFFF2F4F7),
    inverseOnSurface = Color(0xFF2A2F37),
    inversePrimary = CobaltLight.core,
)

private fun buildSaltTypography(fonts: SaltFontFamilies): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = fonts.ui, fontSize = 54.sp, lineHeight = 60.sp,
        letterSpacing = (-1.4).sp, fontWeight = FontWeight.Bold,
    ),
    displayMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 42.sp, lineHeight = 48.sp,
        letterSpacing = (-1.0).sp, fontWeight = FontWeight.Bold,
    ),
    displaySmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 32.sp, lineHeight = 38.sp,
        letterSpacing = (-0.65).sp, fontWeight = FontWeight.SemiBold,
    ),
    headlineLarge = TextStyle(
        fontFamily = fonts.ui, fontSize = 28.sp, lineHeight = 35.sp,
        letterSpacing = (-0.5).sp, fontWeight = FontWeight.Bold,
    ),
    headlineMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 24.sp, lineHeight = 32.sp,
        letterSpacing = (-0.35).sp, fontWeight = FontWeight.Bold,
    ),
    headlineSmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 20.sp, lineHeight = 28.sp,
        letterSpacing = (-0.2).sp, fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = TextStyle(
        fontFamily = fonts.ui, fontSize = 18.sp, lineHeight = 26.sp,
        letterSpacing = (-0.15).sp, fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 15.5.sp, lineHeight = 22.sp,
        letterSpacing = (-0.1).sp, fontWeight = FontWeight.SemiBold,
    ),
    titleSmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 13.5.sp, lineHeight = 19.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
    ),
    bodyLarge = TextStyle(
        fontFamily = fonts.ui, fontSize = 15.sp, lineHeight = 24.sp,
        letterSpacing = 0.1.sp, fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 14.sp, lineHeight = 22.sp,
        letterSpacing = 0.1.sp, fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 12.5.sp, lineHeight = 18.sp,
        letterSpacing = 0.15.sp, fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontFamily = fonts.ui, fontSize = 13.5.sp, lineHeight = 19.sp,
        letterSpacing = 0.1.sp, fontWeight = FontWeight.SemiBold,
    ),
    labelMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 12.5.sp, lineHeight = 17.sp,
        letterSpacing = 0.15.sp, fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 11.5.sp, lineHeight = 16.sp,
        letterSpacing = 0.2.sp, fontWeight = FontWeight.Medium,
    ),
)

fun TextStyle.saltTabularNums(): TextStyle = copy(fontFeatureSettings = "tnum")

object SaltContours {
    val Badge = RoundedCornerShape(8.dp)
    val Chip = RoundedCornerShape(12.dp)
    val Card = RoundedCornerShape(16.dp)
    val Section = RoundedCornerShape(22.dp)
    val Dialog = RoundedCornerShape(28.dp)
    val Pill = RoundedCornerShape(50)
}

private val SaltShapes = Shapes(
    extraSmall = SaltContours.Badge,
    small = SaltContours.Chip,
    medium = SaltContours.Card,
    large = SaltContours.Section,
    extraLarge = SaltContours.Dialog,
)

@Composable
fun SaltNoteTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    val extendedColors = if (darkTheme) SaltDarkExtendedColors else SaltLightExtendedColors
    val fontFamilies = remember { platformSaltFontFamilies() }
    val typography = remember(fontFamilies) { buildSaltTypography(fontFamilies) }
    CompositionLocalProvider(
        LocalSaltColors provides extendedColors,
        LocalSaltFontFamilies provides fontFamilies,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) SaltDarkColorScheme else SaltLightColorScheme,
            typography = typography,
            shapes = SaltShapes,
            content = content,
        )
    }
}
