package com.airplaytv.tvui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import java.util.Calendar

/** What is playing as sound only. [backdrop] is a tiny copy of [cover]. */
@Composable
fun MusicScreen(
    title: String,
    artist: String,
    album: String,
    cover: ImageBitmap?,
    backdrop: ImageBitmap?,
    positionSeconds: Double,
    durationSeconds: Double,
    playing: Boolean,
    onStop: () -> Unit,
) {
    // Some senders pause by just falling silent.
    var moving by remember { mutableStateOf(true) }
    LaunchedEffect(positionSeconds, title) { moving = true; delay(2_500); moving = false }
    val active = playing && moving
    val sky = skyAt(rememberNow().get(Calendar.HOUR_OF_DAY))

    SkyBackground(sky, lightAt = Offset(0.24f, 0.5f)) {
        Crossfade(backdrop, animationSpec = tween(900), label = "backdrop") {
            if (it != null) {
                Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, filterQuality = FilterQuality.High)
                Box(Modifier.fillMaxSize().background(Ink.copy(alpha = 0.66f))) // keeps the text readable on any cover
            }
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = 72.dp),
            horizontalArrangement = Arrangement.spacedBy(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Crossfade(cover, Modifier.size(320.dp), animationSpec = tween(500), label = "cover") {
                if (it != null) {
                    Image(it, null, Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)), contentScale = ContentScale.Crop)
                } else {
                    Receiving(sky.light, Modifier.fillMaxSize(), active)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    style = if (title.length > 40) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.displaySmall,
                )
                if (artist.isNotBlank()) {
                    Text(artist, Modifier.padding(top = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall)
                }
                if (album.isNotBlank() && album != title) {
                    Text(album, Modifier.padding(top = 4.dp), color = CloudDim, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                }
                if (durationSeconds > 0) {
                    ProgressLine((positionSeconds / durationSeconds).toFloat(), Modifier.padding(top = 32.dp))
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
                        Text(clock(positionSeconds) + if (active) "" else "  Paused", style = MaterialTheme.typography.labelLarge)
                        Text(clock(durationSeconds), color = CloudDim, style = MaterialTheme.typography.labelLarge)
                    }
                }
                ActionButton("Stop", onStop, Modifier.padding(top = 28.dp).focusRequester(rememberInitialFocus()), icon = R.drawable.ic_stop)
            }
        }
    }
}
