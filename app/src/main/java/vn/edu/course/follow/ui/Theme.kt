package vn.edu.course.follow.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import vn.edu.course.follow.R

private val family = FontFamily(
    Font(R.font.be_vietnam_regular), Font(R.font.be_vietnam_medium, FontWeight.Medium),
    Font(R.font.be_vietnam_semibold, FontWeight.SemiBold), Font(R.font.be_vietnam_bold, FontWeight.Bold)
)
private val base = Typography()
private val type = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    displayMedium = base.displayMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    displaySmall = base.displaySmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    headlineLarge = base.headlineLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    headlineMedium = base.headlineMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    headlineSmall = base.headlineSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    titleSmall = base.titleSmall.copy(fontFamily = family, fontWeight = FontWeight.SemiBold),
    bodyLarge = base.bodyLarge.copy(fontFamily = family),
    bodyMedium = base.bodyMedium.copy(fontFamily = family),
    bodySmall = base.bodySmall.copy(fontFamily = family),
    labelLarge = base.labelLarge.copy(fontFamily = family),
    labelMedium = base.labelMedium.copy(fontFamily = family),
    labelSmall = base.labelSmall.copy(fontFamily = family),
)
private val day = lightColorScheme(
    primary = Color(0xFF006A59), onPrimary = Color.White, primaryContainer = Color(0xFFB8F1DC),
    onPrimaryContainer = Color(0xFF003C33), secondary = Color(0xFF405F55),
    secondaryContainer = Color(0xFFD8F3E9), onSecondaryContainer = Color(0xFF103F36),
    tertiary = Color(0xFF945013), tertiaryContainer = Color(0xFFFFDFC0), onTertiaryContainer = Color(0xFF542900),
    background = Color(0xFFF6F8F7), surface = Color(0xFFF6F8F7), surfaceContainerLowest = Color.White,
    surfaceContainer = Color(0xFFE9F0ED), surfaceContainerHigh = Color(0xFFDFEAE5),
    surfaceContainerLow = Color(0xFFF0F4F2), surfaceContainerHighest = Color(0xFFDCE7E3),
    onSurface = Color(0xFF132D29), onSurfaceVariant = Color(0xFF49615B), outline = Color(0xFF728780),
    outlineVariant = Color(0xFFC4D3CC)
)
private val night = darkColorScheme(
    primary = Color(0xFF7DDCC1), onPrimary = Color(0xFF00382F), primaryContainer = Color(0xFF005145),
    onPrimaryContainer = Color(0xFFABF6DD), secondary = Color(0xFFB1D4C8),
    secondaryContainer = Color(0xFF294C43), onSecondaryContainer = Color(0xFFD2F5EA),
    tertiary = Color(0xFFFFB875), tertiaryContainer = Color(0xFF633104), onTertiaryContainer = Color(0xFFFFDFC1),
    background = Color(0xFF101716), surface = Color(0xFF101716), surfaceContainerLowest = Color(0xFF182320),
    surfaceContainer = Color(0xFF1E2C29), surfaceContainerHigh = Color(0xFF243733),
    surfaceContainerLow = Color(0xFF192420), surfaceContainerHighest = Color(0xFF2E423C),
    onSurface = Color(0xFFE5F0EB), onSurfaceVariant = Color(0xFFB8CEC6), outlineVariant = Color(0xFF3B524B)
)
@Composable
fun FollowTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) night else day, typography = type, content = content)
}
