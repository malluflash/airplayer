package com.airplaytv.airplay.control

/** The song that a sender plays as sound only. */
data class NowPlaying(
    val title: String,
    val artist: String = "",
    val album: String = "",
    /** A JPEG or PNG file as sent, compared by identity. */
    val artwork: Artwork? = null,
    val positionSeconds: Double = 0.0,
    /** 0 when unknown, as for live radio. */
    val durationSeconds: Double = 0.0,
    val playing: Boolean = false,
)

class Artwork(val bytes: ByteArray)

/** Told of every change, about once a second while playing, and null when the music is over. Called from any thread; must not block. */
fun interface MusicListener {
    fun onMusic(now: NowPlaying?)
}

/**
 * Puts together what a sender tells piecemeal about its music. Positions are
 * given as RTP times, so the frames being played say where the song is.
 */
class MusicTracker(
    private val listener: MusicListener,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private var active = false
    private var hidden = false
    private var rate = 44100
    private var song = NowPlaying("")
    private var span: Pair<Long, Long>? = null // RTP times of the song's start and end
    private var toldAt = 0L
    private var told = false
    private var artworkAt: Long? = null
    private var albumChangedAt: Long? = null

    @Synchronized
    fun start(sampleRate: Int) {
        active = true
        rate = sampleRate
        tell()
    }

    /** With a picture on screen the sound belongs to it. */
    @Synchronized
    fun setPicture(shown: Boolean) {
        hidden = shown
        tell()
    }

    @Synchronized
    fun details(tags: Map<String, String>) {
        val album = tags["asal"].orEmpty()
        if (album != song.album) albumChangedAt = nowMs()
        song = song.copy(title = tags["minm"].orEmpty(), artist = tags["asar"].orEmpty(), album = album)
        tell()
    }

    @Synchronized
    fun artwork(bytes: ByteArray?) {
        artworkAt = nowMs()
        song = song.copy(artwork = bytes?.takeIf { it.isNotEmpty() }?.let(::Artwork))
        tell()
    }

    /** RTP times, which wrap around at 32 bits. */
    @Synchronized
    fun progress(start: Long, current: Long, end: Long) {
        span = start to end
        song = song.copy(positionSeconds = seconds(start, current), durationSeconds = seconds(start, end))
        tell()
    }

    /** A frame is being played. */
    @Synchronized
    fun heard(rtpTime: Long) {
        val began = !song.playing
        val now = nowMs()
        if (!began && now - toldAt < TELL_EVERY_MS) return
        // An album without a cover must not keep the last one's. Covers arrive just before or after the details.
        val changed = albumChangedAt
        if (changed != null && now - changed > COVER_WAIT_MS) {
            albumChangedAt = null
            if ((artworkAt ?: Long.MIN_VALUE) < changed - COVER_WAIT_MS) song = song.copy(artwork = null)
        }
        val position = span?.let { (start, _) -> seconds(start, rtpTime).coerceAtMost(song.durationSeconds) }
        song = song.copy(playing = true, positionSeconds = position ?: song.positionSeconds)
        tell()
    }

    @Synchronized
    fun paused() {
        song = song.copy(playing = false)
        tell()
    }

    @Synchronized
    fun stop() {
        active = false
        hidden = false
        song = NowPlaying("")
        span = null
        artworkAt = null
        albumChangedAt = null
        tell()
    }

    private fun seconds(from: Long, to: Long): Double = (to - from).toInt().coerceAtLeast(0).toDouble() / rate

    private fun tell() {
        toldAt = nowMs()
        // Sounds without a title, such as key clicks, are not worth a screen.
        val now = song.takeIf { active && !hidden && it.title.isNotBlank() }
        if (now == null && !told) return
        told = now != null
        listener.onMusic(now)
    }

    private companion object {
        const val TELL_EVERY_MS = 1_000L
        const val COVER_WAIT_MS = 5_000L
    }
}

/** DMAP, the tag-length-value form in which senders describe a song. */
object DmapTags {
    /** The text fields of an `mlit` item, by tag: `minm` title, `asar` artist, `asal` album. Null if malformed. */
    fun parse(body: ByteArray): Map<String, String>? {
        val item = fields(body, 0, body.size)?.firstOrNull { it.first == "mlit" }?.second ?: return null
        return fields(body, item.first, item.last + 1)?.filter { it.first in TEXT }
            ?.associate { (tag, at) -> tag to String(body, at.first, at.count(), Charsets.UTF_8).trim().take(MAX_TEXT) }
    }

    private fun fields(body: ByteArray, from: Int, to: Int): List<Pair<String, IntRange>>? {
        val found = mutableListOf<Pair<String, IntRange>>()
        var at = from
        while (to - at >= 8) {
            val tag = String(body, at, 4, Charsets.US_ASCII)
            val size = (0..3).fold(0) { all, i -> (all shl 8) or (body[at + 4 + i].toInt() and 0xFF) }
            at += 8
            if (size < 0 || size > to - at) return null
            found += tag to (at until at + size)
            at += size
        }
        return found
    }

    private val TEXT = setOf("minm", "asar", "asal")
    private const val MAX_TEXT = 300
}
