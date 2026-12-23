package com.airplaytv.airplay.control

import java.io.IOException

/** Plays a video the sender hands over by address. Methods may be called from any thread and must not block. */
interface VideoPlayer {
    fun play(video: HandedOverVideo)
    fun seekTo(seconds: Double)

    /** 0 pauses, 1 plays. */
    fun setRate(rate: Double)
    fun stop()

    /** Languages chosen on the sender, as BCP 47 tags; null leaves that kind as it is, and "" turns subtitles off. */
    fun preferLanguages(audio: String?, subtitles: String?) = Unit

    /** Null when nothing has been handed over. */
    fun status(): VideoStatus?
}

class HandedOverVideo(
    /** An http(s) address, or one with a private scheme that only the sender can resolve. */
    val url: String,
    val startSeconds: Double,
    /** Asks the sender for the contents of a private address. Blocks. */
    val fetchFromSender: (String) -> ByteArray,
    /** What the sender calls it, if it says. */
    val title: String? = null,
) {
    val isPrivate: Boolean get() = isPrivate(url)

    companion object {
        fun isPrivate(url: String): Boolean = url.substringBefore(':').lowercase() !in setOf("http", "https")
    }
}

data class VideoStatus(
    val durationSeconds: Double,
    val positionSeconds: Double,
    val bufferedSeconds: Double,
    val rate: Double,
    val ready: Boolean,
    val stalled: Boolean,
    val ended: Boolean,
)

/** [status] is the HTTP status the sender answered with, if it answered. */
class SenderFetchException(message: String, val status: Int? = null) : IOException(message)
