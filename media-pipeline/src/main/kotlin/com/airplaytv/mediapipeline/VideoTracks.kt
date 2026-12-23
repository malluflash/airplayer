package com.airplaytv.mediapipeline

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import java.util.Locale
import kotlin.math.abs

enum class TrackKind(internal val type: Int) {
    SUBTITLES(C.TRACK_TYPE_TEXT), AUDIO(C.TRACK_TYPE_AUDIO), QUALITY(C.TRACK_TYPE_VIDEO)
}

/**
 * One choice. [group] is its place among the video's tracks, or null for "Off" and "Auto". [lines] is the
 * picture quality, as in 720p, and [versions] the parts of the group that have it; empty means all of them.
 */
data class TrackOption(
    val label: String, val selected: Boolean, val kind: TrackKind, val group: Int?,
    val lines: Int? = null, val versions: List<Int> = emptyList(),
)

/** Subtitles or sound. What to offer: nothing where there is no choice. */
internal fun trackOptions(tracks: Tracks, kind: TrackKind): List<TrackOption> {
    val found = tracks.groups.withIndex().filter { (_, group) -> group.type == kind.type && group.isSupported }
        .mapIndexed { n, (index, group) -> TrackOption(trackName(group.getTrackFormat(0), n + 1), group.isSelected, kind, index) }
        // The same language may come once per sound quality.
        .groupBy { it.label }.map { (_, same) -> same.firstOrNull { it.selected } ?: same.first() }
    return when {
        kind == TrackKind.SUBTITLES && found.isNotEmpty() -> listOf(TrackOption("Off", found.none { it.selected }, kind, null)) + found
        kind == TrackKind.AUDIO && found.size < 2 -> emptyList()
        // Without a single language named, these are the same sound in several qualities, as from YouTube.
        kind == TrackKind.AUDIO && found.none { hasLanguage(tracks.groups[it.group!!].getTrackFormat(0).language) } -> emptyList()
        else -> found
    }
}

/** [chosen] is the quality asked for, or null for automatic; [showing] the one on screen now, if known. */
internal fun qualityOptions(tracks: Tracks, chosen: Int?, showing: Int?): List<TrackOption> {
    val (index, group) = tracks.groups.withIndex().firstOrNull { it.value.type == C.TRACK_TYPE_VIDEO && it.value.isSelected } ?: return emptyList()
    val versions = (0 until group.length).filter { group.isTrackSupported(it) }.map { i ->
        val format = group.getTrackFormat(i)
        Version(i, lines(format.width, format.height), format.sampleMimeType ?: format.codecs?.substringBefore('.'), group.isTrackSelected(i))
    }
    val found = byQuality(versions)
    if (found.size < 2) return emptyList()
    val auto = TrackOption(if (chosen == null && showing != null) "Auto (${showing}p)" else "Auto", chosen == null, TrackKind.QUALITY, null)
    return listOf(auto) + found.map { (lines, same) -> TrackOption("${lines}p", lines == chosen, TrackKind.QUALITY, index, lines, same) }
}

internal data class Version(val index: Int, val lines: Int?, val codec: String?, val selected: Boolean)

/** Best first. One codec per quality, the one already playing where possible, as switching codec midway can fail. */
internal fun byQuality(versions: List<Version>): List<Pair<Int, List<Int>>> {
    val playing = versions.firstOrNull { it.selected }?.codec
    return versions.filter { it.lines != null }.groupBy { it.lines!! }.toSortedMap(reverseOrder()).map { (lines, same) ->
        val codec = same.firstOrNull { it.codec == playing }?.codec ?: same.first().codec
        lines to same.filter { it.codec == codec }.map { it.index }
    }
}

/** What people call a picture of this size: wide films and upright videos count by the frame they were made for. */
internal fun lines(width: Int, height: Int): Int? {
    if (width <= 0 || height <= 0) return null
    val exact = if (width > height) maxOf(height, width * 9 / 16) else width
    return listOf(144, 240, 360, 480, 540, 720, 1080, 1440, 2160, 4320).firstOrNull { abs(it - exact) <= it / 20 } ?: exact
}

/** The quality asked for, or the closest below it, or else the lowest there is. */
internal fun closest(options: List<TrackOption>, wanted: Int): TrackOption? =
    options.filter { it.lines != null }.let { all -> all.firstOrNull { it.lines!! <= wanted } ?: all.lastOrNull() }

internal fun hasLanguage(language: String?) = !language.isNullOrBlank() && language != "und"

internal fun trackName(format: Format, number: Int): String = trackName(format.label, format.language, number)

internal fun trackName(label: String?, language: String?, number: Int): String =
    label?.takeIf { it.isNotBlank() }
        ?: language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayName }?.takeIf { it.isNotBlank() }
            ?.replaceFirstChar { it.titlecase() }
        ?: "Track $number"

@OptIn(UnstableApi::class)
internal fun Player.choose(option: TrackOption) {
    val type = option.kind.type
    val change = trackSelectionParameters.buildUpon().clearOverridesOfType(type)
        .setTrackTypeDisabled(type, option.kind == TrackKind.SUBTITLES && option.group == null)
    option.group?.let { currentTracks.groups.getOrNull(it) }?.let { group ->
        change.addOverride(TrackSelectionOverride(group.mediaTrackGroup, option.versions.ifEmpty { List(group.length) { it } }))
    }
    trackSelectionParameters = change.build()
}

/** The standard way for a playlist to say what it is called: `#EXT-X-SESSION-DATA:DATA-ID="com.apple.hls.title"`. */
internal fun playlistTitle(tags: List<String>): String? =
    tags.firstOrNull { it.startsWith("#EXT-X-SESSION-DATA") && "\"com.apple.hls.title\"" in it }
        ?.let { Regex("""[:,]VALUE="([^"]*)"""").find(it) }?.groupValues?.get(1)?.takeIf { it.isNotBlank() }
