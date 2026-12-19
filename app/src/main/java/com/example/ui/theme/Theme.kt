package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.data.ClusterColorToken
import com.example.data.CoverStyle

enum class ThemeMode(val label: String) {
    SYSTEM("System default"),
    LIGHT("Light"),
    DARK("Dark")
}

@Immutable
data class MemoryFlowExtendedColors(
    val projectsTileBg: Color,
    val projectsTileFg: Color,
    val discoverTileBg: Color,
    val discoverTileFg: Color,
    val talkTileBg: Color,
    val talkTileFg: Color,
    val captureTileBg: Color,
    val captureTileFg: Color,
    val softSurface: Color,
    val amberAccent: Color,
    val insightBannerBg: Color,
    val insightBannerFg: Color,
    val lavenderCtaBg: Color,
    val lavenderCtaFg: Color,
    val userChatBubbleBg: Color,
    val userChatBubbleFg: Color,
    val signOutBg: Color,
    val signOutFg: Color,
    val clusterForestBg: Color,
    val clusterForestFg: Color,
    val clusterAmberBg: Color,
    val clusterAmberFg: Color,
    val clusterLavenderBg: Color,
    val clusterLavenderFg: Color,
    val clusterSageBg: Color,
    val clusterSageFg: Color,
    val clusterTerracottaBg: Color,
    val clusterTerracottaFg: Color,
    val clusterSlateBg: Color,
    val clusterSlateFg: Color,
    val horizonSkyColors: List<Color>,
    val horizonFarRidge: Color,
    val horizonMidRidge: Color
) {
    fun clusterColors(token: ClusterColorToken): Pair<Color, Color> = when (token) {
        ClusterColorToken.FOREST -> clusterForestBg to clusterForestFg
        ClusterColorToken.AMBER -> clusterAmberBg to clusterAmberFg
        ClusterColorToken.LAVENDER -> clusterLavenderBg to clusterLavenderFg
        ClusterColorToken.SAGE -> clusterSageBg to clusterSageFg
        ClusterColorToken.TERRACOTTA -> clusterTerracottaBg to clusterTerracottaFg
        ClusterColorToken.SLATE -> clusterSlateBg to clusterSlateFg
    }

    fun projectCoverStops(coverStyle: CoverStyle): List<Color> = when (coverStyle) {
        CoverStyle.STUDIO -> CoverStudioStops
        CoverStyle.RUNNER -> CoverRunnerStops
        CoverStyle.TRAVEL -> CoverTravelStops
        CoverStyle.MINIMAL -> CoverMinimalStops
        CoverStyle.FOREST -> CoverForestStops
        CoverStyle.SUNSET -> CoverSunsetStops
    }

    fun thumbnailStops(seed: Int): List<Color> = when (seed) {
        0 -> ThumbGradientEmerald
        1 -> ThumbGradientAmber
        2 -> ThumbGradientLavender
        else -> ThumbGradientSlate
    }
}

private val LightExtendedColors = MemoryFlowExtendedColors(
    projectsTileBg = ForestPrimary,
    projectsTileFg = Color.White,
    discoverTileBg = MintCard,
    discoverTileFg = MintInk,
    talkTileBg = ApricotCard,
    talkTileFg = ApricotInk,
    captureTileBg = LavenderCard,
    captureTileFg = LavenderInk,
    softSurface = SoftStone,
    amberAccent = AmberFlame,
    insightBannerBg = MintCard,
    insightBannerFg = ForestDeep,
    lavenderCtaBg = LavenderCard,
    lavenderCtaFg = LavenderInk,
    userChatBubbleBg = ForestPrimary,
    userChatBubbleFg = Color.White,
    signOutBg = DangerSoftLight,
    signOutFg = DangerInkLight,
    clusterForestBg = ClusterForestBgLight,
    clusterForestFg = ClusterForestFgLight,
    clusterAmberBg = ClusterAmberBgLight,
    clusterAmberFg = ClusterAmberFgLight,
    clusterLavenderBg = ClusterLavenderBgLight,
    clusterLavenderFg = ClusterLavenderFgLight,
    clusterSageBg = ClusterSageBgLight,
    clusterSageFg = ClusterSageFgLight,
    clusterTerracottaBg = ClusterTerracottaBgLight,
    clusterTerracottaFg = ClusterTerracottaFgLight,
    clusterSlateBg = ClusterSlateBgLight,
    clusterSlateFg = ClusterSlateFgLight,
    horizonSkyColors = listOf(HorizonSkyLightTop, HorizonSkyLightMid, HorizonSkyLightLow, ParchmentBg),
    horizonFarRidge = HorizonFarRidgeLight.copy(alpha = 0.28f),
    horizonMidRidge = HorizonMidRidgeLight.copy(alpha = 0.22f)
)

private val DarkExtendedColors = MemoryFlowExtendedColors(
    projectsTileBg = Color(0xFF19614A),
    projectsTileFg = Color(0xFFEAF7F1),
    discoverTileBg = Color(0xFF1C352C),
    discoverTileFg = Color(0xFFBEE7D5),
    talkTileBg = Color(0xFF3A2A1C),
    talkTileFg = Color(0xFFFAD8B4),
    captureTileBg = Color(0xFF282542),
    captureTileFg = Color(0xFFDCD6FA),
    softSurface = NightSoft,
    amberAccent = Color(0xFFF6A552),
    insightBannerBg = Color(0xFF1C352C),
    insightBannerFg = Color(0xFFC8EBD9),
    lavenderCtaBg = Color(0xFF332E5C),
    lavenderCtaFg = Color(0xFFE4DFFF),
    userChatBubbleBg = Color(0xFF1F6A52),
    userChatBubbleFg = Color.White,
    signOutBg = DangerSoftDark,
    signOutFg = DangerInkDark,
    clusterForestBg = ClusterForestBgDark,
    clusterForestFg = ClusterForestFgDark,
    clusterAmberBg = ClusterAmberBgDark,
    clusterAmberFg = ClusterAmberFgDark,
    clusterLavenderBg = ClusterLavenderBgDark,
    clusterLavenderFg = ClusterLavenderFgDark,
    clusterSageBg = ClusterSageBgDark,
    clusterSageFg = ClusterSageFgDark,
    clusterTerracottaBg = ClusterTerracottaBgDark,
    clusterTerracottaFg = ClusterTerracottaFgDark,
    clusterSlateBg = ClusterSlateBgDark,
    clusterSlateFg = ClusterSlateFgDark,
    horizonSkyColors = listOf(HorizonSkyDarkTop, HorizonSkyDarkMid, HorizonSkyDarkLow, NightBg),
    horizonFarRidge = HorizonFarRidgeDark.copy(alpha = 0.36f),
    horizonMidRidge = HorizonMidRidgeDark.copy(alpha = 0.42f)
)

val LocalMemoryFlowColors = staticCompositionLocalOf { LightExtendedColors }

private val LightColorScheme = lightColorScheme(
    primary = ForestPrimary,
    onPrimary = Color.White,
    primaryContainer = MintCard,
    onPrimaryContainer = ForestDeep,
    secondary = AmberFlame,
    onSecondary = Color.White,
    secondaryContainer = ApricotCard,
    onSecondaryContainer = ApricotInk,
    tertiary = LavenderAccent,
    onTertiary = Color.White,
    tertiaryContainer = LavenderCard,
    onTertiaryContainer = LavenderInk,
    background = ParchmentBg,
    onBackground = InkDark,
    surface = SurfaceWhite,
    onSurface = InkDark,
    surfaceVariant = SoftStone,
    onSurfaceVariant = InkMuted,
    outline = HairlineLight,
    error = DangerInkLight,
    onError = Color.White
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF6ED3A9),
    onPrimary = Color(0xFF003827),
    primaryContainer = Color(0xFF13503C),
    onPrimaryContainer = Color(0xFFC2F0DA),
    secondary = Color(0xFFF7AE61),
    onSecondary = Color(0xFF472700),
    secondaryContainer = Color(0xFF4A2F14),
    onSecondaryContainer = Color(0xFFFFDDB8),
    tertiary = Color(0xFFC2BAFF),
    onTertiary = Color(0xFF292266),
    tertiaryContainer = Color(0xFF332E5C),
    onTertiaryContainer = Color(0xFFE4DFFF),
    background = NightBg,
    onBackground = NightInk,
    surface = NightSurface,
    onSurface = NightInk,
    surfaceVariant = NightSoft,
    onSurfaceVariant = NightMuted,
    outline = HairlineDark,
    error = DangerInkDark,
    onError = Color(0xFF690005)
)

@Composable
fun MemoryFlowTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme
    val extendedColors = if (isDark) DarkExtendedColors else LightExtendedColors

    CompositionLocalProvider(LocalMemoryFlowColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MemoryFlowTypography,
            content = content
        )
    }
}
