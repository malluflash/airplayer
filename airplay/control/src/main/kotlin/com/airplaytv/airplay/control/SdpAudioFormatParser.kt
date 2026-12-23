package com.airplaytv.airplay.control

import com.airplaytv.airplay.audio.AlacSpecificConfig
import com.airplaytv.airplay.audio.AudioFormat

/** Extracts the negotiated [AudioFormat] from a RAOP `ANNOUNCE` SDP body. */
object SdpAudioFormatParser {

    fun parse(sdp: String): AudioFormat {
        var codecName: String? = null
        var clockRate = 44100
        var channels = 2
        var fmtpParams: String? = null

        for (line in sdp.lineSequence()) {
            when {
                line.startsWith("a=rtpmap:") -> {
                    // a=rtpmap:<payload> <codec>/<clockrate>[/<channels>]
                    val value = line.substringAfter(" ")
                    val parts = value.split("/")
                    codecName = parts.getOrNull(0)
                    clockRate = parts.getOrNull(1)?.toIntOrNull() ?: clockRate
                    channels = parts.getOrNull(2)?.toIntOrNull() ?: channels
                }
                line.startsWith("a=fmtp:") -> {
                    // a=fmtp:<payload> <params...>
                    fmtpParams = line.substringAfter(" ")
                }
            }
        }

        return when {
            codecName.equals("AppleLossless", ignoreCase = true) && fmtpParams != null ->
                AlacSpecificConfig.parse(fmtpParams).let { config ->
                    AudioFormat.Alac(
                        sampleRate = config.sampleRate,
                        channelCount = config.numChannels,
                        magicCookie = config.toMagicCookie(),
                    )
                }
            else -> AudioFormat.Pcm(sampleRate = clockRate, channelCount = channels, bitDepth = 16)
        }
    }
}
