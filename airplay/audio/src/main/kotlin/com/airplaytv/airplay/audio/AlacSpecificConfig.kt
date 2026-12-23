package com.airplaytv.airplay.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * The ALACSpecificConfig structure Apple's reference decoder (and Android's
 * MediaCodec "audio/alac" decoder) expects as CSD-0: 11 big-endian fields, in
 * the same order RAOP/AirTunes senders list them in the `a=fmtp` SDP
 * attribute, e.g. "4096 0 16 40 10 14 2 255 0 0 44100".
 */
data class AlacSpecificConfig(
    val frameLength: Int,
    val compatibleVersion: Int,
    val bitDepth: Int,
    val pb: Int,
    val mb: Int,
    val kb: Int,
    val numChannels: Int,
    val maxRun: Int,
    val maxFrameBytes: Int,
    val avgBitRate: Int,
    val sampleRate: Int,
) {
    fun toMagicCookie(): ByteArray {
        val out = ByteArrayOutputStream(24)
        out.writeInt32(frameLength)
        out.writeByte(compatibleVersion)
        out.writeByte(bitDepth)
        out.writeByte(pb)
        out.writeByte(mb)
        out.writeByte(kb)
        out.writeByte(numChannels)
        out.writeInt16(maxRun)
        out.writeInt32(maxFrameBytes)
        out.writeInt32(avgBitRate)
        out.writeInt32(sampleRate)
        return out.toByteArray()
    }

    companion object {
        /** The inverse of [toMagicCookie]. */
        fun fromMagicCookie(cookie: ByteArray): AlacSpecificConfig {
            require(cookie.size == 24) { "expected a 24-byte ALAC cookie, got ${cookie.size}" }
            val b = ByteBuffer.wrap(cookie)
            fun byte() = b.get().toInt() and 0xFF
            return AlacSpecificConfig(
                b.getInt(), byte(), byte(), byte(), byte(), byte(), byte(),
                b.getShort().toInt() and 0xFFFF, b.getInt(), b.getInt(), b.getInt(),
            )
        }

        /** Parses the 11 space-separated integers of an ALAC `a=fmtp` line (payload-type token already stripped). */
        fun parse(fmtpParams: String): AlacSpecificConfig {
            val values = fmtpParams.trim().split(Regex("\\s+")).map { it.toInt() }
            require(values.size == 11) { "expected 11 ALAC fmtp fields, got ${values.size}" }
            return AlacSpecificConfig(
                frameLength = values[0],
                compatibleVersion = values[1],
                bitDepth = values[2],
                pb = values[3],
                mb = values[4],
                kb = values[5],
                numChannels = values[6],
                maxRun = values[7],
                maxFrameBytes = values[8],
                avgBitRate = values[9],
                sampleRate = values[10],
            )
        }
    }
}

private fun ByteArrayOutputStream.writeInt32(value: Int) {
    write((value ushr 24) and 0xFF)
    write((value ushr 16) and 0xFF)
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
}

private fun ByteArrayOutputStream.writeInt16(value: Int) {
    write((value ushr 8) and 0xFF)
    write(value and 0xFF)
}

private fun ByteArrayOutputStream.writeByte(value: Int) {
    write(value and 0xFF)
}
