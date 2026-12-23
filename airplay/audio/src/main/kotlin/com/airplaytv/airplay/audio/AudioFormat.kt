package com.airplaytv.airplay.audio

/** The negotiated audio codec for a RAOP session, as extracted from the `ANNOUNCE` SDP body. */
sealed interface AudioFormat {
    val sampleRate: Int
    val channelCount: Int

    data class Pcm(
        override val sampleRate: Int,
        override val channelCount: Int,
        val bitDepth: Int,
    ) : AudioFormat

    data class Alac(
        override val sampleRate: Int,
        override val channelCount: Int,
        /** Raw 24-byte big-endian ALACSpecificConfig, used as the decoder's CSD-0. */
        val magicCookie: ByteArray,
    ) : AudioFormat

    data class Aac(
        override val sampleRate: Int,
        override val channelCount: Int,
        /** MPEG-4 AudioSpecificConfig, used as the decoder's CSD-0. */
        val decoderConfig: ByteArray,
    ) : AudioFormat
}
