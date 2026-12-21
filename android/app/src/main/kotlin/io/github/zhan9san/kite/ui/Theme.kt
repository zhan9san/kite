package io.github.zhan9san.kite.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Kite's own colours: sky blue on off-white, with dark ink on sky blue so text stays readable. */
private object Sky {
    val Brand = Color(0xFF4FC3F7)
    val Ink = Color(0xFF0B2533)
    val Deep = Color(0xFF0277BD)
    val Pale = Color(0xFFE1F5FE)
}

private val Light = lightColorScheme(
    primary = Sky.Deep,
    onPrimary = Color.White,
    primaryContainer = Sky.Brand,
    onPrimaryContainer = Sky.Ink,
    secondary = Color(0xFF4A6573),
    onSecondary = Color.White,
    secondaryContainer = Sky.Pale,
    onSecondaryContainer = Sky.Ink,
    tertiary = Color(0xFF8A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFF1D2),
    onTertiaryContainer = Color(0xFF3D2A00),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFDE7E7),
    onErrorContainer = Color(0xFF5F1212),
    background = Color(0xFFF8FAFB),
    onBackground = Color(0xFF14202A),
    surface = Color(0xFFF8FAFB),
    onSurface = Color(0xFF14202A),
    surfaceVariant = Color(0xFFE8EEF2),
    onSurfaceVariant = Color(0xFF5B6B76),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5F8),
    surfaceContainer = Color(0xFFECF1F5),
    surfaceContainerHigh = Color(0xFFE6EDF2),
    surfaceContainerHighest = Color(0xFFE0E8EE),
    outline = Color(0xFFB9C6CF),
    outlineVariant = Color(0xFFDCE4EA),
)

private val Dark = darkColorScheme(
    primary = Sky.Brand,
    onPrimary = Color(0xFF00344D),
    primaryContainer = Sky.Brand,
    onPrimaryContainer = Sky.Ink,
    secondary = Color(0xFFB0C9D6),
    onSecondary = Color(0xFF1B333F),
    secondaryContainer = Color(0xFF1D3A4A),
    onSecondaryContainer = Color(0xFFDDF3FF),
    tertiary = Color(0xFFFFCF70),
    onTertiary = Color(0xFF3D2A00),
    tertiaryContainer = Color(0xFF4A3912),
    onTertiaryContainer = Color(0xFFFFE9B0),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF5F1212),
    errorContainer = Color(0xFF5C1D1D),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1418),
    onBackground = Color(0xFFE3E9ED),
    surface = Color(0xFF0F1418),
    onSurface = Color(0xFFE3E9ED),
    surfaceVariant = Color(0xFF26313A),
    onSurfaceVariant = Color(0xFFA3B1BA),
    surfaceContainerLowest = Color(0xFF0A0E11),
    surfaceContainerLow = Color(0xFF151B20),
    surfaceContainer = Color(0xFF192026),
    surfaceContainerHigh = Color(0xFF1F272E),
    surfaceContainerHighest = Color(0xFF262F37),
    outline = Color(0xFF4A5862),
    outlineVariant = Color(0xFF2C363E),
)

private val base = Typography()
private val KiteType = Typography(
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(lineHeight = 24.sp),
    bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
)

private val KiteShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** A soft background and a stronger letter colour, for a project's initial. */
@Immutable
data class Tint(val background: Color, val content: Color)

private val lightTints = listOf(
    Tint(Color(0xFFD6F0FD), Color(0xFF0B5C80)),
    Tint(Color(0xFFD7F5E6), Color(0xFF17663F)),
    Tint(Color(0xFFFDECC8), Color(0xFF7A4B00)),
    Tint(Color(0xFFFBDDE3), Color(0xFF8A2340)),
    Tint(Color(0xFFE6E0FA), Color(0xFF4B3A8C)),
    Tint(Color(0xFFD2F1F0), Color(0xFF0F5E5B)),
)
private val darkTints = listOf(
    Tint(Color(0xFF123A4D), Color(0xFF9CDDFB)),
    Tint(Color(0xFF143B29), Color(0xFF9DE4BE)),
    Tint(Color(0xFF45330E), Color(0xFFFCD58A)),
    Tint(Color(0xFF4A1E2A), Color(0xFFF7B3C2)),
    Tint(Color(0xFF2E2650), Color(0xFFCBBEF7)),
    Tint(Color(0xFF113D3B), Color(0xFF94E0DC)),
)

val LocalTints = staticCompositionLocalOf { lightTints }

@Composable
fun KiteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalTints provides if (dark) darkTints else lightTints) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = KiteType, shapes = KiteShapes, content = content)
    }
}
