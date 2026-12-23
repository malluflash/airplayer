package com.airplaytv.mediapipeline

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.util.Log
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.thread

/**
 * Decodes Annex-B H.264 straight onto the TV UI's Surface, in step with the
 * sound (see [AvSync]). Frames wait for their moment before decoding, because
 * the decoder itself can only hold a few. The network, the decoder's input and
 * its output each run on their own thread, so none waits on another.
 */
@Singleton
class VideoDecoderPipeline @Inject constructor(
    private val surfaceHost: MirrorSurfaceHost,
    private val avSync: AvSync,
) {
    private class Frame(val annexB: ByteArray, val senderUs: Long)

    private val waiting = LinkedBlockingQueue<Frame>()

    @Volatile private var codec: MediaCodec? = null
    private var activeCsd: ByteArray? = null

    suspend fun start(csd: ByteArray) {
        if (codec != null && activeCsd?.contentEquals(csd) == true) return // senders repeat the same config
        release()
        val surface = withTimeoutOrNull(SURFACE_TIMEOUT_MS) { surfaceHost.awaitSurface() }
            ?: return Unit.also { Log.e(TAG, "no surface to draw on; is the app in the foreground?") }
        val format = MediaFormat.createVideoFormat(MIME_H264, 1920, 1080).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(csd))
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_FRAME_BYTES)
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        }
        var created: MediaCodec? = null
        try {
            created = MediaCodec.createDecoderByType(MIME_H264)
            created.configure(format, surface, null, 0)
            created.start()
        } catch (e: Exception) {
            Log.e(TAG, "could not start the H.264 decoder", e)
            created?.release()
            return
        }
        Log.i(TAG, "decoder started: ${created.name}")
        activeCsd = csd
        codec = created
        feedInput(created)
        showOutput(created)
    }

    fun feed(annexB: ByteArray, ntpTimestamp: Long) {
        if (codec != null) waiting += Frame(annexB, ntpToMicros(ntpTimestamp))
    }

    private fun feedInput(decoder: MediaCodec) = thread(name = "mirror-video-input") {
        while (codec === decoder) {
            val frame = waiting.poll(100, TimeUnit.MILLISECONDS) ?: continue
            while (codec === decoder && waiting.size < MAX_WAITING) {
                val now = System.nanoTime()
                val early = (avSync.showAtNs(frame.senderUs, now) ?: break) - now - DECODE_LEAD_NS
                if (early <= 0) break
                Thread.sleep((early / 1_000_000).coerceIn(1, 20)) // short, as the sound's delay may change
            }
            if (codec === decoder) decode(decoder, frame.annexB, frame.senderUs)
        }
    }

    /** Waits for a free buffer: dropping a frame would corrupt every frame that refers to it. */
    private fun decode(current: MediaCodec, annexB: ByteArray, senderUs: Long) {
        try {
            val index = current.dequeueInputBuffer(INPUT_TIMEOUT_US)
            if (index < 0) return Unit.also { Log.w(TAG, "decoder stalled, frame dropped") }
            val buffer = current.getInputBuffer(index)!!
            val fits = annexB.size <= buffer.capacity()
            if (fits) { buffer.clear(); buffer.put(annexB) } else Log.w(TAG, "oversized frame: ${annexB.size}")
            current.queueInputBuffer(index, 0, if (fits) annexB.size else 0, senderUs, 0)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "decoder stopped: ${e.message}")
        }
    }

    private fun showOutput(decoder: MediaCodec) = thread(name = "mirror-video-output") {
        val info = MediaCodec.BufferInfo()
        var first = true
        try {
            while (codec === decoder) {
                val index = decoder.dequeueOutputBuffer(info, OUTPUT_TIMEOUT_US)
                if (index >= 0) {
                    val showAt = avSync.showAtNs(info.presentationTimeUs, System.nanoTime())
                    if (showAt != null) decoder.releaseOutputBuffer(index, showAt) else decoder.releaseOutputBuffer(index, true)
                    if (first) { first = false; Log.i(TAG, "first frame shown") }
                } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    surfaceHost.reportAspectRatio(aspectRatio(decoder.outputFormat))
                }
            }
        } catch (_: IllegalStateException) {
            // The decoder was released under us; that is how this loop ends.
        }
    }

    private fun aspectRatio(format: MediaFormat): Float {
        fun crop(end: String, start: String, full: String) =
            if (format.containsKey(end) && format.containsKey(start)) format.getInteger(end) - format.getInteger(start) + 1
            else format.getInteger(full)
        val width = crop("crop-right", "crop-left", MediaFormat.KEY_WIDTH)
        val height = crop("crop-bottom", "crop-top", MediaFormat.KEY_HEIGHT)
        Log.i(TAG, "video size ${width}x$height")
        return width.toFloat() / height.coerceAtLeast(1)
    }

    fun release() {
        val old = codec
        codec = null
        activeCsd = null
        waiting.clear()
        old?.let { runCatching { it.stop() }; runCatching { it.release() } }
    }

    private companion object {
        const val TAG = "VideoDecoderPipeline"
        const val MIME_H264 = "video/avc"
        const val SURFACE_TIMEOUT_MS = 10_000L
        const val INPUT_TIMEOUT_US = 500_000L
        const val OUTPUT_TIMEOUT_US = 10_000L
        const val DECODE_LEAD_NS = 60_000_000L
        const val MAX_WAITING = 120
        const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    }
}
