package com.airplaytv.tvui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.airplaytv.mediapipeline.TrackOption

/** Subtitles, sound and picture quality for the current video, at the side so that the video stays in view. */
@Composable
internal fun TrackPanel(
    subtitles: List<TrackOption>,
    audio: List<TrackOption>,
    quality: List<TrackOption>,
    onChoose: (TrackOption) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    val focus = rememberInitialFocus()
    val first = (subtitles + audio + quality).let { all -> all.firstOrNull { it.selected } ?: all.firstOrNull() }
    LazyColumn(
        modifier.width(360.dp).fillMaxHeight().background(Ink.copy(alpha = 0.92f))
            .focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
        // Opens with the first choice in view, since only what is in view can take focus.
        rememberLazyListState((rowOf(first, subtitles, audio, quality) - 2).coerceAtLeast(0)),
        contentPadding = PaddingValues(horizontal = 28.dp, vertical = 36.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (subtitles.isEmpty()) item {
            Text("Subtitles", Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp), color = Sun, style = MaterialTheme.typography.titleMedium)
            Text("This video didn't come with any", Modifier.padding(start = 6.dp), color = CloudDim, style = MaterialTheme.typography.bodyMedium)
        }
        section("Subtitles", subtitles, first, focus, onChoose)
        section("Audio", audio, first, focus, onChoose)
        section("Quality", quality, first, focus, onChoose)
    }
}

/** The row an option is on, counting the headings; without subtitles their heading stays, with a note. */
internal fun rowOf(option: TrackOption?, subtitles: List<TrackOption>, audio: List<TrackOption>, quality: List<TrackOption>): Int {
    var row = if (subtitles.isEmpty()) 1 else 0
    for (section in listOf(subtitles, audio, quality)) {
        val at = section.indexOf(option)
        if (at >= 0) return row + 1 + at
        if (section.isNotEmpty()) row += 1 + section.size
    }
    return 0
}

private fun LazyListScope.section(
    title: String, options: List<TrackOption>, first: TrackOption?, focus: FocusRequester, onChoose: (TrackOption) -> Unit,
) {
    if (options.isEmpty()) return
    item { Text(title, Modifier.padding(start = 6.dp, top = 10.dp, bottom = 4.dp), color = Sun, style = MaterialTheme.typography.titleMedium) }
    items(options) { option ->
        Selectable(
            { onChoose(option) },
            Modifier.fillMaxWidth().semantics { selected = option.selected }.then(if (option == first) Modifier.focusRequester(focus) else Modifier),
            grow = 1.02f,
        ) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(option.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                if (option.selected) Icon(painterResource(R.drawable.ic_check), "Selected", Modifier.size(20.dp))
            }
        }
    }
}
