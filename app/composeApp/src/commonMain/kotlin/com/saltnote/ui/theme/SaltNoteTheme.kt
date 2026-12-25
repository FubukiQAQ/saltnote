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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.saltnote.ui.platform.platformSaltFontFamilies

// Salt Halo semantic accents
val SaltHaloAmber = Color(0xFFE89B1C)   // 琥珀黄 · 概念扩充
val SaltHaloGlacier = Color(0xFF1C55BD) // 冰川蓝 · 提炼闪卡
val SaltHaloMineral = Color(0xFF566373) // 矿石灰 · OCR 笔迹清洗
val SaltHaloEmerald = Color(0xFF176357)

val SaltPrivacyAmber = Color(0xFF946019)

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
    core = Color(0xFF1C55BD),
    luminous = Color(0xFF84DEFF),
    intersection = Color(0xFF7B9AF2),
    soft = Color(0xFFE2EAF8),
    onSoft = Color(0xFF184EA9),
    border = Color(0xFFCDDDF5),
)

private val CobaltDark = SaltEnergyPair(
    core = Color(0xFF91B5FD),
    luminous = Color(0xFFA8EBFF),
    intersection = Color(0xFFB7ACFF),
    soft = Color(0xFF25344F),
    onSoft = Color(0xFFA2C5FF),
    border = Color(0xFF395680),
)

private val AmberLight = SaltEnergyPair(
    core = Color(0xFF946019),
    luminous = Color(0xFFFFD2B9),
    intersection = Color(0xFFE7B668),
    soft = Color(0xFFFCF2DC),
    onSoft = Color(0xFF78531D),
    border = Color(0xFFECDCBA),
)

private val AmberDark = SaltEnergyPair(
    core = Color(0xFFEFC57E),
    luminous = Color(0xFFFFDDCC),
    intersection = Color(0xFFF5B78A),
    soft = Color(0xFF372F22),
    onSoft = Color(0xFFF0C985),
    border = Color(0xFF655030),
)

private val EmeraldLight = SaltEnergyPair(
    core = Color(0xFF176357),
    luminous = Color(0xFF85EFFF),
    intersection = Color(0xFF52B8A6),
    soft = Color(0xFFE5F3EC),
    onSoft = Color(0xFF1A6D57),
    border = Color(0xFFC2DFD0),
)

private val EmeraldDark = SaltEnergyPair(
    core = Color(0xFF83CDB6),
    luminous = Color(0xFFA0F3FF),
    intersection = Color(0xFF67BAA9),
    soft = Color(0xFF1C352F),
    onSoft = Color(0xFF89D5BB),
    border = Color(0xFF305F50),
)

private val CoralLight = SaltEnergyPair(
    core = Color(0xFFAA4340),
    luminous = Color(0xFFFFB9CB),
    intersection = Color(0xFFDF7E7C),
    soft = Color(0xFFFCEDEA),
    onSoft = Color(0xFFAA4340),
    border = Color(0xFFEFCFCA),
)

private val CoralDark = SaltEnergyPair(
    core = Color(0xFFF5A7A0),
    luminous = Color(0xFFFFC5D6),
    intersection = Color(0xFFF29699),
    soft = Color(0xFF392729),
    onSoft = Color(0xFFF5A7A0),
    border = Color(0xFF673D3D),
)

private val MineralLight = SaltEnergyPair(
    core = Color(0xFF566373),
    luminous = Color(0xFFD1D9FF),
    intersection = Color(0xFFA5B5CE),
    soft = Color(0xFFECEFF4),
    onSoft = Color(0xFF3A495C),
    border = Color(0xFFD8D8D1),
)

private val MineralDark = SaltEnergyPair(
    core = Color(0xFFAAB3C1),
    luminous = Color(0xFFDFE4FF),
    intersection = Color(0xFFB0C2DB),
    soft = Color(0xFF23272F),
    onSoft = Color(0xFFD7DBE1),
    border = Color(0xFF393E48),
)

private val LightSpectrum = listOf(
    Color(0xFF1C55BD), Color(0xFF7B85E8), Color(0xFFAA4340), Color(0xFFD6A649), Color(0xFF2E766C),
)

private val DarkSpectrum = listOf(
    Color(0xFF91B5FD), Color(0xFFB9ACFF), Color(0xFFF5A7A0), Color(0xFFEFC57E), Color(0xFF83CDB6),
)

// Section 04 Semantic Surfaces & Ink — Paper Day & Charcoal Night
private val LightPaper = Color(0xFFFFFDF8)
private val LightNav = Color(0xFFF5F4EE)
private val LightPanel = Color(0xFFFCFBF6)
private val LightDock = Color(0xFFF9F8F2)
private val LightSubtle = Color(0xFFF3F2EB)
private val LightReviewBase = Color(0xFFF8F7F1)
private val LightCard = Color(0xFFFFFDF8)
private val LightOverlay = Color(0xFFFFFDF8)
private val LightDivider = Color(0xFFE5E3DA)
private val LightBorder = Color(0xFFD8D8D1)
private val LightControlLine = Color(0xFF80858D)
private val LightTitle = Color(0xFF182637)
private val LightBody = Color(0xFF273747)
private val LightSecondary = Color(0xFF566373)
private val LightTertiary = Color(0xFF636E79)
private val LightPrimary = Color(0xFF1C55BD)
private val LightOnPrimary = Color(0xFFFFFFFF)
private val LightPrimaryHover = Color(0xFF114299)
private val LightLink = Color(0xFF1C55BD)
private val LightSelected = Color(0xFFE2EAF8)
private val LightOnSelected = Color(0xFF184EA9)
private val LightSuccess = Color(0xFF176357)
private val LightError = Color(0xFFAA4340)
private val LightOnError = Color(0xFFFFFFFF)
private val LightNote = Color(0xFFFBF3DC)
private val LightOnNote = Color(0xFF78531D)
private val LightFormula = Color(0xFF162B44)
private val LightAxis = Color(0xFF2C425E)
private val LightCurve = Color(0xFF2056B8)
private val LightCaution = Color(0xFF946019)
private val LightProgressDone = Color(0xFF2E766C)
private val LightTrack = Color(0xFFE1E3DE)
private val LightHighlight = Color(0xA3FAE6A5) // 64% #FAE6A5

private val DarkPaper = Color(0xFF191C22)
private val DarkNav = Color(0xFF14171C)
private val DarkPanel = Color(0xFF171A20)
private val DarkDock = Color(0xFF1D2027)
private val DarkSubtle = Color(0xFF23272F)
private val DarkReviewBase = Color(0xFF15181E)
private val DarkCard = Color(0xFF20242C)
private val DarkOverlay = Color(0xFF222730)
private val DarkDivider = Color(0xFF32363E)
private val DarkBorder = Color(0xFF393E48)
private val DarkControlLine = Color(0xFF78869A)
private val DarkTitle = Color(0xFFF1EFE8)
private val DarkBody = Color(0xFFD7DBE1)
private val DarkSecondary = Color(0xFFAAB3C1)
private val DarkTertiary = Color(0xFF96A0B1)
private val DarkPrimary = Color(0xFF91B5FD)
private val DarkOnPrimary = Color(0xFF101F38)
private val DarkPrimaryHover = Color(0xFFACC9FF)
private val DarkLink = Color(0xFF92B6FF)
private val DarkSelected = Color(0xFF25344F)
private val DarkOnSelected = Color(0xFF92B6FF)
private val DarkSuccess = Color(0xFF83CDB6)
private val DarkError = Color(0xFFF5A7A0)
private val DarkOnError = Color(0xFF191C22)
private val DarkNote = Color(0xFF342D23)
private val DarkOnNote = Color(0xFFF0C985)
private val DarkFormula = Color(0xFFE3EAFA)
private val DarkAxis = Color(0xFFB0C2DB)
private val DarkCurve = Color(0xFF86B0FF)
private val DarkCaution = Color(0xFFEFC57E)
private val DarkProgressDone = Color(0xFF67BAA9)
private val DarkTrack = Color(0xFF393F49)
private val DarkHighlight = Color(0x91A57A30) // 57% #A57A30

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
    val ratingAgainBorder: Color = if (isDark) Color(0xFF673D3D) else Color(0xFFEFCFCA),
    val ratingHardBorder: Color = if (isDark) Color(0xFF655030) else Color(0xFFECDCBA),
    val ratingGoodBorder: Color = if (isDark) Color(0xFF395680) else Color(0xFFCDDDF5),
    val ratingEasyBorder: Color = if (isDark) Color(0xFF305F50) else Color(0xFFC2DFD0),
    val energyCobalt: SaltEnergyPair = if (isDark) CobaltDark else CobaltLight,
    val energyAmber: SaltEnergyPair = if (isDark) AmberDark else AmberLight,
    val energyEmerald: SaltEnergyPair = if (isDark) EmeraldDark else EmeraldLight,
    val energyCoral: SaltEnergyPair = if (isDark) CoralDark else CoralLight,
    val energyMineral: SaltEnergyPair = if (isDark) MineralDark else MineralLight,
    val spectrum: List<Color> = if (isDark) DarkSpectrum else LightSpectrum,
    val surfaceSection: Color = if (isDark) DarkCard else LightCard,
    val surfaceSubtle: Color = if (isDark) DarkSubtle else LightSubtle,
    val cardBorderSubtle: Color = if (isDark) DarkBorder else LightBorder,
    // Section 04 explicit semantic roles
    val paper: Color = if (isDark) DarkPaper else LightPaper,
    val nav: Color = if (isDark) DarkNav else LightNav,
    val panel: Color = if (isDark) DarkPanel else LightPanel,
    val dock: Color = if (isDark) DarkDock else LightDock,
    val subtle: Color = if (isDark) DarkSubtle else LightSubtle,
    val reviewBase: Color = if (isDark) DarkReviewBase else LightReviewBase,
    val card: Color = if (isDark) DarkCard else LightCard,
    val overlay: Color = if (isDark) DarkOverlay else LightOverlay,
    val divider: Color = if (isDark) DarkDivider else LightDivider,
    val border: Color = if (isDark) DarkBorder else LightBorder,
    val controlLine: Color = if (isDark) DarkControlLine else LightControlLine,
    val title: Color = if (isDark) DarkTitle else LightTitle,
    val body: Color = if (isDark) DarkBody else LightBody,
    val secondary: Color = if (isDark) DarkSecondary else LightSecondary,
    val tertiary: Color = if (isDark) DarkTertiary else LightTertiary,
    val primary: Color = if (isDark) DarkPrimary else LightPrimary,
    val onPrimary: Color = if (isDark) DarkOnPrimary else LightOnPrimary,
    val primaryHover: Color = if (isDark) DarkPrimaryHover else LightPrimaryHover,
    val link: Color = if (isDark) DarkLink else LightLink,
    val selected: Color = if (isDark) DarkSelected else LightSelected,
    val onSelected: Color = if (isDark) DarkOnSelected else LightOnSelected,
    val error: Color = if (isDark) DarkError else LightError,
    val onError: Color = if (isDark) DarkOnError else LightOnError,
    val note: Color = if (isDark) DarkNote else LightNote,
    val onNote: Color = if (isDark) DarkOnNote else LightOnNote,
    val formula: Color = if (isDark) DarkFormula else LightFormula,
    val axis: Color = if (isDark) DarkAxis else LightAxis,
    val curve: Color = if (isDark) DarkCurve else LightCurve,
    val caution: Color = if (isDark) DarkCaution else LightCaution,
    val progressDone: Color = if (isDark) DarkProgressDone else LightProgressDone,
    val track: Color = if (isDark) DarkTrack else LightTrack,
    val highlight: Color = if (isDark) DarkHighlight else LightHighlight,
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
    success = LightSuccess,
    successContainer = EmeraldLight.soft,
    onSuccessContainer = EmeraldLight.onSoft,
    warning = LightCaution,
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
    floatingChromeBg = LightOverlay,
    floatingChromeBorder = LightBorder,
    hairlineDivider = LightDivider,
    paperSalt = LightPaper,
    paperIvory = Color(0xFFFCF8EE),
    paperKraft = Color(0xFFF3EBDD),
    ratingAgainBg = Color(0xFFFCEDEA),
    ratingAgainFg = Color(0xFFAA4340),
    ratingHardBg = Color(0xFFFCF2DC),
    ratingHardFg = Color(0xFF946019),
    ratingGoodBg = Color(0xFFE9F0FB),
    ratingGoodFg = Color(0xFF1F58A9),
    ratingEasyBg = Color(0xFFE5F3EC),
    ratingEasyFg = Color(0xFF1A6D57),
)

private val SaltDarkExtendedColors = SaltExtendedColors(
    isDark = true,
    success = DarkSuccess,
    successContainer = EmeraldDark.soft,
    onSuccessContainer = EmeraldDark.onSoft,
    warning = DarkCaution,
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
    floatingChromeBg = DarkOverlay,
    floatingChromeBorder = DarkBorder,
    hairlineDivider = DarkDivider,
    paperSalt = DarkPaper,
    paperIvory = Color(0xFF1F1D18),
    paperKraft = Color(0xFF262019),
    ratingAgainBg = Color(0xFF392729),
    ratingAgainFg = Color(0xFFF5A7A0),
    ratingHardBg = Color(0xFF372F22),
    ratingHardFg = Color(0xFFEFC57E),
    ratingGoodBg = Color(0xFF223351),
    ratingGoodFg = Color(0xFFA2C5FF),
    ratingEasyBg = Color(0xFF1C352F),
    ratingEasyFg = Color(0xFF89D5BB),
)

val LocalSaltColors = staticCompositionLocalOf { SaltLightExtendedColors }

@Immutable
data class SaltFontFamilies(
    val ui: FontFamily = FontFamily.SansSerif,
    val mono: FontFamily = FontFamily.Monospace,
    val headingCjk: FontFamily = FontFamily.Serif,
    val bodyCjk: FontFamily = FontFamily.SansSerif,
    val displayLatin: FontFamily = FontFamily.Serif,
)

val LocalSaltFontFamilies = staticCompositionLocalOf { SaltFontFamilies() }

@Immutable
data class SaltTextStyles(
    val brand: TextStyle,
    val todayTitle: TextStyle,
    val noteTitle: TextStyle,
    val taskTitle: TextStyle,
    val chapter: TextStyle,
    val chapterNumber: TextStyle,
    val question: TextStyle,
    val reading: TextStyle,
    val readingSerif: TextStyle,
    val uiTitle: TextStyle,
    val uiBody: TextStyle,
    val meta: TextStyle,
    val code: TextStyle,
    val mathDisplay: TextStyle,
) {
    fun activeReading(face: ReadingFace): TextStyle = when (face) {
        ReadingFace.Sans -> reading
        ReadingFace.Serif -> readingSerif
    }
}

fun buildSaltTextStyles(fonts: SaltFontFamilies, compact: Boolean): SaltTextStyles = SaltTextStyles(
    brand = TextStyle(
        fontFamily = fonts.displayLatin,
        fontWeight = FontWeight(690),
        fontSize = if (compact) 26.sp else 28.sp,
        lineHeight = if (compact) 32.sp else 34.sp,
        letterSpacing = (-0.035).em,
    ),
    todayTitle = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(700),
        fontSize = if (compact) 34.sp else 39.sp,
        lineHeight = if (compact) 46.sp else 52.sp,
        letterSpacing = 0.02.em,
    ),
    noteTitle = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(655),
        fontSize = if (compact) 27.5.sp else 36.sp,
        lineHeight = if (compact) 39.sp else 50.sp,
        letterSpacing = 0.02.em,
    ),
    taskTitle = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(655),
        fontSize = if (compact) 24.sp else 30.sp,
        lineHeight = if (compact) 34.sp else 42.sp,
        letterSpacing = 0.02.em,
    ),
    chapter = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(650),
        fontSize = if (compact) 20.5.sp else 23.sp,
        lineHeight = if (compact) 30.sp else 33.sp,
        letterSpacing = 0.015.em,
    ),
    chapterNumber = TextStyle(
        fontFamily = fonts.displayLatin,
        fontWeight = FontWeight.Medium,
        fontStyle = FontStyle.Italic,
        fontSize = if (compact) 20.sp else 22.sp,
        lineHeight = if (compact) 30.sp else 33.sp,
    ),
    question = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(625),
        fontSize = if (compact) 20.sp else 28.sp,
        lineHeight = if (compact) 34.sp else 46.sp,
        letterSpacing = 0.01.em,
    ),
    reading = TextStyle(
        fontFamily = fonts.bodyCjk,
        fontWeight = FontWeight(425),
        fontSize = if (compact) 16.5.sp else 17.sp,
        lineHeight = if (compact) 30.sp else 32.sp,
        letterSpacing = 0.005.em,
    ),
    readingSerif = TextStyle(
        fontFamily = fonts.headingCjk,
        fontWeight = FontWeight(490),
        fontSize = if (compact) 16.5.sp else 17.5.sp,
        lineHeight = if (compact) 30.sp else 33.sp,
        letterSpacing = 0.005.em,
    ),
    uiTitle = TextStyle(
        fontFamily = fonts.bodyCjk,
        fontWeight = FontWeight(600),
        fontSize = if (compact) 15.5.sp else 16.sp,
        lineHeight = 23.sp,
        letterSpacing = 0.em,
    ),
    uiBody = TextStyle(
        fontFamily = fonts.bodyCjk,
        fontWeight = FontWeight(450),
        fontSize = 14.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.em,
    ),
    meta = TextStyle(
        fontFamily = fonts.ui,
        fontWeight = FontWeight(500),
        fontSize = if (compact) 12.5.sp else 13.sp,
        lineHeight = if (compact) 18.sp else 19.sp,
        letterSpacing = 0.em,
    ),
    code = TextStyle(
        fontFamily = fonts.mono,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = if (compact) 22.sp else 23.sp,
    ),
    mathDisplay = TextStyle(
        fontFamily = fonts.displayLatin,
        fontWeight = FontWeight.Normal,
        fontStyle = FontStyle.Italic,
        fontSize = if (compact) 27.sp else 30.sp,
        lineHeight = if (compact) 39.sp else 45.sp,
    ),
)

val LocalSaltTextStyles = staticCompositionLocalOf { buildSaltTextStyles(SaltFontFamilies(), compact = false) }
val LocalSaltReadingFace = staticCompositionLocalOf { ReadingFace.Sans }

object SaltTheme {
    val colors: SaltExtendedColors
        @Composable
        get() = LocalSaltColors.current

    val fonts: SaltFontFamilies
        @Composable
        get() = LocalSaltFontFamilies.current

    val textStyles: SaltTextStyles
        @Composable
        get() = LocalSaltTextStyles.current

    val readingFace: ReadingFace
        @Composable
        get() = LocalSaltReadingFace.current
}

// Paper Day ColorScheme (Section 04)
private val SaltLightColorScheme = lightColorScheme(
    primary = LightPrimary,
    onPrimary = LightOnPrimary,
    primaryContainer = LightSelected,
    onPrimaryContainer = LightOnSelected,
    secondary = MineralLight.core,
    onSecondary = Color.White,
    secondaryContainer = MineralLight.soft,
    onSecondaryContainer = MineralLight.onSoft,
    tertiary = LightSuccess,
    onTertiary = Color.White,
    tertiaryContainer = EmeraldLight.soft,
    onTertiaryContainer = EmeraldLight.onSoft,
    error = LightError,
    onError = LightOnError,
    errorContainer = CoralLight.soft,
    onErrorContainer = CoralLight.onSoft,
    background = LightPaper,
    onBackground = LightTitle,
    surface = LightPaper,
    onSurface = LightTitle,
    surfaceVariant = LightSubtle,
    onSurfaceVariant = LightSecondary,
    surfaceContainerLowest = LightCard,
    surfaceContainerLow = LightNav,
    surfaceContainer = LightDock,
    surfaceContainerHigh = LightSubtle,
    surfaceContainerHighest = LightTrack,
    outline = LightControlLine,
    outlineVariant = LightDivider,
    inverseSurface = Color(0xFF20242C),
    inverseOnSurface = Color(0xFFF1EFE8),
    inversePrimary = DarkPrimary,
)

// Charcoal Night ColorScheme (Section 04)
private val SaltDarkColorScheme = darkColorScheme(
    primary = DarkPrimary,
    onPrimary = DarkOnPrimary,
    primaryContainer = DarkSelected,
    onPrimaryContainer = DarkOnSelected,
    secondary = MineralDark.core,
    onSecondary = Color(0xFF14171C),
    secondaryContainer = MineralDark.soft,
    onSecondaryContainer = MineralDark.onSoft,
    tertiary = DarkSuccess,
    onTertiary = Color(0xFF10241F),
    tertiaryContainer = EmeraldDark.soft,
    onTertiaryContainer = EmeraldDark.onSoft,
    error = DarkError,
    onError = DarkOnError,
    errorContainer = CoralDark.soft,
    onErrorContainer = CoralDark.onSoft,
    background = DarkPaper,
    onBackground = DarkTitle,
    surface = DarkPaper,
    onSurface = DarkTitle,
    surfaceVariant = DarkSubtle,
    onSurfaceVariant = DarkSecondary,
    surfaceContainerLowest = DarkCard,
    surfaceContainerLow = DarkPanel,
    surfaceContainer = DarkDock,
    surfaceContainerHigh = DarkSubtle,
    surfaceContainerHighest = DarkBorder,
    outline = DarkControlLine,
    outlineVariant = DarkDivider,
    inverseSurface = Color(0xFFF1EFE8),
    inverseOnSurface = Color(0xFF191C22),
    inversePrimary = LightPrimary,
)

private fun buildSaltTypography(fonts: SaltFontFamilies): Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 42.sp, lineHeight = 54.sp,
        letterSpacing = 0.01.em, fontWeight = FontWeight.Bold,
    ),
    displayMedium = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 36.sp, lineHeight = 48.sp,
        letterSpacing = 0.01.em, fontWeight = FontWeight.Bold,
    ),
    displaySmall = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 30.sp, lineHeight = 42.sp,
        letterSpacing = 0.01.em, fontWeight = FontWeight.SemiBold,
    ),
    headlineLarge = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 28.sp, lineHeight = 38.sp,
        letterSpacing = 0.01.em, fontWeight = FontWeight.Bold,
    ),
    headlineMedium = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 24.sp, lineHeight = 33.sp,
        letterSpacing = 0.01.em, fontWeight = FontWeight.SemiBold,
    ),
    headlineSmall = TextStyle(
        fontFamily = fonts.headingCjk, fontSize = 20.sp, lineHeight = 29.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
    ),
    titleLarge = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 18.sp, lineHeight = 26.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
    ),
    titleMedium = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 16.sp, lineHeight = 23.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
    ),
    titleSmall = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 14.sp, lineHeight = 20.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold,
    ),
    bodyLarge = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 15.5.sp, lineHeight = 26.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Normal,
    ),
    bodyMedium = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 14.sp, lineHeight = 22.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Normal,
    ),
    bodySmall = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 12.5.sp, lineHeight = 18.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Normal,
    ),
    labelLarge = TextStyle(
        fontFamily = fonts.bodyCjk, fontSize = 14.sp, lineHeight = 20.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
    ),
    labelMedium = TextStyle(
        fontFamily = fonts.ui, fontSize = 12.5.sp, lineHeight = 18.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
    ),
    labelSmall = TextStyle(
        fontFamily = fonts.ui, fontSize = 11.5.sp, lineHeight = 16.sp,
        letterSpacing = 0.sp, fontWeight = FontWeight.Medium,
    ),
)

fun TextStyle.saltTabularNums(): TextStyle = copy(fontFeatureSettings = "tnum")

object SaltContours {
    // Section 06 new semantic shape roles
    val Micro = RoundedCornerShape(4.dp)
    val Control = RoundedCornerShape(7.dp)
    val Block = RoundedCornerShape(9.dp)
    val Study = RoundedCornerShape(13.dp)
    val OverlayDesktop = RoundedCornerShape(15.dp)
    val OverlaySheet = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)

    // Legacy V2 contours preserved during incremental migration
    val Badge = RoundedCornerShape(6.dp)
    val Chip = RoundedCornerShape(8.dp)
    val Card = RoundedCornerShape(10.dp)
    val Section = RoundedCornerShape(12.dp)
    val Dialog = RoundedCornerShape(15.dp)
    val Pill = RoundedCornerShape(50)
}

private val SaltShapes = Shapes(
    extraSmall = SaltContours.Micro,
    small = SaltContours.Control,
    medium = SaltContours.Block,
    large = SaltContours.Study,
    extraLarge = SaltContours.OverlayDesktop,
)

@Composable
fun SaltNoteTheme(
    darkTheme: Boolean = false,
    readingFace: ReadingFace = ReadingFace.Sans,
    compactTypography: Boolean = false,
    content: @Composable () -> Unit,
) {
    val extendedColors = if (darkTheme) SaltDarkExtendedColors else SaltLightExtendedColors
    val fontFamilies = remember { platformSaltFontFamilies() }
    val typography = remember(fontFamilies) { buildSaltTypography(fontFamilies) }
    val textStyles = remember(fontFamilies, compactTypography) {
        buildSaltTextStyles(fontFamilies, compact = compactTypography)
    }
    CompositionLocalProvider(
        LocalSaltColors provides extendedColors,
        LocalSaltFontFamilies provides fontFamilies,
        LocalSaltTextStyles provides textStyles,
        LocalSaltReadingFace provides readingFace,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) SaltDarkColorScheme else SaltLightColorScheme,
            typography = typography,
            shapes = SaltShapes,
            content = content,
        )
    }
}
