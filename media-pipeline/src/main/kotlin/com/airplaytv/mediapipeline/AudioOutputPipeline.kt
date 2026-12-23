package com.airplaytv.mediapipeline

import android.media.AudioAttributes
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Process
import android.util.Log
import com.airplaytv.airplay.audio.AlacDecoder
import com.airplaytv.airplay.audio.AlacSpecificConfig
import com.airplaytv.airplay.audio.AudioFormat
import com.airplaytv.airplay.audio.AudioFrameSink
import java.nio.ByteBuffer
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decodes audio frames and plays them. Apple Lossless is decoded in software
 * because many TVs have no codec for it; AAC uses the platform decoder.
 *
 * Frames arrive on one thread, and the blocking write to [AudioTrack] paces it.
 * The track starts once its buffer is full, which absorbs network jitter.
 */
@Singleton
class AudioOutputPipeline @Inject constructor(private val avSync: AvSync) : AudioFrameSink {
    private val lock = Any() // guards the track's lifecycle, not the blocking writes
    private var track: AudioTrack? = null
    private var gain = 1f
    private var framesWritten = 0L
    private var clock: Pair<Long, Long>? = null // an RTP time and the sender time it is due
    private var measureAtNs = 0L
    private var reportAtNs = 0L

    private var format: AudioFormat? = null
    private var alac: AlacDecoder? = null
    private var aac: MediaCodec? = null

    override fun onFormat(format: AudioFormat) {
        onEnd()
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        when (format) {
            is AudioFormat.Alac -> alac = AlacDecoder(AlacSpecificConfig.fromMagicCookie(format.magicCookie))
            is AudioFormat.Aac -> aac = startAac(format)
            is AudioFormat.Pcm -> Unit
        }
        this.format = format
        synchronized(lock) {
            track = buildTrack(format).also { it.setVolume(gain); it.play() }
            Log.i(TAG, "playing ${format.javaClass.simpleName} at ${format.sampleRate} Hz, buffer ${track?.bufferSizeInFrames} frames")
        }
    }

    override fun onFrame(payload: ByteArray, timestamp: Long) {
        when (format) {
            is AudioFormat.Pcm -> write(payload, timestamp)
            is AudioFormat.Alac -> try {
                alac?.let { write(it.decode(payload), timestamp) }
            } catch (e: IllegalArgumentException) {
                Log.w(TAG, "undecodable frame skipped: ${e.message}")
            }
            is AudioFormat.Aac -> decodeAac(payload, timestamp)
            null -> Unit
        }
    }

    override fun onFrameLost(samples: Int) {
        write(ByteArray(samples * (format?.channelCount ?: return) * 2), null)
    }

    override fun onFlush() = synchronized(lock) {
        track?.run { pause(); flush(); play() }
        framesWritten = 0
        avSync.reset()
        Unit
    }

    override fun onClock(rtpTime: Long, senderUs: Long) = synchronized(lock) { clock = rtpTime to senderUs }

    override fun onVolume(decibels: Float) = synchronized(lock) {
        gain = gainOf(decibels)
        track?.setVolume(gain)
        Unit
    }

    override fun onEnd() {
        aac?.let { runCatching { it.stop() }; runCatching { it.release() } }
        aac = null
        alac = null
        format = null
        synchronized(lock) {
            track?.let { runCatching { it.pause(); it.flush() }; it.release() }
            track = null
            framesWritten = 0
            clock = null
        }
        avSync.reset()
    }

    private fun write(pcm: ByteArray, rtpTime: Long?) {
        val current = synchronized(lock) { track } ?: return
        if (rtpTime != null) measureDelay(current, rtpTime)
        val written = current.write(pcm, 0, pcm.size)
        if (written < 0) Log.w(TAG, "audio output error $written")
        else synchronized(lock) { framesWritten += written / 2 / current.channelCount }
    }

    /** Works out when the frame about to be written will leave the speaker, for the video to match. */
    private fun measureDelay(track: AudioTrack, rtpTime: Long) = synchronized(lock) {
        val now = System.nanoTime()
        val (syncRtp, syncUs) = clock ?: return
        if (now < measureAtNs) return
        measureAtNs = now + 200_000_000
        val position = AudioTimestamp()
        if (!track.getTimestamp(position)) return
        val rate = track.sampleRate
        val heardAt = position.nanoTime + (framesWritten - position.framePosition) * 1_000_000_000 / rate
        val dueUs = syncUs + (rtpTime - syncRtp).toInt() * 1_000_000L / rate
        avSync.audioHeard(dueUs, heardAt, now)
        if (now > reportAtNs) {
            reportAtNs = now + 10_000_000_000
            Log.i(TAG, "sound heard ${(heardAt - now) / 1_000_000} ms after arrival, ${track.underrunCount} buffer underruns")
        }
    }

    private fun decodeAac(payload: ByteArray, timestamp: Long) {
        val codec = aac ?: return
        val input = codec.dequeueInputBuffer(TIMEOUT_US)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.run { clear(); put(payload) }
            codec.queueInputBuffer(input, 0, payload.size, timestamp, 0)
        } else {
            Log.w(TAG, "AAC decoder busy, frame dropped")
        }
        val info = MediaCodec.BufferInfo()
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            if (output == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (output < 0) continue
            val pcm = ByteArray(info.size)
            codec.getOutputBuffer(output)!!.run { position(info.offset); get(pcm) }
            codec.releaseOutputBuffer(output, false)
            write(pcm, info.presentationTimeUs)
        }
    }

    private fun startAac(format: AudioFormat.Aac): MediaCodec {
        val mediaFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, format.sampleRate, format.channelCount)
        mediaFormat.setByteBuffer("csd-0", ByteBuffer.wrap(format.decoderConfig))
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(mediaFormat, null, null, 0)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw e
        }
        return codec
    }

    private fun buildTrack(format: AudioFormat): AudioTrack {
        val mask = if (format.channelCount == 1) AndroidAudioFormat.CHANNEL_OUT_MONO else AndroidAudioFormat.CHANNEL_OUT_STEREO
        val encoding = AndroidAudioFormat.ENCODING_PCM_16BIT
        val wanted = format.sampleRate * format.channelCount * 2 * BUFFER_MS / 1000
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            .setAudioFormat(
                AndroidAudioFormat.Builder()
                    .setEncoding(encoding).setSampleRate(format.sampleRate).setChannelMask(mask).build(),
            )
            .setBufferSizeInBytes(maxOf(wanted, AudioTrack.getMinBufferSize(format.sampleRate, mask, encoding)))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private companion object {
        const val TAG = "AudioOutputPipeline"
        const val TIMEOUT_US = 10_000L
        const val BUFFER_MS = 400 // Wi-Fi to a TV regularly stalls for a few hundred milliseconds
    }
}
