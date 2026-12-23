package com.airplaytv.tvui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

internal val Ink = Color(0xFF0B1226)
internal val Cloud = Color(0xFFF6F3EE)
internal val CloudDim = Cloud.copy(alpha = 0.78f)
internal val Sun = Color(0xFFFFC98F)

@Composable
fun AirPlayTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Sun, onPrimary = Ink, background = Ink, onBackground = Cloud, surface = Ink, onSurface = Cloud,
        ),
        typography = Typography(
            displayLarge = TextStyle(fontSize = 60.sp, lineHeight = 66.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.02).em),
            displaySmall = TextStyle(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em),
            headlineSmall = TextStyle(fontSize = 26.sp, lineHeight = 34.sp, fontWeight = FontWeight.Medium),
            titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
            bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
            bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 21.sp),
            labelLarge = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium),
        ),
        content = content,
    )
}
