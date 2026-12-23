package com.airplaytv.tvui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.tv.material3.LocalContentColor
import kotlinx.coroutines.delay
import java.util.Calendar

/** Colours of the sky from top to horizon, and of the light in it. Dark enough for light text at any hour. */
internal class Sky(val top: Color, val middle: Color, val horizon: Color, val light: Color)

private val Night = Sky(Color(0xFF060B1A), Color(0xFF0E1B38), Color(0xFF22355A), Color(0xFFDDE6FF))
private val Dawn = Sky(Color(0xFF16224A), Color(0xFF4A4272), Color(0xFFA96A6C), Color(0xFFFFD3B0))
private val Day = Sky(Color(0xFF0B3558), Color(0xFF185A82), Color(0xFF3F86A0), Color(0xFFFFF1D6))
private val Dusk = Sky(Color(0xFF181A42), Color(0xFF573463), Color(0xFFB0604F), Color(0xFFFFC98F))

internal fun skyAt(hour: Int): Sky = when (hour) {
    in 5..7 -> Dawn
    in 8..16 -> Day
    in 17..19 -> Dusk
    else -> Night
}

/** The time now, renewed as each minute begins. */
@Composable
internal fun rememberNow(): Calendar {
    var now by remember { mutableStateOf(Calendar.getInstance()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            now = Calendar.getInstance()
        }
    }
    return now
}

/** The sky behind every screen, lit from [lightAt] (as fractions of the screen). */
@Composable
internal fun SkyBackground(
    sky: Sky,
    modifier: Modifier = Modifier,
    lightAt: Offset = Offset(0.77f, 0.42f),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier.fillMaxSize().drawWithCache {
            val air = Brush.verticalGradient(0f to sky.top, 0.6f to sky.middle, 1f to sky.horizon)
            val glow = Brush.radialGradient(
                0f to sky.light.copy(alpha = 0.34f), 0.4f to sky.light.copy(alpha = 0.10f), 1f to Color.Transparent,
                center = Offset(size.width * lightAt.x, size.height * lightAt.y), radius = size.height * 0.85f,
            )
            onDrawBehind { drawRect(air); drawRect(glow) }
        },
    ) {
        CompositionLocalProvider(LocalContentColor provides Cloud) { content() }
    }
}

/** A light gathering rings from the air around it: they move inward, because this is a receiver. */
@Composable
internal fun Receiving(color: Color, modifier: Modifier = Modifier, active: Boolean = true) {
    val turn = if (active) {
        rememberInfiniteTransition(label = "rings").animateFloat(
            0f, 1f, infiniteRepeatable(tween(2_600, easing = LinearEasing)), label = "ring",
        )
    } else {
        null
    }
    Canvas(modifier) {
        val outer = size.minDimension / 2
        val disc = outer * 0.24f
        turn?.let {
            repeat(RINGS) { i ->
                val far = (i + 1 - it.value) / RINGS // 1 at the edge, 0 at the disc
                val radius = disc + (outer - disc) * far
                drawCircle(color.copy(alpha = 0.5f * (1 - far) * (far * 6).coerceAtMost(1f)), radius, style = Stroke(outer * 0.016f))
            }
        }
        drawCircle(color.copy(alpha = if (active) 1f else 0.35f), disc)
    }
}

/** The app's mark: a light coming to rest in a receiver. The same shape as the launcher icon. */
@Composable
internal fun Mark(modifier: Modifier = Modifier, color: Color = Cloud) = Canvas(modifier) { mark(color) }

private fun DrawScope.mark(color: Color) {
    val unit = size.minDimension / 24
    val centre = Offset(size.width / 2, 9 * unit)
    drawCircle(color, 3.6f * unit, centre)
    for (r in listOf(7f, 11f)) {
        drawArc(
            color.copy(alpha = if (r < 8) 1f else 0.6f), 20f, 140f, false,
            centre - Offset(r * unit, r * unit), Size(2 * r * unit, 2 * r * unit), style = Stroke(2 * unit, cap = StrokeCap.Round),
        )
    }
}

private const val RINGS = 4
