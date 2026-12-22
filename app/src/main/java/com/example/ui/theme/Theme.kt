package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val NearChatLightColors = lightColorScheme(
    primary = SignalTeal,
    onPrimary = Color.White,
    primaryContainer = SeafoamContainerLight,
    onPrimaryContainer = SeafoamOnContainerLight,
    secondary = CoralPulse,
    onSecondary = Color.White,
    secondaryContainer = CoralContainerLight,
    onSecondaryContainer = CoralOnContainerLight,
    tertiary = SlatePine,
    onTertiary = Color.White,
    tertiaryContainer = SlatePineContainerLight,
    onTertiaryContainer = SlatePineOnContainerLight,
    background = VaporBackgroundLight,
    onBackground = InkOnLight,
    surface = PureCardLight,
    onSurface = InkOnLight,
    surfaceVariant = MistSurfaceVariantLight,
    onSurfaceVariant = MutedInkLight,
    outline = HairlineOutlineLight,
    outlineVariant = Color(0xFFE2ECEE),
    error = ErrorCrimson,
    onError = Color.White,
    errorContainer = ErrorContainerLight,
    onErrorContainer = Color(0xFF5D0F10)
)

private val NearChatDarkColors = darkColorScheme(
    primary = SignalTealLight,
    onPrimary = SignalTealDeep,
    primaryContainer = SeafoamContainerDark,
    onPrimaryContainer = SeafoamOnContainerDark,
    secondary = CoralPulse,
    onSecondary = Color(0xFF3F0D04),
    secondaryContainer = CoralContainerDark,
    onSecondaryContainer = CoralOnContainerDark,
    tertiary = Color(0xFF91C5D0),
    onTertiary = Color(0xFF0A2A31),
    tertiaryContainer = SlatePineContainerDark,
    onTertiaryContainer = SlatePineOnContainerDark,
    background = ObsidianTealDark,
    onBackground = CrispOnDark,
    surface = MidnightCardDark,
    onSurface = CrispOnDark,
    surfaceVariant = ElevatedTealDark,
    onSurfaceVariant = MutedInkDark,
    outline = HairlineOutlineDark,
    outlineVariant = Color(0xFF1A3138),
    error = Color(0xFFFF8A8A),
    onError = Color(0xFF4B0809),
    errorContainer = ErrorContainerDark,
    onErrorContainer = Color(0xFFFFDADA)
)

val NearChatShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun NearChatTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) NearChatDarkColors else NearChatLightColors
    MaterialTheme(
        colorScheme = colorScheme,
        typography = NearChatTypography,
        shapes = NearChatShapes,
        content = content
    )
}
