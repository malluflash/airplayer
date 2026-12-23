package com.airplaytv.mediapipeline

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.airplaytv.airplay.control.HandedOverVideo
import com.airplaytv.airplay.control.SenderFetchException
import com.airplaytv.airplay.control.VideoPlayer
import com.airplaytv.airplay.control.VideoStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the TV should show for a handed-over video; null means nothing. */
data class VideoScreenState(
    val loading: Boolean = true,
    val failed: Boolean = false,
    val playing: Boolean = false,
    val aspectRatio: Float? = null,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val title: String? = null,
    /** Empty when there is nothing to choose. */
    val subtitles: List<TrackOption> = emptyList(),
    val audio: List<TrackOption> = emptyList(),
    val quality: List<TrackOption> = emptyList(),
    /** The subtitle to show right now. */
    val caption: String? = null,
)

/** Streams handed-over videos with ExoPlayer, which lives on the main thread; other threads read a snapshot. */
@OptIn(UnstableApi::class)
class StreamVideoPlayer(private val context: Context) : VideoPlayer {
    private val main = Handler(Looper.getMainLooper())
    private var player: ExoPlayer? = null
    private var surface: Surface? = null
    private var retriedAsHls = false
    private var gain = 1f

    /** Picture quality chosen on the TV, as in 720p, kept for the next videos; null for automatic. */
    private var wantedQuality: Int? = null
    private var qualityApplied = false
    private var subtitlesFromSender = false

    @Volatile private var snapshot: VideoStatus? = null
    private val _screen = MutableStateFlow<VideoScreenState?>(null)
    val screen: StateFlow<VideoScreenState?> = _screen.asStateFlow()

    override fun play(video: HandedOverVideo) {
        snapshot = LOADING
        main.post {
            release()
            snapshot = LOADING
            _screen.value = VideoScreenState(title = video.title)
            retriedAsHls = false
            open(video, asHls = video.isPrivate)
        }
    }

    private fun open(video: HandedOverVideo, asHls: Boolean) {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true)
        val source = DataSource.Factory { HandoverDataSource(http.createDataSource(), video.fetchFromSender) }
        val item = MediaItem.Builder().setUri(video.url).apply { if (asHls) setMimeType(MimeTypes.APPLICATION_M3U8) }.build()
        val exo = ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            .setLoadControl(loadControl())
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .build()
        player = exo
        qualityApplied = false
        subtitlesFromSender = false
        exo.volume = gain
        // Subtitles only once someone asks for them, here or on the sender.
        exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .apply { panelSize()?.let { (width, height) -> setViewportSize(width, height, true) } }.build()
        exo.addListener(object : Player.Listener {
            private var described: HlsMultivariantPlaylist? = null

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.height > 0) {
                    val ratio = size.width * size.pixelWidthHeightRatio / size.height
                    _screen.value = _screen.value?.copy(aspectRatio = ratio)
                    Log.i(TAG, "showing ${size.width}x${size.height}")
                    if (player === exo) offerQuality(exo)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                if (player !== exo) return
                _screen.value = _screen.value?.copy(
                    subtitles = trackOptions(tracks, TrackKind.SUBTITLES), audio = trackOptions(tracks, TrackKind.AUDIO),
                )
                offerQuality(exo)
                val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO } ?: return
                val cannot = (0 until group.length).filterNot(group::isTrackSupported).map { group.getTrackFormat(it).run { "${width}x$height $codecs" } }
                if (cannot.isNotEmpty()) Log.i(TAG, "too much for this TV: $cannot")
            }

            override fun onCues(cues: CueGroup) {
                val text = cues.cues.mapNotNull { it.text?.toString()?.trim() }.filter { it.isNotEmpty() }.distinct().joinToString("\n")
                _screen.value = _screen.value?.copy(caption = text.ifEmpty { null })
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                val playlist = (exo.currentManifest as? HlsManifest)?.multivariantPlaylist ?: return
                if (playlist !== described) { described = playlist; Log.i(TAG, describe(playlist)) }
                playlistTitle(playlist.tags)?.let(::setTitle)
            }

            override fun onMediaMetadataChanged(metadata: MediaMetadata) { metadata.title?.toString()?.let(::setTitle) }

            /** What the sender said comes first. */
            private fun setTitle(title: String) {
                if (video.title == null && title.isNotBlank()) _screen.value = _screen.value?.copy(title = title.trim())
            }

            override fun onPlayerError(error: PlaybackException) {
                if (player !== exo) return
                val unrecognised = error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                if (unrecognised && !asHls && !retriedAsHls) { // a playlist whose address does not say so
                    retriedAsHls = true
                    exo.release()
                    open(video, asHls = true)
                    return
                }
                Log.e(TAG, "cannot play this video: ${error.errorCodeName}: ${error.cause?.javaClass?.simpleName}")
                _screen.value = VideoScreenState(loading = false, failed = true)
                snapshot = snapshot?.copy(ended = true)
                main.postDelayed({ if (player === exo) finish() }, FAILURE_SHOWN_MS)
            }

            override fun onRenderedFirstFrame() { Log.i(TAG, "first video frame shown") }

            override fun onPlaybackStateChanged(state: Int) {
                if (player === exo && state == Player.STATE_ENDED) {
                    snapshot = snapshot?.copy(ended = true)
                    finish()
                }
            }
        })
        surface?.let(exo::setVideoSurface)
        exo.setMediaItem(item, (video.startSeconds * 1000).toLong().coerceAtLeast(0))
        exo.playWhenReady = true
        exo.prepare()
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            val exo = player ?: return
            if (snapshot?.ended != true) {
                val duration = exo.duration.takeIf { it != C.TIME_UNSET }?.let { it / 1000.0 } ?: 0.0
                val ready = exo.playbackState == Player.STATE_READY
                snapshot = VideoStatus(
                    durationSeconds = duration,
                    positionSeconds = exo.currentPosition / 1000.0,
                    bufferedSeconds = exo.bufferedPosition / 1000.0,
                    rate = if (exo.playWhenReady) exo.playbackParameters.speed.toDouble() else 0.0,
                    // Stays true while rebuffering: "not ready" would tell the sender that loading failed.
                    ready = ready || (snapshot?.ready == true),
                    stalled = !ready,
                    ended = false,
                )
                _screen.value = _screen.value?.copy(
                    loading = !ready, playing = exo.playWhenReady,
                    positionSeconds = exo.currentPosition / 1000.0, durationSeconds = duration,
                )
            }
            main.postDelayed(this, 250)
        }
    }

    override fun seekTo(seconds: Double) { main.post { player?.seekTo((seconds * 1000).toLong()) } }

    override fun setRate(rate: Double) {
        main.post {
            val exo = player ?: return@post
            if (rate > 0) exo.setPlaybackSpeed(rate.toFloat().coerceIn(0.25f, 4f))
            exo.playWhenReady = rate > 0
        }
    }

    override fun preferLanguages(audio: String?, subtitles: String?) {
        main.post {
            val exo = player ?: return@post
            val change = exo.trackSelectionParameters.buildUpon()
            audio?.let { change.clearOverridesOfType(C.TRACK_TYPE_AUDIO).setPreferredAudioLanguage(it) }
            if (subtitles == "") {
                // Senders also say "off" at the start of every video, which must not undo a choice made on the TV.
                if (subtitlesFromSender) change.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                subtitlesFromSender = false
            } else subtitles?.let {
                subtitlesFromSender = true
                change.clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(it)
            }
            exo.trackSelectionParameters = change.build()
        }
    }

    /** The sender's volume buttons, in dB. */
    fun setSenderVolume(decibels: Float) {
        main.post {
            gain = gainOf(decibels)
            player?.volume = gain
        }
    }

    override fun stop() {
        snapshot = null
        main.post { finish(); snapshot = null }
    }

    override fun status(): VideoStatus? = snapshot

    // From the TV remote, on the main thread.

    fun togglePause() { player?.let { it.playWhenReady = !it.playWhenReady } }
    fun choose(option: TrackOption) {
        val exo = player ?: return
        if (option.kind == TrackKind.QUALITY) wantedQuality = option.lines
        if (option.kind == TrackKind.SUBTITLES) subtitlesFromSender = false
        exo.choose(option)
        if (option.kind == TrackKind.QUALITY) offerQuality(exo)
    }
    fun skip(seconds: Int) { player?.let { it.seekTo((it.currentPosition + seconds * 1000L).coerceAtLeast(0)) } }

    /** Leaves the video; the sender learns that it ended the next time it asks. */
    fun closeFromTv() {
        snapshot = snapshot?.copy(ended = true)
        finish()
    }

    fun setSurface(value: Surface?) {
        surface = value
        player?.setVideoSurface(value)
    }

    /**
     * 4K would otherwise fill most of the memory a TV gives an app. The next seconds are loaded even when the limit
     * is reached: after a change of language, the picture already loaded may take all of it, and the new sound
     * would then never come.
     */
    private fun loadControl() = DefaultLoadControl.Builder()
        .setTargetBufferBytes(BUFFER_BYTES).setPrioritizeTimeOverSizeThresholds(true)
        .setBufferDurationsMs(ALWAYS_LOADED_MS, MOST_LOADED_MS, 1_000, 2_000).build()

    private fun offerQuality(exo: ExoPlayer) {
        val options = qualityOptions(exo.currentTracks, wantedQuality, lines(exo.videoSize.width, exo.videoSize.height))
        val wanted = wantedQuality?.let { closest(options, it) }
        // A choice made during an earlier video; this one may not come in exactly that quality.
        if (wanted != null && !qualityApplied) { qualityApplied = true; exo.choose(wanted) }
        _screen.value = _screen.value?.copy(quality = options.map { if (wanted == null) it else it.copy(selected = it.lines == wanted.lines) })
    }

    /** What the video comes in, for finding out why a choice is missing. */
    private fun describe(playlist: HlsMultivariantPlaylist): String {
        val pictures = playlist.variants.map { "${it.format.width}x${it.format.height} ${it.format.codecs}" }.distinct()
        return "offered: pictures $pictures; sound ${playlist.audios.map { it.format.language }}; " +
            "subtitles ${playlist.subtitles.map { it.format.language }}; captions in the picture ${playlist.closedCaptions.size}"
    }

    private fun finish() {
        release()
        _screen.value = null
    }

    private fun release() {
        main.removeCallbacks(tick)
        // Forgotten first: a slow TV reports closing the video as an error of that video.
        val old = player
        player = null
        old?.release()
    }

    /** Ordinary addresses come from the internet, private ones from the sender. */
    private class HandoverDataSource(
        private val http: DataSource,
        private val fetch: (String) -> ByteArray,
    ) : DataSource {
        private var data: ByteArray? = null
        private var at = 0
        private var end = 0
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) {
            http.addTransferListener(transferListener)
        }

        override fun open(spec: DataSpec): Long {
            uri = spec.uri
            if (!HandedOverVideo.isPrivate(spec.uri.toString())) { data = null; return http.open(spec) }
            val bytes = try {
                fetch(spec.uri.toString())
            } catch (e: SenderFetchException) {
                // In this form the player knows to move on to another quality.
                val status = e.status ?: throw e
                throw HttpDataSource.InvalidResponseCodeException(status, null, e, emptyMap(), spec, ByteArray(0))
            }
            data = bytes
            at = spec.position.coerceAtMost(bytes.size.toLong()).toInt()
            end = if (spec.length == C.LENGTH_UNSET.toLong()) bytes.size else minOf(bytes.size.toLong(), at + spec.length).toInt()
            return (end - at).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val bytes = data ?: return http.read(buffer, offset, length)
            if (length == 0) return 0
            if (at >= end) return C.RESULT_END_OF_INPUT
            val count = minOf(length, end - at)
            bytes.copyInto(buffer, offset, at, at + count)
            at += count
            return count
        }

        override fun getUri(): Uri? = if (data == null) http.uri ?: uri else uri
        override fun getResponseHeaders(): Map<String, List<String>> = if (data == null) http.responseHeaders else emptyMap()

        override fun close() {
            if (data != null) data = null else http.close()
        }
    }

    private companion object {
        const val ALWAYS_LOADED_MS = 10_000
        const val MOST_LOADED_MS = 50_000
        const val BUFFER_BYTES = 48 * 1024 * 1024
        const val TAG = "StreamVideoPlayer"
        const val FAILURE_SHOWN_MS = 5_000L
        val LOADING = VideoStatus(0.0, 0.0, 0.0, 1.0, ready = false, stalled = true, ended = false)
    }
}
