package com.airplaytv.tvui

import android.view.KeyEvent
import android.view.Surface
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.airplaytv.mediapipeline.TrackOption
import com.airplaytv.mediapipeline.VideoScreenState
import kotlinx.coroutines.delay

/** A handed-over video, full screen. OK pauses, left and right skip, down offers subtitles and sound; Back is the caller's. */
@Composable
fun VideoScreen(
    state: VideoScreenState,
    onSurface: (Surface?) -> Unit,
    onTogglePause: () -> Unit,
    onSkip: (Int) -> Unit,
    onChoose: (TrackOption) -> Unit,
) {
    val focus = remember { FocusRequester() }
    var presses by remember { mutableIntStateOf(0) }
    var skipped by remember { mutableIntStateOf(0) } // seconds, summed over quick presses
    var showProgress by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val hasChoices = state.subtitles.isNotEmpty() || state.audio.isNotEmpty() || state.quality.isNotEmpty()
    LaunchedEffect(choosing) { if (!choosing) focus.requestFocus() }
    LaunchedEffect(presses, state.playing) {
        showProgress = presses > 0 || !state.playing
        if (state.playing) { delay(3000); showProgress = false }
    }

    LaunchedEffect(presses) { if (skipped != 0) { delay(900); skipped = 0 } }

    fun skip(seconds: Int) {
        skipped = if (skipped * seconds > 0) skipped + seconds else seconds
        onSkip(seconds)
    }

    fun act(event: KeyEvent): Boolean {
        if (choosing) return false
        val action: () -> Unit = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> onTogglePause
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> ({ skip(-10) })
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> ({ skip(10) })
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MENU -> ({ choosing = hasChoices })
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN) { presses++; action() }
        return true
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .onPreviewKeyEvent { act(it.nativeKeyEvent) }.focusRequester(focus).focusable(),
        contentAlignment = Alignment.Center,
    ) {
        MirrorPlaybackScreen(
            aspectRatio = state.aspectRatio,
            onSurfaceAvailable = { onSurface(it) },
            onSurfaceDestroyed = { onSurface(null) },
            aboveOtherVideo = true,
        )
        when {
            state.failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("This video can't play here", color = Cloud, style = MaterialTheme.typography.headlineSmall)
                Text("Try Screen Mirroring instead.", color = CloudDim, style = MaterialTheme.typography.bodyLarge)
            }
            state.loading -> Receiving(Cloud, Modifier.size(150.dp))
        }
        if (skipped != 0) {
            Text(
                if (skipped > 0) "+$skipped s" else "\u2212${-skipped} s",
                Modifier.align(if (skipped > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 96.dp)
                    .background(Ink.copy(alpha = 0.7f), RoundedCornerShape(18.dp)).padding(horizontal = 22.dp, vertical = 12.dp),
                color = Cloud, style = MaterialTheme.typography.headlineSmall,
            )
        }
        AnimatedVisibility(
            showProgress && !choosing && !state.failed && state.durationSeconds > 0,
            Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut(),
        ) { Progress(state) }
        state.caption?.let {
            Text(
                it,
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 120.dp).padding(bottom = if (showProgress && !choosing) 150.dp else 44.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(8.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
                color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.headlineSmall,
            )
        }
        if (choosing && hasChoices) {
            TrackPanel(state.subtitles, state.audio, state.quality, onChoose, onClose = { choosing = false }, Modifier.align(Alignment.CenterEnd))
        }
    }
}

@Composable
private fun Progress(state: VideoScreenState) {
    Column(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
            .padding(start = 56.dp, end = 56.dp, top = 72.dp, bottom = 34.dp),
    ) {
        state.title?.let {
            Text(
                it, Modifier.padding(bottom = 14.dp).fillMaxWidth(0.8f),
                color = Cloud, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.headlineSmall,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            Icon(
                painterResource(if (state.playing) R.drawable.ic_play else R.drawable.ic_pause),
                if (state.playing) "Playing" else "Paused", Modifier.size(32.dp), tint = Cloud,
            )
            Text(clock(state.positionSeconds), color = Cloud, style = MaterialTheme.typography.labelLarge)
            ProgressLine((state.positionSeconds / state.durationSeconds).toFloat(), Modifier.weight(1f))
            Text(clock(state.durationSeconds), color = CloudDim, style = MaterialTheme.typography.labelLarge)
        }
        val choices = listOfNotNull("subtitles".takeIf { state.subtitles.isNotEmpty() }, "audio".takeIf { state.audio.isNotEmpty() }, "quality".takeIf { state.quality.isNotEmpty() })
        if (choices.isNotEmpty()) {
            Text(
                "Press down for " + choices.joinToString(", ").replace(Regex(", ([^,]*)$"), " and $1"), Modifier.padding(top = 12.dp),
                color = CloudDim, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
