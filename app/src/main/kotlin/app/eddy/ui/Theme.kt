package app.eddy.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Tabular figures so gear numbers and positions don't jiggle as they change. */
val Numeric = TextStyle(fontFeatureSettings = "tnum")

private val base = Typography()
private val EddyTypography = base.copy(
    displayLarge = base.displayLarge.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = "tnum"),
    displayMedium = base.displayMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
    headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp),
)

val MonoNumbers = TextStyle(fontFamily = FontFamily.Monospace, fontFeatureSettings = "tnum")

/**
 * Colours come from the phone's wallpaper (Material You), so Eddy looks like the rest of
 * the phone. Every supported Android version (12+) has dynamic colour, so there is no
 * fixed palette to fall back to. Only the status colours below are fixed, because
 * "good", "warning" and "fault" must mean the same thing on every phone.
 */
@Composable
fun EddyTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val context = LocalContext.current
    MaterialTheme(
        colorScheme = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context),
        typography = EddyTypography,
        content = content,
    )
}

/** Semantic status colours that stay legible on both schemes. */
object StatusColors {
    val good @Composable get() = if (isSystemInDarkTheme()) Color(0xFF9BE07A) else Color(0xFF2E6B12)
    val warn @Composable get() = if (isSystemInDarkTheme()) Color(0xFFF5C76B) else Color(0xFF7A5400)
    val bad @Composable get() = MaterialTheme.colorScheme.error
}
