package com.airplaytv.tvui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp

@Composable
internal fun ProgressLine(done: Float, modifier: Modifier = Modifier) = Canvas(modifier.fillMaxWidth().height(16.dp)) {
    val line = 5.dp.toPx()
    val y = size.height / 2
    val x = size.width * done.coerceIn(0f, 1f)
    drawLine(Cloud.copy(alpha = 0.3f), Offset(0f, y), Offset(size.width, y), line, StrokeCap.Round)
    drawLine(Sun, Offset(0f, y), Offset(x, y), line, StrokeCap.Round)
    drawCircle(Sun, y, Offset(x, y))
}

internal fun clock(seconds: Double): String {
    val s = seconds.toLong()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
