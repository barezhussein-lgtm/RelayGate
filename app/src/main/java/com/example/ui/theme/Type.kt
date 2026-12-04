package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.sp
import com.example.R

// Each bundled font is a single static Regular TTF; declaring only FontWeight.Normal lets
// Android synthesize crisp Medium/SemiBold/Bold weights instead of flattening all weights to Regular.
val SpaceGroteskFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal)
)

val InterFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal)
)

val JetBrainsMonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal)
)

/**
 * Applies tabular numerals (`tnum`) and clean line-height behavior for live counters,
 * throughput telemetry, IP addresses, ports, and uptime readouts so values never jitter horizontally.
 */
fun TextStyle.tabularMono(fontWeight: FontWeight = this.fontWeight ?: FontWeight.SemiBold): TextStyle =
    copy(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = fontWeight,
        fontFeatureSettings = "tnum"
    )

fun TextStyle.tabularNumbers(): TextStyle = copy(fontFeatureSettings = "tnum")

@Suppress("DEPRECATION")
private val CleanPlatformTextStyle = PlatformTextStyle(
    includeFontPadding = false
)

private val BalancedLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None
)

val RelayGateTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 38.sp,
        letterSpacing = (-0.5).sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    headlineMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.25).sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    headlineSmall = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.15).sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    titleLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.1).sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    titleMedium = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.05.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    titleSmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    bodyLarge = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    bodyMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 20.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    bodySmall = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 17.5.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    labelLarge = TextStyle(
        fontFamily = SpaceGroteskFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.15.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    labelMedium = TextStyle(
        fontFamily = InterFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp,
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
        letterSpacing = 0.25.sp,
        fontFeatureSettings = "tnum",
        platformStyle = CleanPlatformTextStyle,
        lineHeightStyle = BalancedLineHeightStyle
    )
)
