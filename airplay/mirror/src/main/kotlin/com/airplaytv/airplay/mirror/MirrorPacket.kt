package com.airplaytv.airplay.mirror

/**
 * One packet from the screen-mirroring data connection: a 128-byte header
 * (only the first ~16 bytes are meaningful) followed by an optional
 * payload, per https://openairplay.github.io/airplay-spec/screen_mirroring/stream_packets.html.
 */
sealed interface MirrorPacket {
    data class VideoNal(val payload: ByteArray, val presentationTimestamp: Long) : MirrorPacket
    data class CodecConfig(val avcC: ByteArray) : MirrorPacket
    data object Heartbeat : MirrorPacket

    /** Statistics and anything unrecognised. Not encrypted, so it must never reach the cipher. */
    data object Other : MirrorPacket
}

object MirrorFrameReader {
    private const val HEADER_SIZE = 128
    private const val MAX_PAYLOAD = 8 * 1024 * 1024
    private const val TYPE_VIDEO = 0
    private const val TYPE_CODEC_CONFIG = 1
    private const val TYPE_HEARTBEAT = 2

    /** Reads one header+payload unit from [input], or null at a clean end of stream. */
    fun readPacket(input: java.io.InputStream): MirrorPacket? {
        val header = input.readExactlyOrNull(HEADER_SIZE) ?: return null
        val payloadSize = readUInt32LE(header, 0)
        if (payloadSize !in 0..MAX_PAYLOAD) return null
        // The next byte only flags key frames.
        val payloadType = header[4].toInt() and 0xFF
        val timestamp = readUInt64LE(header, 8)

        val payload = if (payloadSize > 0) {
            input.readExactlyOrNull(payloadSize) ?: return null
        } else {
            ByteArray(0)
        }

        return when (payloadType) {
            TYPE_VIDEO -> MirrorPacket.VideoNal(payload, timestamp)
            TYPE_CODEC_CONFIG -> MirrorPacket.CodecConfig(payload)
            TYPE_HEARTBEAT -> MirrorPacket.Heartbeat
            else -> MirrorPacket.Other
        }
    }

    private fun readUInt32LE(b: ByteArray, offset: Int): Int =
        (b[offset].toInt() and 0xFF) or
            ((b[offset + 1].toInt() and 0xFF) shl 8) or
            ((b[offset + 2].toInt() and 0xFF) shl 16) or
            ((b[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUInt64LE(b: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0 until 8) {
            value = value or ((b[offset + i].toLong() and 0xFF) shl (8 * i))
        }
        return value
    }

    private fun java.io.InputStream.readExactlyOrNull(n: Int): ByteArray? {
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val count = read(buffer, read, n - read)
            if (count == -1) return null
            read += count
        }
        return buffer
    }
}
